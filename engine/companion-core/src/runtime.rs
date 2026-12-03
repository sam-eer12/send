use std::{
    path::PathBuf,
    sync::{Arc, Mutex},
    time::{SystemTime, UNIX_EPOCH},
};

use ferry::{
    core::{Core, CoreError, EventData, Host, SettingsPatch},
    daemon::{ControlMode, RunRequest, RunningService},
    plugins::{
        self,
        battery::{self, BatteryBody},
        clipboard::{self, ClipboardPlugin, ClipboardSnapshot, ClipboardSyncError},
        notifications::{NotificationError, NotificationPosted, NotificationRemoved, NotificationsPlugin},
        share::{self, SendPathError},
        telephony::{self, CallMissed, TelephonyError},
    },
    protocol::Packet,
    store::Store,
};
use tokio::{
    runtime::Runtime,
    sync::{broadcast::error::RecvError, watch},
    task::JoinHandle,
};
use uuid::Uuid;

use crate::{
    EngineEventListener,
    types::{
        DeviceInfo, EngineConfig, EngineError, EngineEvent, NotificationInfo, PairingInfo,
        TransferInfo,
    },
};

pub struct EngineRuntime {
    runtime: Runtime,
    state: Mutex<Option<ActiveEngine>>,
}

struct ActiveEngine {
    service: RunningService,
    core: Core,
    clipboard: Arc<ClipboardPlugin>,
    notifications: Arc<NotificationsPlugin>,
    shutdown_tx: watch::Sender<bool>,
    event_task: JoinHandle<()>,
}

impl EngineRuntime {
    pub fn start(
        config: EngineConfig,
        listener: Box<dyn EngineEventListener>,
    ) -> Result<Self, EngineError> {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("companion-core")
            .enable_all()
            .build()
            .map_err(|err| EngineError::Runtime {
                reason: format!("failed to build tokio runtime: {err}"),
            })?;

        let data_dir = PathBuf::from(&config.data_dir);
        let download_dir = config
            .download_dir
            .filter(|dir| !dir.trim().is_empty())
            .map(PathBuf::from);
        runtime.block_on(async {
            let store = Store::open(&data_dir).await?;
            if store.cached(&clipboard::SYNC_ENABLED)?.is_none() {
                store.set(&clipboard::SYNC_ENABLED, &false).await?;
            }
            Ok::<(), ferry::store::StoreError>(())
        }).map_err(|error| EngineError::Runtime {
            reason: format!("failed to load clipboard preferences: {error}"),
        })?;
        let request = RunRequest {
            control: ControlMode::Stored { force: false },
            download_dir,
            data_dir: Some(data_dir),
            device_name: config.device_name.filter(|name| !name.trim().is_empty()),
            discovery_loopback: config.discovery_loopback,
            discovery_port: config.discovery_port,
            system_clipboard: config.enable_system_clipboard,
        };

        let captured = Arc::new(Mutex::new(None));
        let captured_slot = captured.clone();

        let service = runtime
            .block_on(RunningService::start_with(request, move |clipboard| {
                let parts = plugins::builtin_parts(clipboard);
                *captured_slot
                    .lock()
                    .unwrap_or_else(std::sync::PoisonError::into_inner) =
                    Some((parts.clipboard, parts.notifications));
                parts.core
            }))
            .map_err(|err| EngineError::Runtime {
                reason: format!("failed to start ferry service: {err}"),
            })?;

        let (clipboard, notifications) = captured
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
            .take()
            .ok_or_else(|| EngineError::Runtime {
                reason: "plugin parts were not initialized".to_owned(),
            })?;

        let core = service.core().clone();
        let mut events = core.subscribe();
        let listener: Arc<dyn EngineEventListener> = Arc::from(listener);
        let (shutdown_tx, _) = watch::channel(false);

        let event_task = runtime.spawn(async move {
            loop {
                match events.recv().await {
                    Ok(core_event) => {
                        if let Some(mapped) = map_core_event(core_event.event) {
                            listener.on_event(mapped);
                        }
                    }
                    Err(RecvError::Lagged(dropped)) => {
                        tracing::warn!(dropped, "companion event subscriber lagged");
                        listener.on_event(EngineEvent::EventsLagged { dropped });
                    }
                    Err(RecvError::Closed) => break,
                }
            }
        });

        tracing::info!("companion core started");

        Ok(Self {
            runtime,
            state: Mutex::new(Some(ActiveEngine {
                service,
                core,
                clipboard,
                notifications,
                shutdown_tx,
                event_task,
            })),
        })
    }

