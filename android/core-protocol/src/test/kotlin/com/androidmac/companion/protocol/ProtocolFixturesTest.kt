package com.androidmac.companion.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProtocolFixturesTest {
    private fun loadFixture(name: String): String {
        val candidates = listOf(
            File("../protocol-fixtures/$name"),
            File("../../protocol-fixtures/$name")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate protocol fixture $name from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun parsesAndRoundTripsAllSharedFixtures() {
        val identityPacket = PacketCodec.decode(loadFixture("identity.json"))
        assertEquals(ProtocolConstants.TYPE_IDENTITY, identityPacket.type)
        val identity: IdentityBody = PacketCodec.decodeBody(identityPacket)
        assertEquals(8, identity.protocolVersion)
        assertEquals(DeviceType.PHONE, identity.deviceType)
        assertEquals(1716, identity.tcpPort)
        val rebuiltIdentity = PacketCodec.decode(PacketCodec.encodeLine(identityPacket))
        assertEquals(identityPacket.type, rebuiltIdentity.type)

        val pairPacket = PacketCodec.decode(loadFixture("pair_request.json"))
        assertEquals(ProtocolConstants.TYPE_PAIR, pairPacket.type)
        val pair: PairBody = PacketCodec.decodeBody(pairPacket)
        assertTrue(pair.pair)

        val batteryPacket = PacketCodec.decode(loadFixture("battery.json"))
        assertEquals(ProtocolConstants.TYPE_BATTERY, batteryPacket.type)
        val battery: BatteryBody = PacketCodec.decodeBody(batteryPacket)
        assertEquals(82, battery.currentCharge)
        assertTrue(battery.isCharging)

        val clipboardPacket = PacketCodec.decode(loadFixture("clipboard.json"))
        assertEquals(ProtocolConstants.TYPE_CLIPBOARD, clipboardPacket.type)
        val clipboard: ClipboardBody = PacketCodec.decodeBody(clipboardPacket)
        assertEquals("Hello from Companion — café 🚀", clipboard.content)

        val notifPacket = PacketCodec.decode(loadFixture("notification.json"))
        assertEquals(ProtocolConstants.TYPE_NOTIFICATION, notifPacket.type)
        val notif: NotificationBody = PacketCodec.decodeBody(notifPacket)
        assertEquals("Messages", notif.appName)
        assertEquals("5b1e", notif.requestReplyId)

        val replyPacket = PacketCodec.decode(loadFixture("notification_reply.json"))
        assertEquals(ProtocolConstants.TYPE_NOTIFICATION_REPLY, replyPacket.type)
        val reply: NotificationReplyBody = PacketCodec.decodeBody(replyPacket)
        assertEquals("5b1e", reply.requestReplyId)
        assertEquals("On my way!", reply.message)

        val sharePacket = PacketCodec.decode(loadFixture("share_file.json"))
        assertEquals(ProtocolConstants.TYPE_SHARE_REQUEST, sharePacket.type)
        val share: ShareRequestBody = PacketCodec.decodeBody(sharePacket)
        assertEquals("vacation-photo.jpg", share.filename)
        assertEquals(1048576L, sharePacket.payloadSize)
        assertEquals(1739, sharePacket.payloadTransferInfo?.port)

        val telephonyPacket = PacketCodec.decode(loadFixture("telephony.json"))
        assertEquals(ProtocolConstants.TYPE_TELEPHONY, telephonyPacket.type)
        val telephony: TelephonyBody = PacketCodec.decodeBody(telephonyPacket)
        assertEquals("ringing", telephony.event)
        assertEquals("Ana", telephony.contactName)
    }
}
