package com.androidmac.companion.protocol

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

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
