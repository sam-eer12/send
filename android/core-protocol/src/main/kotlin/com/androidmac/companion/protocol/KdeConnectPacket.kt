package com.androidmac.companion.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class KdeConnectPacket(
    val id: Long,
    val type: String,
    val body: JsonObject,
    val payloadSize: Long? = null,
    val payloadTransferInfo: PayloadTransferInfo? = null
)

@Serializable
data class PayloadTransferInfo(
    val port: Int? = null
)

@Serializable
enum class DeviceType {
    @SerialName("desktop") DESKTOP,
    @SerialName("laptop") LAPTOP,
    @SerialName("phone") PHONE,
    @SerialName("tablet") TABLET,
    @SerialName("tv") TV
}

@Serializable
data class IdentityBody(
    val deviceId: String,
    val deviceName: String,
    val deviceType: DeviceType,
    val protocolVersion: Int = ProtocolConstants.PROTOCOL_VERSION,
    val tcpPort: Int? = null,
    val incomingCapabilities: List<String> = emptyList(),
    val outgoingCapabilities: List<String> = emptyList(),
    val targetDeviceId: String? = null,
    val targetProtocolVersion: String? = null
)

@Serializable
data class PairBody(
    val pair: Boolean,
    val timestamp: Long? = null
)

@Serializable
data class BatteryBody(
    val currentCharge: Int = -1,
    val isCharging: Boolean = false,
    val thresholdEvent: Int = 0
)

@Serializable
data class ClipboardBody(
    val content: String
)

@Serializable
data class ClipboardConnectBody(
    val content: String,
    val timestamp: Long
)

@Serializable
data class NotificationBody(
    val id: String,
    val isCancel: Boolean = false,
    val appName: String? = null,
    val title: String? = null,
    val text: String? = null,
    val ticker: String? = null,
    val time: String? = null,
    val isClearable: Boolean = false,
    val silent: Boolean = false,
    val requestReplyId: String? = null,
    val actions: List<String>? = null,
    val payloadHash: String? = null
)

@Serializable
data class NotificationReplyBody(
    val requestReplyId: String,
    val message: String
)

@Serializable
data class NotificationRequestBody(
    val request: Boolean = false,
    val cancel: String? = null
)

@Serializable
data class ShareRequestBody(
    val filename: String? = null,
    val lastModified: Long? = null,
    val numberOfFiles: Long? = null,
    val totalPayloadSize: Long? = null,
    val text: String? = null,
    val url: String? = null
)

@Serializable
data class TelephonyBody(
    val event: String = "",
    val isCancel: Boolean = false,
    val contactName: String? = null,
    val phoneNumber: String? = null
)
