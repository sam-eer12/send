package com.androidmac.companion.protocol

import java.io.InputStream
import java.io.OutputStream

object ControlHandshake {
    fun writeDialIdentity(output: OutputStream, local: IdentityBody, peer: IdentityBody) {
        val targeted = local.copy(
            tcpPort = null,
            targetDeviceId = peer.deviceId,
            targetProtocolVersion = ProtocolConstants.PROTOCOL_VERSION.toString()
        )
        output.writePacket(packet(targeted), MAX_IDENTITY_BYTES)
    }

    fun readDialIdentity(input: InputStream, local: IdentityBody): IdentityBody {
        val remote = readIdentity(input)
        require(remote.targetDeviceId == null || remote.targetDeviceId == local.deviceId)
        require(remote.targetProtocolVersion == null || remote.targetProtocolVersion == local.protocolVersion.toString())
        require(remote.deviceId != local.deviceId)
        return remote
    }

    fun exchangeIdentity(
        input: InputStream,
        output: OutputStream,
        local: IdentityBody,
        plaintextPeer: IdentityBody,
        minProtocolVersion: Int = ProtocolConstants.PROTOCOL_VERSION
    ): IdentityBody {
        output.writePacket(packet(local), MAX_IDENTITY_BYTES)
        val authenticated = readIdentity(input)
        require(authenticated.deviceId == plaintextPeer.deviceId)
        require(authenticated.protocolVersion == plaintextPeer.protocolVersion)
        require(authenticated.protocolVersion >= minProtocolVersion)
        return authenticated
    }

    fun packet(identity: IdentityBody): KdeConnectPacket =
        PacketCodec.buildPacket(nextPacketId(), ProtocolConstants.TYPE_IDENTITY, identity)

    private fun readIdentity(input: InputStream): IdentityBody =
        PacketCodec.decodeIdentity(requireNotNull(input.readPacket(MAX_IDENTITY_BYTES)))
}
