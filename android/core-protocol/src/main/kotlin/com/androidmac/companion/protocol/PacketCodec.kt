package com.androidmac.companion.protocol

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object PacketCodec {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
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
        require(identity.deviceName.none { it.isISOControl() })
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
