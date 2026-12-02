package com.androidmac.companion.protocol

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

object PacketCodec {
    private val forbiddenNameChars = setOf(
        '"', '\'', ',', ';', ':', '.', '!', '?', '(', ')', '[', ']', '<', '>'
    )

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun sanitizeDeviceName(raw: String, fallback: String = "Android Phone"): String {
        val builder = StringBuilder()
        var codePoints = 0
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val charCount = Character.charCount(cp)
            i += charCount
            if (Character.isISOControl(cp)) continue
            if (charCount == 1 && raw[i - 1] in forbiddenNameChars) continue
            builder.appendCodePoint(cp)
        }
        val trimmed = builder.toString().trim()
        if (trimmed.isEmpty()) return fallback
        val out = StringBuilder()
        var j = 0
        while (j < trimmed.length && codePoints < 32) {
            val cp = trimmed.codePointAt(j)
            j += Character.charCount(cp)
            out.appendCodePoint(cp)
            codePoints++
        }
        return out.toString().trim().ifEmpty { fallback }
    }

    fun decode(rawJson: String): KdeConnectPacket {
        return json.decodeFromString(rawJson.trim())
    }

    fun encodeLine(packet: KdeConnectPacket): String {
        return json.encodeToString(packet) + "\n"
    }

    inline fun <reified T> decodeBody(packet: KdeConnectPacket): T {
        return json.decodeFromJsonElement(packet.body)
    }

    fun decodeIdentity(packet: KdeConnectPacket): IdentityBody {
        require(packet.type == ProtocolConstants.TYPE_IDENTITY)
        val targetVersion = packet.body["targetProtocolVersion"]?.jsonPrimitive?.contentOrNull
        val fields = JsonObject(packet.body - "targetProtocolVersion")
        val identity = json.decodeFromJsonElement<IdentityBody>(fields)
            .copy(targetProtocolVersion = targetVersion)
        require(identity.protocolVersion == ProtocolConstants.PROTOCOL_VERSION)
        require(Regex("[A-Za-z0-9_-]{32,38}").matches(identity.deviceId))
        require(identity.deviceName.codePointCount(0, identity.deviceName.length) in 1..32)
        require(identity.deviceName.none { it.isISOControl() || it in forbiddenNameChars })
        return identity
    }

    fun decodeDiscoveryDatagram(
        bytes: ByteArray,
        length: Int,
        allowedPorts: IntRange = ProtocolConstants.TCP_PORT_MIN..ProtocolConstants.TCP_PORT_MAX
    ): IdentityBody {
        require(length in 1..(MAX_IDENTITY_BYTES + 1)) { "Invalid discovery datagram size" }
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, 0, length))
            .toString()
        var line = if (text.endsWith('\n')) text.dropLast(1) else text
        if (line.endsWith('\r')) line = line.dropLast(1)
        require('\n' !in line && '\r' !in line) { "Discovery datagram must contain a single frame" }
        val packet = decode(line)
        val identity = decodeIdentity(packet)
        val port = requireNotNull(identity.tcpPort) { "Discovery identity missing tcpPort" }
        require(port in allowedPorts) {
            "Discovery tcpPort out of range"
        }
        return identity
    }

    inline fun <reified T> buildPacket(
        id: Long,
        type: String,
        body: T,
        payloadSize: Long? = null,
        payloadPort: Int? = null
    ): KdeConnectPacket {
        val bodyObj = json.encodeToJsonElement(body).jsonObject
        val transferInfo = payloadPort?.let { PayloadTransferInfo(port = it) }
        return KdeConnectPacket(
            id = id,
            type = type,
            body = bodyObj,
            payloadSize = payloadSize,
            payloadTransferInfo = transferInfo
        )
    }
}
