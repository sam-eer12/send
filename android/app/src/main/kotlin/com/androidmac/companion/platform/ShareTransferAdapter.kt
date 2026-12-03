package com.androidmac.companion.platform

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.InputStream
import java.io.OutputStream

data class StagedOutgoingFile(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long
)

object ShareTransferAdapter {
    fun inspectOutgoingUri(context: Context, uri: Uri): StagedOutgoingFile {
        require(uri.scheme == "content")
        var displayName = "shared-file"
        var sizeBytes = -1L

        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = sanitizeFilename(cursor.getString(nameIndex))
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    sizeBytes = cursor.getLong(sizeIndex)
                }
            }
        }

        return StagedOutgoingFile(
            uri = uri,
            displayName = displayName,
            sizeBytes = sizeBytes
        )
    }

    fun openInputStream(context: Context, uri: Uri): InputStream? {
        return context.contentResolver.openInputStream(uri)
    }

    fun inferMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun createIncomingDownload(
        context: Context,
        rawFileName: String,
        mimeType: String = inferMimeType(rawFileName)
    ): Pair<Uri, OutputStream>? {
        val safeName = sanitizeFilename(rawFileName)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            val stream = resolver.openOutputStream(itemUri) ?: throw java.io.IOException("Could not open download")
            return itemUri to stream
        } catch (failure: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw failure
        }
    }

    fun commitIncomingDownload(context: Context, itemUri: Uri) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        if (context.contentResolver.update(itemUri, values, null, null) != 1) {
            throw java.io.IOException("Could not publish download")
        }
    }

    fun discardIncomingDownload(context: Context, itemUri: Uri) {
        context.contentResolver.delete(itemUri, null, null)
    }

    fun sanitizeFilename(raw: String): String {
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() }
            .trim()
        return leaf.takeUnless { it.isEmpty() || it == "." || it == ".." }
            ?.take(120) ?: "received-file"
    }
}
