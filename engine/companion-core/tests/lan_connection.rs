use std::{
    fs,
    net::{Ipv4Addr, SocketAddr, TcpListener, UdpSocket},
    sync::{Arc, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use companion_core::{
    CompanionEngine, EngineConfig, EngineError, EngineEvent, EngineEventListener, PairingStatus,
    Reachability,
};
use ferry::{
    config::LocalIdentity,
    plugins::battery::BatteryBody,
    protocol::{DeviceType, IdentityBody, Packet, PacketCodec, PairingBody, verification_code},
    store::Store,
    transport::{
        lan::{LOOPBACK_BROADCAST, MAX_DISCOVERY_DATAGRAM, TCP_PORT_RANGE},
        tls::{PeerPin, TlsMaterial, subject_public_key_info},
    },
};
use serde_json::{Map, json};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

async fn read_line_timeout<R: tokio::io::AsyncRead + Unpin>(
    reader: &mut R,
    limit: Duration,
) -> Vec<u8> {
    tokio::time::timeout(limit, async {
        let mut line = Vec::new();
        loop {
            let b = reader.read_u8().await.unwrap();
            if b == b'\n' {
                break;
            }
            line.push(b);
        }
        line
    })
    .await
    .expect("timed out waiting for newline-delimited packet")
}

struct CollectingListener {
    events: Arc<Mutex<Vec<EngineEvent>>>,
}

impl EngineEventListener for CollectingListener {
    fn on_event(&self, event: EngineEvent) {
        self.events.lock().unwrap().push(event);
    }
}

fn free_udp_port() -> u16 {
    UdpSocket::bind((Ipv4Addr::LOCALHOST, 0))
        .unwrap()
        .local_addr()
        .unwrap()
        .port()
}

fn start_loopback_engine(
    temp: &tempfile::TempDir,
    discovery_port: u16,
) -> (Arc<CompanionEngine>, Arc<Mutex<Vec<EngineEvent>>>) {
    let data_dir = temp.path().join("data");
    let download_dir = temp.path().join("downloads");
    fs::create_dir_all(&data_dir).unwrap();
    fs::create_dir_all(&download_dir).unwrap();

    let events = Arc::new(Mutex::new(Vec::new()));
    let engine = CompanionEngine::start(
        EngineConfig {
            data_dir: data_dir.to_string_lossy().into_owned(),
            download_dir: Some(download_dir.to_string_lossy().into_owned()),
            device_name: Some("LanTestMac".to_owned()),
            enable_system_clipboard: false,
            discovery_loopback: true,
            discovery_port,
        },
        Box::new(CollectingListener {
            events: events.clone(),
        }),
    )
    .expect("engine should start in loopback mode");
    (engine, events)
}

#[test]
fn announce_and_connect_address_errors_are_mapped_cleanly() {
    let temp = tempfile::tempdir().unwrap();
    let (engine, _events) = start_loopback_engine(&temp, free_udp_port());

    engine.announce_discovery().expect("announce should succeed");

    assert!(matches!(
        engine.connect_address("0.0.0.0".to_owned()),
        Err(EngineError::InvalidArgument { reason }) if reason == "invalid_address"
    ));
    assert!(matches!(
        engine.connect_address("nothing.invalid".to_owned()),
        Err(EngineError::Runtime { reason }) if reason == "unresolvable_address"
    ));
    assert!(matches!(
        engine.set_device_addresses("missing".to_owned(), vec!["10.0.0.2".to_owned()]),
        Err(EngineError::NotFound { reason }) if reason == "device_not_found"
    ));

    engine.shutdown().unwrap();
}

#[test]
fn loopback_peer_connects_pairs_with_matching_code_and_reports_battery() {
    let temp = tempfile::tempdir().unwrap();
    let discovery_port = free_udp_port();
    let (engine, events) = start_loopback_engine(&temp, discovery_port);
    let engine_id = engine.local_device_id();

    let peer_dir = tempfile::tempdir().unwrap();
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();

    rt.block_on(async {
        let store = Store::open(peer_dir.path()).await.unwrap();
        let peer_identity = Arc::new(LocalIdentity::load_or_create(&store).await.unwrap());
        let peer_id = peer_identity.device_id().to_owned();
        let peer_spki = subject_public_key_info(peer_identity.certificate_der()).unwrap();

        let mut listener = None;
        for port in TCP_PORT_RANGE {
            if let Ok(bound) = TcpListener::bind((Ipv4Addr::LOCALHOST, port)) {
                bound.set_nonblocking(true).unwrap();
                listener = Some(tokio::net::TcpListener::from_std(bound).unwrap());
                break;
            }
        }
        let listener = listener.expect("free TCP port");
        let tcp_port = listener.local_addr().unwrap().port();

        let mut announce_extra = Map::new();
        announce_extra.insert("tcpPort".into(), json!(tcp_port));
        let identity_body = IdentityBody {
            device_id: peer_id.clone(),
            device_name: "Test Phone".into(),
            device_type: DeviceType::Phone,
            incoming_capabilities: vec![
                "kdeconnect.battery".into(),
                "kdeconnect.clipboard".into(),
            ],
            outgoing_capabilities: vec!["kdeconnect.battery".into()],
            protocol_version: 8,
            extra: announce_extra,
        };
        let announce_pkt =
            Packet::from_body(1_u64, "kdeconnect.identity", &identity_body).unwrap();
        let announce_bytes = PacketCodec::new(MAX_DISCOVERY_DATAGRAM)
            .encode(&announce_pkt)
            .unwrap();

        let udp = tokio::net::UdpSocket::bind((Ipv4Addr::LOCALHOST, 0))
            .await
            .unwrap();
        udp.set_broadcast(true).unwrap();
        let discovery_targets = [
            SocketAddr::from((LOOPBACK_BROADCAST, discovery_port)),
            SocketAddr::from((Ipv4Addr::LOCALHOST, discovery_port)),
        ];
        let send_announcement = || async {
            let mut sent = false;
            for target in discovery_targets {
                if udp.send_to(&announce_bytes, target).await.is_ok() {
                    sent = true;
                }
            }
            assert!(sent, "failed to send loopback discovery announcement");
        };

        send_announcement().await;
        let mut reannounce = tokio::time::interval(Duration::from_millis(200));
        reannounce.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Delay);
        reannounce.tick().await;

        let (mut stream, _) = tokio::time::timeout(Duration::from_secs(10), async {
            loop {
                tokio::select! {
                    accepted = listener.accept() => break accepted.unwrap(),
                    _ = reannounce.tick() => {
                        send_announcement().await;
                    }
                }
            }
        })
        .await
        .expect("timed out waiting for engine to dial loopback peer");

        // Read dialer plaintext identity line.
        let line = read_line_timeout(&mut stream, Duration::from_secs(5)).await;
        let dial_pkt: Packet = serde_json::from_slice(&line).unwrap();
        let dial_body: IdentityBody = dial_pkt.body_as().unwrap();
        assert_eq!(dial_body.device_id, engine_id);

        // KDE Connect acceptor acts as TLS client.
        let material = TlsMaterial::new(
            peer_identity.certificate_der(),
            peer_identity.private_key_der(),
        );
        let mut tls_stream = tokio::time::timeout(
            Duration::from_secs(5),
            ferry::transport::tls::connect(stream, &material, &engine_id, PeerPin::Unpinned),
        )
        .await
        .unwrap()
        .unwrap();
        let mac_cert = ferry::transport::tls::client_peer_certificate(&tls_stream).unwrap();
        let mac_spki = subject_public_key_info(&mac_cert).unwrap();

        let inner_body = IdentityBody {
            extra: Map::new(),
            ..identity_body
        };
        let inner_bytes = PacketCodec::new(MAX_DISCOVERY_DATAGRAM)
            .encode(&Packet::from_body(2_u64, "kdeconnect.identity", &inner_body).unwrap())
            .unwrap();
        tls_stream.write_all(&inner_bytes).await.unwrap();

        let mac_line = read_line_timeout(&mut tls_stream, Duration::from_secs(5)).await;
        let mac_inner: Packet = serde_json::from_slice(&mac_line).unwrap();
        assert_eq!(mac_inner.body_as::<IdentityBody>().unwrap().device_id, engine_id);

        // Wait until engine marks the peer Connected.
        let connect_deadline = tokio::time::Instant::now() + Duration::from_secs(5);
        loop {
            let devs = engine.list_devices().unwrap();
            if devs
                .iter()
                .any(|d| d.device_id == peer_id && d.reachability == Reachability::Connected)
            {
                break;
            }
            assert!(tokio::time::Instant::now() < connect_deadline, "peer never connected");
            tokio::time::sleep(Duration::from_millis(20)).await;
        }

        // Peer initiates pairing with current timestamp; engine computes same 8-char verification code.
        let ts: i64 = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_secs() as i64;
        let expected_code = verification_code(&peer_spki, &mac_spki, ts);
        let pair_pkt = Packet::from_body(
            3_u64,
            "kdeconnect.pair",
            &PairingBody {
                pair: true,
                timestamp: Some(ts),
                extra: Map::new(),
            },
        )
        .unwrap();
        tls_stream
            .write_all(&PacketCodec::new(MAX_DISCOVERY_DATAGRAM).encode(&pair_pkt).unwrap())
            .await
            .unwrap();

        let pairing_deadline = tokio::time::Instant::now() + Duration::from_secs(5);
        let pairing = loop {
            let list = engine.list_pairings().unwrap();
            if let Some(found) = list.into_iter().find(|p| p.device_id == peer_id) {
                break found;
            }
            assert!(tokio::time::Instant::now() < pairing_deadline, "pairing request never arrived");
            tokio::time::sleep(Duration::from_millis(20)).await;
        };
        assert_eq!(pairing.verification_key.as_deref(), Some(expected_code.as_str()));
        let accepted = std::thread::spawn({
            let engine = engine.clone();
            let pairing_id = pairing.pairing_id.clone();
            move || engine.accept_pairing(pairing_id)
        })
        .join()
        .unwrap()
        .unwrap();
        assert_eq!(accepted.status, PairingStatus::Accepted);

        // Read the pairing confirmation line back from engine.
        let ack_line = read_line_timeout(&mut tls_stream, Duration::from_secs(5)).await;
        let ack: Packet = serde_json::from_slice(&ack_line).unwrap();
        assert_eq!(ack.packet_type, "kdeconnect.pair");
        assert!(ack.body_as::<PairingBody>().unwrap().pair);

        // Send a battery packet over TLS and verify DeviceInfo updates.
        let battery_pkt = Packet::from_body(
            4_u64,
            "kdeconnect.battery",
            &BatteryBody {
                current_charge: 84,
                is_charging: true,
                threshold_event: 0,
            },
        )
        .unwrap();
        tls_stream
            .write_all(&PacketCodec::new(MAX_DISCOVERY_DATAGRAM).encode(&battery_pkt).unwrap())
            .await
            .unwrap();

        let battery_deadline = tokio::time::Instant::now() + Duration::from_secs(5);
        let device = loop {
            let devs = engine.list_devices().unwrap();
            if let Some(d) = devs
                .into_iter()
                .find(|d| d.device_id == peer_id && d.battery.is_some())
            {
                break d;
            }
            assert!(tokio::time::Instant::now() < battery_deadline, "battery never updated");
            tokio::time::sleep(Duration::from_millis(20)).await;
        };
        let bat = device.battery.unwrap();
        assert_eq!(bat.charge, 84);
        assert!(bat.is_charging);
        assert!(device.saved_addresses.is_empty());
        assert!(!events.lock().unwrap().is_empty());

        // Engine can also broadcast local Mac battery back to paired peers that advertise kdeconnect.battery.
        engine.publish_local_battery(79, false).unwrap();
        let mac_bat_line = read_line_timeout(&mut tls_stream, Duration::from_secs(5)).await;
        let mac_bat_pkt: Packet = serde_json::from_slice(&mac_bat_line).unwrap();
        assert_eq!(mac_bat_pkt.packet_type, "kdeconnect.battery");
        let mac_bat_body = mac_bat_pkt.body_as::<BatteryBody>().unwrap();
        assert_eq!(mac_bat_body.current_charge, 79);
        assert!(!mac_bat_body.is_charging);
        assert_eq!(mac_bat_body.threshold_event, 0);
    });

    engine.shutdown().unwrap();
}

#[test]
fn download_dir_and_device_name_persist_and_reset() {
    let temp = tempfile::tempdir().unwrap();
    let data_dir = temp.path().join("data");
    let custom_dir = temp.path().join("custom_downloads");
    fs::create_dir_all(&data_dir).unwrap();
    fs::create_dir_all(&custom_dir).unwrap();

    let events = Arc::new(Mutex::new(Vec::new()));
    let engine = CompanionEngine::start(
        EngineConfig {
            data_dir: data_dir.to_string_lossy().into_owned(),
            download_dir: None,
            device_name: None,
            enable_system_clipboard: false,
            discovery_loopback: true,
            discovery_port: free_udp_port(),
        },
        Box::new(CollectingListener {
            events: events.clone(),
        }),
    )
    .expect("engine should start with default download dir");

    let default_dir = engine.download_dir().expect("default download_dir");
    assert!(!default_dir.is_empty());

    let updated_dir = engine
        .set_download_dir(Some(custom_dir.to_string_lossy().into_owned()))
        .expect("set_download_dir should succeed");
    assert_eq!(updated_dir, custom_dir.to_string_lossy());
    assert_eq!(engine.download_dir().unwrap(), updated_dir);

    let updated_name = engine
        .set_device_name(Some("My Blip Mac".to_owned()))
        .expect("set_device_name should succeed");
    assert_eq!(updated_name, "My Blip Mac");
    assert_eq!(engine.local_device_name(), "My Blip Mac");

    assert!(matches!(
        engine.set_device_name(Some("bad.name!".to_owned())),
        Err(EngineError::InvalidArgument { .. })
    ));

    // Wait briefly for SettingsChanged event delivery.
    let deadline = std::time::Instant::now() + Duration::from_secs(2);
    loop {
        if events
            .lock()
            .unwrap()
            .iter()
            .any(|ev| matches!(ev, EngineEvent::SettingsChanged { .. }))
        {
            break;
        }
        assert!(std::time::Instant::now() < deadline, "SettingsChanged event missing");
        std::thread::sleep(Duration::from_millis(20));
    }

    engine.shutdown().unwrap();

    // Restart with download_dir: None and device_name: None — persisted values must survive.
    let restarted = CompanionEngine::start(
        EngineConfig {
            data_dir: data_dir.to_string_lossy().into_owned(),
            download_dir: None,
            device_name: None,
            enable_system_clipboard: false,
            discovery_loopback: true,
            discovery_port: free_udp_port(),
        },
        Box::new(CollectingListener {
            events: Arc::new(Mutex::new(Vec::new())),
        }),
    )
    .expect("engine should restart");

    assert_eq!(restarted.download_dir().unwrap(), custom_dir.to_string_lossy());
    assert_eq!(restarted.local_device_name(), "My Blip Mac");

    let reset_dir = restarted.set_download_dir(None).expect("reset download_dir");
    assert_eq!(reset_dir, default_dir);

    restarted.shutdown().unwrap();
}