    pub fn shutdown(&self) -> Result<(), EngineError> {
        let active = {
            let mut guard = self
                .state
                .lock()
                .map_err(|_| EngineError::Runtime {
                    reason: "engine lock poisoned".to_owned(),
                })?;
            guard.take().ok_or(EngineError::AlreadyStopped)?
        };
        let _ = active.shutdown_tx.send(true);
        active.event_task.abort();
        self.runtime
            .block_on(active.service.shutdown())
            .map_err(|err| EngineError::Runtime {
                reason: format!("failed to shut down ferry service: {err}"),
            })?;
        tracing::info!("companion core stopped");
        Ok(())
    }

    fn with_active<T>(&self, f: impl FnOnce(&ActiveEngine, &Runtime) -> Result<T, EngineError>) -> Result<T, EngineError> {
        let guard = self.state.lock().map_err(|_| EngineError::Runtime {
            reason: "engine lock poisoned".to_owned(),
        })?;
        let active = guard.as_ref().ok_or(EngineError::AlreadyStopped)?;
        f(active, &self.runtime)
    }

    fn active_core(&self) -> Result<(Core, watch::Receiver<bool>), EngineError> {
        let guard = self.state.lock().map_err(|_| EngineError::Runtime {
            reason: "engine lock poisoned".to_owned(),
        })?;
        let active = guard.as_ref().ok_or(EngineError::AlreadyStopped)?;
        Ok((active.core.clone(), active.shutdown_tx.subscribe()))
    }

    pub fn local_device_id(&self) -> String {
        self.with_active(|active, _| Ok(active.core.local_device_id().to_owned()))
            .unwrap_or_default()
    }

    pub fn local_device_name(&self) -> String {
        self.with_active(|active, _| Ok(active.core.local_device_name()))
            .unwrap_or_default()
    }

    pub fn download_dir(&self) -> Result<String, EngineError> {
        let (core, _) = self.active_core()?;
        let settings = core.settings().map_err(map_core_error)?;
        Ok(settings.download_dir.to_string_lossy().into_owned())
    }

    pub fn set_download_dir(&self, path: Option<String>) -> Result<String, EngineError> {
        let (core, _) = self.active_core()?;
        let snapshot = self
            .runtime
            .block_on(core.update_settings(SettingsPatch {
                download_dir: Some(path.map(PathBuf::from)),
                ..Default::default()
            }))
            .map_err(map_core_error)?;
        Ok(snapshot.download_dir.to_string_lossy().into_owned())
    }

    pub fn set_device_name(&self, name: Option<String>) -> Result<String, EngineError> {
        let (core, _) = self.active_core()?;
        let snapshot = self
            .runtime
            .block_on(core.update_settings(SettingsPatch {
                device_name: Some(name),
                ..Default::default()
            }))
            .map_err(map_core_error)?;
        Ok(snapshot.device_name)
    }

    pub fn list_devices(&self) -> Result<Vec<DeviceInfo>, EngineError> {
        self.with_active(|active, _| {
            let devices = active.core.devices().map_err(map_core_error)?;
            Ok(devices.iter().map(DeviceInfo::from).collect())
        })
    }

    pub fn list_pairings(&self) -> Result<Vec<PairingInfo>, EngineError> {
        self.with_active(|active, _| {
            let pairings = active.core.pairings().map_err(map_core_error)?;
            Ok(pairings.iter().map(PairingInfo::from).collect())
        })
    }

    pub fn list_transfers(&self) -> Result<Vec<TransferInfo>, EngineError> {
        self.with_active(|active, _| {
            let transfers = active.core.transfers().list();
            Ok(transfers.iter().map(TransferInfo::from).collect())
        })
    }

    pub fn list_notifications(&self, device_id: &str) -> Result<Vec<NotificationInfo>, EngineError> {
        self.with_active(|active, _| {
            let ctx = active.core.plugin_context();
            let list = active
                .notifications
                .notifications(&ctx, device_id)
                .map_err(map_core_error)?;
            Ok(list
                .iter()
                .map(|notification| NotificationInfo::from_ferry(device_id, notification, false))
                .collect())
        })
    }

    pub fn announce_discovery(&self) -> Result<(), EngineError> {
        let (core, _) = self.active_core()?;
        match core.announce() {
            Ok(()) | Err(CoreError::CommandQueueFull) => Ok(()),
            Err(error) => Err(map_core_error(error)),
        }
    }

