use ferry::core::{
    DeviceReachability, DeviceSnapshot, OperationErrorCode, PairingDirection as FerryPairingDirection,
    PairingSnapshot, PairingStatus as FerryPairingStatus, TransferDirection as FerryTransferDirection,
    TransferSnapshot, TransferStatus as FerryTransferStatus,
};
use ferry::plugins::{
    battery::BatteryStatus,
    notifications::{self, Notification},
    telephony::{Call, CallState},
};
use ferry::protocol::DeviceType as FerryDeviceType;

#[derive(Clone, Debug, uniffi::Record)]
pub struct EngineConfig {
    pub data_dir: String,
    pub download_dir: Option<String>,
    pub device_name: Option<String>,
    pub enable_system_clipboard: bool,
    pub discovery_loopback: bool,
    pub discovery_port: u16,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum DeviceType {
    Desktop,
    Laptop,
    Phone,
    Tablet,
    Tv,
}

impl From<FerryDeviceType> for DeviceType {
    fn from(value: FerryDeviceType) -> Self {
        match value {
            FerryDeviceType::Desktop => Self::Desktop,
            FerryDeviceType::Laptop => Self::Laptop,
            FerryDeviceType::Phone => Self::Phone,
            FerryDeviceType::Tablet => Self::Tablet,
            FerryDeviceType::Tv => Self::Tv,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum Reachability {
    Discovered,
    Connected,
    Unavailable,
}

impl From<DeviceReachability> for Reachability {
    fn from(value: DeviceReachability) -> Self {
        match value {
            DeviceReachability::Discovered => Self::Discovered,
            DeviceReachability::Connected => Self::Connected,
            DeviceReachability::Unavailable => Self::Unavailable,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct BatteryReading {
    pub charge: u8,
    pub is_charging: bool,
}

impl From<BatteryStatus> for BatteryReading {
    fn from(value: BatteryStatus) -> Self {
        Self {
            charge: value.charge,
            is_charging: value.charging,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum CallAlertState {
    Ringing,
    Talking,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct CallAlert {
    pub state: CallAlertState,
    pub caller: Option<String>,
}

impl From<Call> for CallAlert {
    fn from(value: Call) -> Self {
        let caller = value.caller().map(ToOwned::to_owned);
        let state = match value.state {
            CallState::Ringing => CallAlertState::Ringing,
            CallState::Talking => CallAlertState::Talking,
        };
        Self { state, caller }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct DeviceInfo {
    pub device_id: String,
    pub device_name: String,
    pub device_type: DeviceType,
    pub protocol_version: u8,
    pub reachability: Reachability,
    pub paired: bool,
    pub pairing: bool,
    pub last_seen_ms: u64,
    pub battery: Option<BatteryReading>,
    pub current_call: Option<CallAlert>,
    pub incoming_capabilities: Vec<String>,
    pub outgoing_capabilities: Vec<String>,
    pub saved_addresses: Vec<String>,
    pub notifications_enabled: bool,
}

impl From<&DeviceSnapshot> for DeviceInfo {
    fn from(snapshot: &DeviceSnapshot) -> Self {
        Self {
            device_id: snapshot.device_id.clone(),
            device_name: snapshot.device_name.clone(),
            device_type: snapshot.device_type.into(),
            protocol_version: snapshot.protocol_version,
            reachability: snapshot.reachability.into(),
            paired: snapshot.paired,
            pairing: snapshot.pairing,
            last_seen_ms: snapshot.last_seen_at,
            battery: BatteryStatus::of(snapshot).map(Into::into),
            current_call: Call::of(snapshot).map(Into::into),
            incoming_capabilities: snapshot.incoming_capabilities.clone(),
            outgoing_capabilities: snapshot.outgoing_capabilities.clone(),
            saved_addresses: snapshot
                .addresses
                .iter()
                .map(|host| host.as_str().to_owned())
                .collect(),
            notifications_enabled: notifications::enabled(snapshot),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PairingDirection {
    Incoming,
    Outgoing,
}

impl From<FerryPairingDirection> for PairingDirection {
    fn from(value: FerryPairingDirection) -> Self {
        match value {
            FerryPairingDirection::Incoming => Self::Incoming,
            FerryPairingDirection::Outgoing => Self::Outgoing,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PairingStatus {
    Requested,
    AwaitingConfirmation,
    Accepted,
    Rejected,
    Expired,
    Failed,
}

impl From<FerryPairingStatus> for PairingStatus {
    fn from(value: FerryPairingStatus) -> Self {
        match value {
            FerryPairingStatus::Requested => Self::Requested,
            FerryPairingStatus::AwaitingConfirmation => Self::AwaitingConfirmation,
            FerryPairingStatus::Accepted => Self::Accepted,
            FerryPairingStatus::Rejected => Self::Rejected,
            FerryPairingStatus::Expired => Self::Expired,
            FerryPairingStatus::Failed => Self::Failed,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct PairingInfo {
    pub pairing_id: String,
    pub device_id: String,
    pub device_name: String,
    pub direction: PairingDirection,
    pub status: PairingStatus,
    pub verification_key: Option<String>,
}

impl From<&PairingSnapshot> for PairingInfo {
    fn from(snapshot: &PairingSnapshot) -> Self {
        Self {
            pairing_id: snapshot.id.to_string(),
            device_id: snapshot.device_id.clone(),
            device_name: snapshot.device_name.clone(),
            direction: snapshot.direction.into(),
            status: snapshot.status.into(),
            verification_key: snapshot.verification_code.clone(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum TransferDirection {
    Incoming,
    Outgoing,
}

impl From<FerryTransferDirection> for TransferDirection {
    fn from(value: FerryTransferDirection) -> Self {
        match value {
            FerryTransferDirection::Incoming => Self::Incoming,
            FerryTransferDirection::Outgoing => Self::Outgoing,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum TransferStatus {
    Queued,
    Connecting,
    Transferring,
    Completed,
    Cancelled,
    Failed,
}

impl From<FerryTransferStatus> for TransferStatus {
    fn from(value: FerryTransferStatus) -> Self {
        match value {
            FerryTransferStatus::Queued => Self::Queued,
            FerryTransferStatus::Connecting => Self::Connecting,
            FerryTransferStatus::Transferring => Self::Transferring,
            FerryTransferStatus::Completed => Self::Completed,
            FerryTransferStatus::Cancelled => Self::Cancelled,
            FerryTransferStatus::Failed => Self::Failed,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TransferInfo {
    pub transfer_id: String,
    pub device_id: String,
    pub direction: TransferDirection,
    pub file_name: String,
    pub total_bytes: u64,
    pub transferred_bytes: u64,
    pub status: TransferStatus,
    pub saved_path: Option<String>,
    pub error_code: Option<String>,
}

impl From<&TransferSnapshot> for TransferInfo {
    fn from(snapshot: &TransferSnapshot) -> Self {
        Self {
            transfer_id: snapshot.id.to_string(),
            device_id: snapshot.device_id.clone(),
            direction: snapshot.direction.into(),
            file_name: snapshot.file_name.clone(),
            total_bytes: snapshot.total_bytes,
            transferred_bytes: snapshot.transferred_bytes,
            status: snapshot.status.into(),
            saved_path: snapshot
                .saved_path
                .as_ref()
                .map(|path| path.to_string_lossy().into_owned()),
            error_code: snapshot.error_code.map(error_code_label),
        }
    }
}

fn error_code_label(code: OperationErrorCode) -> String {
    match code {
        OperationErrorCode::ConnectionFailed => "connection_failed",
        OperationErrorCode::ProtocolError => "protocol_error",
        OperationErrorCode::TimedOut => "timed_out",
        OperationErrorCode::Unavailable => "unavailable",
        OperationErrorCode::Internal => "internal",
    }
    .to_owned()
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct NotificationInfo {
    pub id: String,
    pub device_id: String,
    pub app_name: String,
    pub title: String,
    pub text: String,
    pub repliable: bool,
    pub actions: Vec<String>,
    pub is_clearable: bool,
    pub alert: bool,
}

impl NotificationInfo {
    pub fn from_ferry(device_id: &str, notification: &Notification, alert: bool) -> Self {
        Self {
            id: notification.id.clone(),
            device_id: device_id.to_owned(),
            app_name: notification.app_name.clone(),
            title: notification.title.clone().unwrap_or_default(),
            text: notification.text.clone().unwrap_or_default(),
            repliable: notification.repliable,
            actions: notification.actions.clone(),
            is_clearable: notification.dismissable,
            alert,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum EngineEvent {
    DeviceDiscovered { device: DeviceInfo },
    DeviceConnected { device: DeviceInfo },
    DeviceUpdated { device: DeviceInfo },
    DeviceDisconnected { device: DeviceInfo },
    DeviceForgotten { device: DeviceInfo },
    PairingRequested { pairing: PairingInfo },
    PairingUpdated { pairing: PairingInfo },
    TransferStarted { transfer: TransferInfo },
    TransferProgress { transfer: TransferInfo },
    TransferCompleted { transfer: TransferInfo },
    TransferFailed { transfer: TransferInfo },
    NotificationPosted { notification: NotificationInfo },
    NotificationRemoved { device_id: String, notification_id: String },
    CallMissed { device_id: String, caller: Option<String> },
    ClipboardUpdated { text: String },
    SettingsChanged { device_name: String, download_dir: String },
    EventsLagged { dropped: u64 },
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum EngineError {
    #[error("companion engine has already stopped")]
    AlreadyStopped,
    #[error("invalid argument: {reason}")]
    InvalidArgument { reason: String },
    #[error("not found: {reason}")]
    NotFound { reason: String },
    #[error("engine runtime error: {reason}")]
    Runtime { reason: String },
}
