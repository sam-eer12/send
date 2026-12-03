use std::{
    fs,
    path::PathBuf,
    sync::{Arc, Mutex},
};

use companion_core::{CompanionEngine, EngineConfig, EngineEvent, EngineEventListener, engine_version};
use ferry::{
    plugins::{
        battery::BatteryBody,
        clipboard::ClipboardBody,
        notifications::NotificationBody,
        share::ShareRequestBody,
        telephony::TelephonyBody,
    },
    protocol::{IdentityBody, Packet, PairingBody},
};
use serde_json::Value;

fn fixture_path(name: &str) -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../protocol-fixtures")
        .join(name)
}

fn read_packet(name: &str) -> Packet {
    let raw = fs::read_to_string(fixture_path(name)).expect("fixture should exist");
    serde_json::from_str(&raw).expect("fixture should parse as KDE Connect Packet")
}

#[test]
fn parses_all_shared_protocol_fixtures() {
    let identity_packet = read_packet("identity.json");
    assert_eq!(identity_packet.packet_type, "kdeconnect.identity");
    let identity: IdentityBody = identity_packet.body_as().expect("identity body");
    identity.validate().expect("identity fixture must validate");
    assert_eq!(identity.protocol_version, 8);
    assert_eq!(identity.extra.get("tcpPort").and_then(Value::as_u64), Some(1716));

    let pair_packet = read_packet("pair_request.json");
    assert_eq!(pair_packet.packet_type, "kdeconnect.pair");
    let pair: PairingBody = pair_packet.body_as().expect("pair body");
    assert!(pair.pair);

    let battery_packet = read_packet("battery.json");
    assert_eq!(battery_packet.packet_type, "kdeconnect.battery");
    let battery: BatteryBody = battery_packet.body_as().expect("battery body");
    let status = battery.status().expect("battery status");
    assert_eq!(status.charge, 82);
    assert!(status.charging);

    let clipboard_packet = read_packet("clipboard.json");
    assert_eq!(clipboard_packet.packet_type, "kdeconnect.clipboard");
    let clipboard: ClipboardBody = clipboard_packet.body_as().expect("clipboard body");
    assert_eq!(clipboard.content, "Hello from Companion — café 🚀");

    let notif_packet = read_packet("notification.json");
    assert_eq!(notif_packet.packet_type, "kdeconnect.notification");
    let notif: NotificationBody = notif_packet.body_as().expect("notification body");
    assert_eq!(notif.app_name.as_deref(), Some("Messages"));
    assert_eq!(notif.request_reply_id.as_deref(), Some("5b1e"));

    let reply_packet = read_packet("notification_reply.json");
    assert_eq!(reply_packet.packet_type, "kdeconnect.notification.reply");
    assert_eq!(
        reply_packet.body.get("requestReplyId").and_then(Value::as_str),
        Some("5b1e")
    );
    assert_eq!(
        reply_packet.body.get("message").and_then(Value::as_str),
        Some("On my way!")
    );

    let share_packet = read_packet("share_file.json");
    assert_eq!(share_packet.packet_type, "kdeconnect.share.request");
    let share: ShareRequestBody = share_packet.body_as().expect("share request body");
    assert_eq!(share.filename, "vacation-photo.jpg");
    assert_eq!(share_packet.payload_size, Some(1048576));
    assert_eq!(
        share_packet
            .payload_transfer_info
            .as_ref()
            .and_then(|m| m.get("port"))
            .and_then(Value::as_u64),
        Some(1739)
    );

    let telephony_packet = read_packet("telephony.json");
    assert_eq!(telephony_packet.packet_type, "kdeconnect.telephony");
    let telephony: TelephonyBody = telephony_packet.body_as().expect("telephony body");
    assert_eq!(telephony.event, "ringing");
    assert_eq!(telephony.contact_name.as_deref(), Some("Ana"));
}

struct CollectingListener {
    events: Arc<Mutex<Vec<EngineEvent>>>,
}

impl EngineEventListener for CollectingListener {
    fn on_event(&self, event: EngineEvent) {
        self.events.lock().unwrap().push(event);
    }
}

#[test]
fn companion_engine_loopback_lifecycle_smoke() {
    assert_eq!(engine_version(), "0.1.0");
    let temp = tempfile::tempdir().expect("tempdir");
    let data_dir = temp.path().join("data");
    let download_dir = temp.path().join("downloads");
    fs::create_dir_all(&data_dir).unwrap();
    fs::create_dir_all(&download_dir).unwrap();

    let discovery_port = std::net::UdpSocket::bind((std::net::Ipv4Addr::LOCALHOST, 0))
        .unwrap()
        .local_addr()
        .unwrap()
        .port();

    let events = Arc::new(Mutex::new(Vec::new()));
    let engine = CompanionEngine::start(
        EngineConfig {
            data_dir: data_dir.to_string_lossy().into_owned(),
            download_dir: Some(download_dir.to_string_lossy().into_owned()),
            device_name: Some("TestMac".to_owned()),
            enable_system_clipboard: false,
            discovery_loopback: true,
            discovery_port,
        },
        Box::new(CollectingListener {
            events: events.clone(),
        }),
    )
    .expect("engine should start in loopback mode");
    assert!(!engine.clipboard_sync_enabled().expect("read clipboard preference"));

    assert!(!engine.local_device_id().is_empty());
    assert_eq!(engine.local_device_name(), "TestMac");
    assert!(engine.list_devices().expect("list_devices").is_empty());

    engine.shutdown().expect("engine should shut down cleanly");
}