    pub fn connect_address(&self, address: &str) -> Result<DeviceInfo, EngineError> {
        let host: Host = address.parse().map_err(map_core_error)?;
        let (core, mut shutdown_rx) = self.active_core()?;
        let snapshot = self.runtime.block_on(async move {
            tokio::select! {
                biased;
                _ = shutdown_rx.wait_for(|stopped| *stopped) => Err(EngineError::AlreadyStopped),
                result = core.connect_address(host) => result.map_err(map_core_error),
            }
        })?;
        Ok(DeviceInfo::from(&snapshot))
    }

    pub fn set_device_addresses(
        &self,
        device_id: &str,
        addresses: Vec<String>,
    ) -> Result<Vec<String>, EngineError> {
        let hosts = addresses
            .into_iter()
            .map(|addr| addr.parse::<Host>())
            .collect::<Result<Vec<_>, _>>()
            .map_err(map_core_error)?;
        let (core, _) = self.active_core()?;
        let saved = self
            .runtime
            .block_on(core.set_device_addresses(device_id, hosts))
            .map_err(map_core_error)?;
        Ok(saved
            .into_iter()
            .map(|host| host.as_str().to_owned())
            .collect())
    }

    pub fn start_pairing(&self, device_id: &str) -> Result<PairingInfo, EngineError> {
        let (core, _) = self.active_core()?;
        let snapshot = self
            .runtime
            .block_on(core.start_outgoing_pairing(device_id))
            .map_err(map_core_error)?;
        Ok(PairingInfo::from(&snapshot))
    }

    pub fn accept_pairing(&self, pairing_id: &str) -> Result<PairingInfo, EngineError> {
        let uuid = parse_uuid(pairing_id)?;
        let (core, _) = self.active_core()?;
        let snapshot = self
            .runtime
            .block_on(core.accept_pairing(uuid))
            .map_err(map_core_error)?;
        Ok(PairingInfo::from(&snapshot))
    }

    pub fn cancel_pairing(&self, pairing_id: &str) -> Result<PairingInfo, EngineError> {
        let uuid = parse_uuid(pairing_id)?;
        let (core, _) = self.active_core()?;
        let snapshot = self
            .runtime
            .block_on(core.cancel_pairing(uuid))
            .map_err(map_core_error)?;
        Ok(PairingInfo::from(&snapshot))
    }

    pub fn forget_device(&self, device_id: &str) -> Result<(), EngineError> {
        let (core, _) = self.active_core()?;
        self.runtime
            .block_on(core.forget_device(device_id))
            .map_err(map_core_error)
    }

    pub fn send_file(&self, device_id: &str, file_path: &str) -> Result<String, EngineError> {
        let (core, _) = self.active_core()?;
        let ctx = core.plugin_context();
        let path = PathBuf::from(file_path);
        let snapshot = self
            .runtime
            .block_on(share::send_path(&ctx, device_id, &path))
            .map_err(map_send_path_error)?;
        Ok(snapshot.id.to_string())
    }

    pub fn cancel_transfer(&self, transfer_id: &str) -> Result<TransferInfo, EngineError> {
        let uuid = parse_uuid(transfer_id)?;
        let (core, _) = self.active_core()?;
        let snapshot = core.cancel_transfer(uuid).map_err(map_core_error)?;
        Ok(TransferInfo::from(&snapshot))
    }

    pub fn send_clipboard(&self, device_id: &str, text: String) -> Result<(), EngineError> {
        if text.is_empty() {
            return Err(map_clipboard_error(ClipboardSyncError::Empty));
        }
        if text.len() > clipboard::MAX_CLIPBOARD_TEXT_BYTES {
            return Err(map_clipboard_error(ClipboardSyncError::TextTooLarge {
                limit: clipboard::MAX_CLIPBOARD_TEXT_BYTES,
            }));
        }
        let (core, _) = self.active_core()?;
        let ctx = core.plugin_context();
        let timestamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_or(0, |time| time.as_millis() as u64);
        let packet = clipboard::build_packet(timestamp, text)
            .map_err(|_| map_core_error(CoreError::Internal))?;
        ctx.send(device_id, packet).map_err(map_core_error)
    }

    pub fn clipboard_sync_enabled(&self) -> Result<bool, EngineError> {
        self.with_active(|active, _| {
            let ctx = active.core.plugin_context();
            Ok(active.clipboard.snapshot(&ctx).sync_enabled)
        })
    }

