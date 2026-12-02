package com.androidmac.companion.protocol

data class TrustedPeerRecord(
    val deviceId: String,
    val certificateDer: ByteArray,
    val deviceName: String,
    val deviceType: DeviceType,
    val lastTrustedProtocolVersion: Int = ProtocolConstants.PROTOCOL_VERSION,
    val lastAddress: String? = null,
    val lastPort: Int? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrustedPeerRecord) return false
        return deviceId == other.deviceId &&
            certificateDer.contentEquals(other.certificateDer) &&
            deviceName == other.deviceName &&
            deviceType == other.deviceType &&
            lastTrustedProtocolVersion == other.lastTrustedProtocolVersion &&
            lastAddress == other.lastAddress &&
            lastPort == other.lastPort
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + certificateDer.contentHashCode()
        result = 31 * result + deviceName.hashCode()
        result = 31 * result + deviceType.hashCode()
        result = 31 * result + lastTrustedProtocolVersion
        result = 31 * result + (lastAddress?.hashCode() ?: 0)
        result = 31 * result + (lastPort ?: 0)
        return result
    }

    override fun toString(): String =
        "TrustedPeerRecord(deviceId=$deviceId, deviceName=$deviceName, deviceType=$deviceType, " +
            "lastTrustedProtocolVersion=$lastTrustedProtocolVersion, lastAddress=$lastAddress, lastPort=$lastPort)"
}

interface PeerTrustStore {
    fun get(deviceId: String): TrustedPeerRecord?
    fun all(): List<TrustedPeerRecord>
    fun remember(record: TrustedPeerRecord)
    fun updateEndpoint(
        deviceId: String,
        deviceName: String,
        deviceType: DeviceType,
        protocolVersion: Int,
        address: String?,
        port: Int?
    )
    fun forget(deviceId: String)
}

class InMemoryPeerTrustStore(initial: List<TrustedPeerRecord> = emptyList()) : PeerTrustStore {
    private val records = LinkedHashMap<String, TrustedPeerRecord>()

    init {
        synchronized(records) {
            initial.forEach { records[it.deviceId] = it }
        }
    }

    override fun get(deviceId: String): TrustedPeerRecord? = synchronized(records) {
        records[deviceId]
    }

    override fun all(): List<TrustedPeerRecord> = synchronized(records) {
        records.values.toList()
    }

    override fun remember(record: TrustedPeerRecord) {
        synchronized(records) {
            records[record.deviceId] = record
        }
    }

    override fun updateEndpoint(
        deviceId: String,
        deviceName: String,
        deviceType: DeviceType,
        protocolVersion: Int,
        address: String?,
        port: Int?
    ) {
        synchronized(records) {
            val existing = records[deviceId] ?: return
            records[deviceId] = existing.copy(
                deviceName = deviceName,
                deviceType = deviceType,
                lastTrustedProtocolVersion = maxOf(existing.lastTrustedProtocolVersion, protocolVersion),
                lastAddress = address ?: existing.lastAddress,
                lastPort = port ?: existing.lastPort
            )
        }
    }

    override fun forget(deviceId: String) {
        synchronized(records) {
            records.remove(deviceId)
        }
    }
}
