mod runtime;
pub mod types;

use std::sync::Arc;

use runtime::EngineRuntime;
pub use types::{
    BatteryReading, CallAlert, CallAlertState, DeviceInfo, DeviceType, EngineConfig, EngineError,
    EngineEvent, NotificationInfo, PairingDirection, PairingInfo, PairingStatus, Reachability,
    TransferDirection, TransferInfo, TransferStatus,
};

uniffi::setup_scaffolding!();

#[uniffi::export(callback_interface)]
pub trait EngineEventListener: Send + Sync {
    fn on_event(&self, event: EngineEvent);
}

#[derive(uniffi::Object)]
pub struct CompanionEngine {
    inner: EngineRuntime,
}

#[uniffi::export]
impl CompanionEngine {
    #[uniffi::constructor]
    pub fn start(
        config: EngineConfig,
        listener: Box<dyn EngineEventListener>,
    ) -> Result<Arc<Self>, EngineError> {
        let inner = EngineRuntime::start(config, listener)?;
        Ok(Arc::new(Self { inner }))
    }

    pub fn shutdown(&self) -> Result<(), EngineError> {
        self.inner.shutdown()
    }

    pub fn local_device_id(&self) -> String {
        self.inner.local_device_id()
    }

    pub fn local_device_name(&self) -> String {
        self.inner.local_device_name()
    }

    pub fn download_dir(&self) -> Result<String, EngineError> {
        self.inner.download_dir()
    }

    pub fn set_download_dir(&self, path: Option<String>) -> Result<String, EngineError> {
        self.inner.set_download_dir(path)
    }

    pub fn set_device_name(&self, name: Option<String>) -> Result<String, EngineError> {
        self.inner.set_device_name(name)
    }

    pub fn list_devices(&self) -> Result<Vec<DeviceInfo>, EngineError> {
        self.inner.list_devices()
    }

    pub fn list_pairings(&self) -> Result<Vec<PairingInfo>, EngineError> {
        self.inner.list_pairings()
    }

    pub fn list_transfers(&self) -> Result<Vec<TransferInfo>, EngineError> {
        self.inner.list_transfers()
    }

    pub fn list_notifications(&self, device_id: String) -> Result<Vec<NotificationInfo>, EngineError> {
        self.inner.list_notifications(&device_id)
    }

    pub fn announce_discovery(&self) -> Result<(), EngineError> {
        self.inner.announce_discovery()
    }

    pub fn connect_address(&self, address: String) -> Result<DeviceInfo, EngineError> {
        self.inner.connect_address(&address)
    }

    pub fn set_device_addresses(
        &self,
        device_id: String,
        addresses: Vec<String>,
    ) -> Result<Vec<String>, EngineError> {
        self.inner.set_device_addresses(&device_id, addresses)
    }

    pub fn start_pairing(&self, device_id: String) -> Result<PairingInfo, EngineError> {
        self.inner.start_pairing(&device_id)
    }

    pub fn accept_pairing(&self, pairing_id: String) -> Result<PairingInfo, EngineError> {
        self.inner.accept_pairing(&pairing_id)
    }

    pub fn cancel_pairing(&self, pairing_id: String) -> Result<PairingInfo, EngineError> {
        self.inner.cancel_pairing(&pairing_id)
    }

    pub fn forget_device(&self, device_id: String) -> Result<(), EngineError> {
        self.inner.forget_device(&device_id)
    }

    pub fn send_file(&self, device_id: String, file_path: String) -> Result<String, EngineError> {
        self.inner.send_file(&device_id, &file_path)
    }

    pub fn cancel_transfer(&self, transfer_id: String) -> Result<TransferInfo, EngineError> {
        self.inner.cancel_transfer(&transfer_id)
    }

    pub fn send_clipboard(&self, device_id: String, text: String) -> Result<(), EngineError> {
        self.inner.send_clipboard(&device_id, text)
    }

    pub fn set_clipboard_sync_enabled(&self, enabled: bool) -> Result<(), EngineError> {
        self.inner.set_clipboard_sync_enabled(enabled)
    }

    pub fn clipboard_sync_enabled(&self) -> Result<bool, EngineError> {
        self.inner.clipboard_sync_enabled()
    }

    pub fn set_notifications_enabled(
        &self,
        device_id: String,
        enabled: bool,
    ) -> Result<(), EngineError> {
        self.inner.set_notifications_enabled(&device_id, enabled)
    }

    pub fn reply_notification(
        &self,
        device_id: String,
        notification_id: String,
        message: String,
    ) -> Result<(), EngineError> {
        self.inner
            .reply_notification(&device_id, &notification_id, &message)
    }

    pub fn dismiss_notification(
        &self,
        device_id: String,
        notification_id: String,
    ) -> Result<(), EngineError> {
        self.inner
            .dismiss_notification(&device_id, &notification_id)
    }

    pub fn mute_ringer(&self, device_id: String) -> Result<(), EngineError> {
        self.inner.mute_ringer(&device_id)
    }

    pub fn publish_local_battery(&self, charge: u8, is_charging: bool) -> Result<(), EngineError> {
        self.inner.publish_local_battery(charge, is_charging)
    }

    pub fn send_local_battery(
        &self,
        device_id: String,
        charge: u8,
        is_charging: bool,
    ) -> Result<(), EngineError> {
        self.inner.send_local_battery(&device_id, charge, is_charging)
    }
}

#[uniffi::export]
pub fn engine_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}