    pub fn set_clipboard_sync_enabled(&self, enabled: bool) -> Result<(), EngineError> {
        let (core, clipboard) =
            self.with_active(|active, _| Ok((active.core.clone(), active.clipboard.clone())))?;
        let ctx = core.plugin_context();
        self.runtime
            .block_on(clipboard.set_sync_enabled(&ctx, enabled))
            .map(|_| ())
            .map_err(map_clipboard_error)
    }

    pub fn set_notifications_enabled(&self, device_id: &str, enabled: bool) -> Result<(), EngineError> {
        let (core, notifications) =
            self.with_active(|active, _| Ok((active.core.clone(), active.notifications.clone())))?;
        let ctx = core.plugin_context();
        self.runtime
            .block_on(notifications.set_enabled(&ctx, device_id, enabled))
            .map_err(map_notification_error)
    }

    pub fn reply_notification(
        &self,
        device_id: &str,
        notification_id: &str,
        message: &str,
    ) -> Result<(), EngineError> {
        self.with_active(|active, _| {
            let ctx = active.core.plugin_context();
            active
                .notifications
                .reply(&ctx, device_id, notification_id, message)
                .map_err(map_notification_error)
        })
    }

    pub fn dismiss_notification(&self, device_id: &str, notification_id: &str) -> Result<(), EngineError> {
        self.with_active(|active, _| {
            let ctx = active.core.plugin_context();
            active
                .notifications
                .dismiss(&ctx, device_id, notification_id)
                .map_err(map_notification_error)
        })
    }

    pub fn mute_ringer(&self, device_id: &str) -> Result<(), EngineError> {
        self.with_active(|active, _| {
            let ctx = active.core.plugin_context();
            telephony::mute_ringer(&ctx, device_id).map_err(map_telephony_error)
        })
    }

    pub fn publish_local_battery(&self, charge: u8, is_charging: bool) -> Result<(), EngineError> {
        let packet = build_local_battery_packet(charge, is_charging)?;
        let (core, _) = self.active_core()?;
        core.plugin_context().broadcast(&packet, None);
        Ok(())
    }

    pub fn send_local_battery(
        &self,
        device_id: &str,
        charge: u8,
        is_charging: bool,
    ) -> Result<(), EngineError> {
        let packet = build_local_battery_packet(charge, is_charging)?;
        let (core, _) = self.active_core()?;
        match core.plugin_context().send(device_id, packet) {
            Ok(()) | Err(CoreError::UnsupportedByPeer) => Ok(()),
            Err(error) => Err(map_core_error(error)),
        }
    }
}

fn build_local_battery_packet(charge: u8, is_charging: bool) -> Result<Packet, EngineError> {
    let clamped = charge.min(100);
    let threshold_event = i64::from(clamped <= 15 && !is_charging);
    let timestamp = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |time| time.as_millis() as u64);
    let body = BatteryBody {
        current_charge: i64::from(clamped),
        is_charging,
        threshold_event,
    };
    Packet::from_body(timestamp, battery::PACKET_TYPE, &body)
        .map_err(|_| map_core_error(CoreError::Internal))
}

impl Drop for EngineRuntime {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.state.lock()
            && let Some(active) = guard.take()
        {
            let _ = active.shutdown_tx.send(true);
            active.event_task.abort();
            let _ = self.runtime.block_on(active.service.shutdown());
        }
    }
}

