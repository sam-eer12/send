package com.androidmac.companion.protocol

object ProtocolConstants {
    const val PROTOCOL_VERSION = 8
    const val DISCOVERY_UDP_PORT = 1716
    const val TCP_PORT_MIN = 1716
    const val TCP_PORT_MAX = 1764

    const val TYPE_IDENTITY = "kdeconnect.identity"
    const val TYPE_PAIR = "kdeconnect.pair"
    const val TYPE_PING = "kdeconnect.ping"
    const val TYPE_BATTERY = "kdeconnect.battery"
    const val TYPE_CLIPBOARD = "kdeconnect.clipboard"
    const val TYPE_CLIPBOARD_CONNECT = "kdeconnect.clipboard.connect"
    const val TYPE_NOTIFICATION = "kdeconnect.notification"
    const val TYPE_NOTIFICATION_REQUEST = "kdeconnect.notification.request"
    const val TYPE_NOTIFICATION_REPLY = "kdeconnect.notification.reply"
    const val TYPE_NOTIFICATION_ACTION = "kdeconnect.notification.action"
    const val TYPE_SHARE_REQUEST = "kdeconnect.share.request"
    const val TYPE_SHARE_REQUEST_UPDATE = "kdeconnect.share.request.update"
    const val TYPE_TELEPHONY = "kdeconnect.telephony"
    const val TYPE_TELEPHONY_REQUEST_MUTE = "kdeconnect.telephony.request_mute"

    val defaultIncomingCapabilities = listOf(
        TYPE_PING,
        TYPE_CLIPBOARD,
        TYPE_CLIPBOARD_CONNECT,
        TYPE_SHARE_REQUEST,
        TYPE_NOTIFICATION_REQUEST,
        TYPE_NOTIFICATION_REPLY,
        TYPE_TELEPHONY_REQUEST_MUTE
    )

    val defaultOutgoingCapabilities = listOf(
        TYPE_PING,
        TYPE_BATTERY,
        TYPE_CLIPBOARD,
        TYPE_CLIPBOARD_CONNECT,
        TYPE_NOTIFICATION,
        TYPE_SHARE_REQUEST,
        TYPE_TELEPHONY
    )
}
