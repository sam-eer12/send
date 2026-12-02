package com.androidmac.companion.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

const val MAX_IDENTITY_BYTES = 8 * 1024
const val MAX_PACKET_BYTES = 64 * 1024

private val lastPacketId = AtomicLong()

fun nextPacketId(): Long = lastPacketId.updateAndGet { previous ->
    maxOf(System.currentTimeMillis(), previous + 1)
}

fun InputStream.readPacket(maxBytes: Int = MAX_PACKET_BYTES): KdeConnectPacket? {
    val line = ByteArrayOutputStream()
    while (true) {
        when (val byte = read()) {
            -1 -> if (line.size() == 0) return null else throw EOFException("Incomplete packet")
            '\n'.code -> {
                val text = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(line.toByteArray()))
                return PacketCodec.decode(text.toString())
            }
            else -> {
                if (line.size() == maxBytes) throw IOException("Packet exceeds the size limit")
                line.write(byte)
            }
        }
    }
}

fun OutputStream.writePacket(packet: KdeConnectPacket, maxBytes: Int = MAX_PACKET_BYTES) {
    val line = PacketCodec.encodeLine(packet).toByteArray(Charsets.UTF_8)
    if (line.size - 1 > maxBytes) throw IOException("Packet exceeds the size limit")
    write(line)
    flush()
}

fun pairingCode(localKey: ByteArray, peerKey: ByteArray, timestamp: Long): String {
    val firstDifference = (0 until minOf(localKey.size, peerKey.size))
        .firstOrNull { localKey[it] != peerKey[it] }
    val localFirst = if (firstDifference == null) {
        localKey.size >= peerKey.size
    } else {
        (localKey[firstDifference].toInt() and 255) > (peerKey[firstDifference].toInt() and 255)
    }
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(if (localFirst) localKey else peerKey)
    digest.update(if (localFirst) peerKey else localKey)
    return digest.digest(timestamp.toString().toByteArray(Charsets.UTF_8))
        .take(4).joinToString("") { "%02X".format(it.toInt() and 255) }
}