fn map_core_event(event: EventData) -> Option<EngineEvent> {
    match event {
        EventData::DeviceDiscovered(device) => Some(EngineEvent::DeviceDiscovered {
            device: DeviceInfo::from(&device),
        }),
        EventData::DeviceConnected(device) => Some(EngineEvent::DeviceConnected {
            device: DeviceInfo::from(&device),
        }),
        EventData::DeviceUpdated(device) => Some(EngineEvent::DeviceUpdated {
            device: DeviceInfo::from(&device),
        }),
        EventData::DeviceDisconnected(device) => Some(EngineEvent::DeviceDisconnected {
            device: DeviceInfo::from(&device),
        }),
        EventData::DeviceForgotten(device) => Some(EngineEvent::DeviceForgotten {
            device: DeviceInfo::from(&device),
        }),
        EventData::PairingRequested(pairing) => Some(EngineEvent::PairingRequested {
            pairing: PairingInfo::from(&pairing),
        }),
        EventData::PairingUpdated(pairing) => Some(EngineEvent::PairingUpdated {
            pairing: PairingInfo::from(&pairing),
        }),
        EventData::TransferStarted(transfer) => Some(EngineEvent::TransferStarted {
            transfer: TransferInfo::from(&transfer),
        }),
        EventData::TransferProgress(transfer) => Some(EngineEvent::TransferProgress {
            transfer: TransferInfo::from(&transfer),
        }),
        EventData::TransferCompleted(transfer) => Some(EngineEvent::TransferCompleted {
            transfer: TransferInfo::from(&transfer),
        }),
        EventData::TransferFailed(transfer) => Some(EngineEvent::TransferFailed {
            transfer: TransferInfo::from(&transfer),
        }),
        EventData::SettingsChanged(settings) => Some(EngineEvent::SettingsChanged {
            device_name: settings.device_name,
            download_dir: settings.download_dir.to_string_lossy().into_owned(),
        }),
        EventData::Plugin(plugin_event) => {
            if let Some(posted) = plugin_event.decode::<NotificationPosted>() {
                return Some(EngineEvent::NotificationPosted {
                    notification: NotificationInfo::from_ferry(
                        &posted.device_id,
                        &posted.notification,
                        posted.alert,
                    ),
                });
            }
            if let Some(removed) = plugin_event.decode::<NotificationRemoved>() {
                return Some(EngineEvent::NotificationRemoved {
                    device_id: removed.device_id,
                    notification_id: removed.id,
                });
            }
            if let Some(missed) = plugin_event.decode::<CallMissed>() {
                let caller = missed.caller().map(ToOwned::to_owned);
                return Some(EngineEvent::CallMissed {
                    device_id: missed.device_id,
                    caller,
                });
            }
            if let Some(clipboard) = plugin_event.decode::<ClipboardSnapshot>() {
                return Some(EngineEvent::ClipboardUpdated {
                    text: clipboard.text,
                });
            }
            None
        }
    }
}

fn parse_uuid(value: &str) -> Result<Uuid, EngineError> {
    Uuid::parse_str(value).map_err(|err| EngineError::InvalidArgument {
        reason: format!("invalid uuid: {err}"),
    })
}

fn map_core_error(error: CoreError) -> EngineError {
    match error {
        CoreError::UnknownDevice | CoreError::UnknownPairing | CoreError::UnknownTransfer => {
            EngineError::NotFound {
                reason: error.code().to_owned(),
            }
        }
        CoreError::InvalidFileName
        | CoreError::InvalidDeviceName
        | CoreError::InvalidDownloadDir
        | CoreError::InvalidSettings
        | CoreError::InvalidDiscoveryAddress
        | CoreError::TooManyAddresses
        | CoreError::InvalidPairingDirection
        | CoreError::InvalidPairingState
        | CoreError::InvalidTransferState
        | CoreError::TransferTooLarge { .. } => EngineError::InvalidArgument {
            reason: error.code().to_owned(),
        },
        _ => EngineError::Runtime {
            reason: error.code().to_owned(),
        },
    }
}

fn map_send_path_error(error: SendPathError) -> EngineError {
    match error {
        SendPathError::Core(core_err) => map_core_error(core_err),
        SendPathError::File(io_err) => EngineError::InvalidArgument {
            reason: format!("file_error: {}", io_err.kind()),
        },
    }
}

fn map_clipboard_error(error: ClipboardSyncError) -> EngineError {
    match error {
        ClipboardSyncError::Core(core_err) => map_core_error(core_err),
        ClipboardSyncError::Empty | ClipboardSyncError::TextTooLarge { .. } => {
            EngineError::InvalidArgument {
                reason: error.code().to_owned(),
            }
        }
    }
}

fn map_notification_error(error: NotificationError) -> EngineError {
    match error {
        NotificationError::Core(core_err) => map_core_error(core_err),
        NotificationError::NotFound => EngineError::NotFound {
            reason: error.code().to_owned(),
        },
        NotificationError::NotRepliable
        | NotificationError::NotDismissable
        | NotificationError::UnknownAction
        | NotificationError::EmptyReply => EngineError::InvalidArgument {
            reason: error.code().to_owned(),
        },
    }
}

fn map_telephony_error(error: TelephonyError) -> EngineError {
    match error {
        TelephonyError::Core(core_err) => map_core_error(core_err),
        TelephonyError::NotRinging => EngineError::InvalidArgument {
            reason: error.code().to_owned(),
        },
    }
}
