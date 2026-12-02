use std::{
    io::Write,
    net::Ipv4Addr,
    path::PathBuf,
    sync::Arc,
    time::Duration,
};

use ferry::{
    config::LocalIdentity,
    core::{Core, EventData, Host, LocalDeviceSnapshot, PairingStatus, TransferConfig},
    plugins::{self, battery::BatteryStatus, clipboard::InMemoryClipboard},
    protocol::DeviceType,
    store::Store,
    transport::lan::{LanConfig, LanService, LocalDeviceInfo, TCP_PORT_RANGE},
};
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio_util::sync::CancellationToken;

fn emit(line: &str) {
    println!("{line}");
    let _ = std::io::stdout().flush();
}

#[tokio::main]
async fn main() {
    let mut args = std::env::args().skip(1);
    let mut data_dir: Option<PathBuf> = None;
    let mut kotlin_udp_port: Option<u16> = None;
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--data-dir" => {
                data_dir = args.next().map(PathBuf::from);
            }
            "--kotlin-udp-port" => {
                kotlin_udp_port = args.next().and_then(|v| v.parse().ok());
            }
            other => {
                eprintln!("Unknown argument: {other}");
                std::process::exit(2);
            }
        }
    }
    let data_dir = data_dir.expect("--data-dir is required");
    let kotlin_udp_port = kotlin_udp_port.expect("--kotlin-udp-port is required");
    std::fs::create_dir_all(&data_dir).unwrap();

    let store = Store::open(&data_dir).await.unwrap();
    let identity = Arc::new(LocalIdentity::load_or_create(&store).await.unwrap());
    let public_key_der = ferry::transport::tls::subject_public_key_info(identity.certificate_der()).unwrap();

    let (core, commands) = Core::new(
        LocalDeviceSnapshot {
            device_id: identity.device_id().to_owned(),
            device_name: "InteropMac".to_owned(),
        },
        8,
        public_key_der,
        store.clone(),
        plugins::builtin(InMemoryClipboard::shared()),
        32,
        128,
        identity.clone(),
        TransferConfig::new(data_dir.join("downloads")).with_payload_bind_ip(Ipv4Addr::LOCALHOST),
    )
    .await
    .unwrap();
    core.start_plugins().await;

    let capabilities = core.capabilities();
    let free_udp = std::net::UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let udp_bind = free_udp.local_addr().unwrap();
    drop(free_udp);

    let config = LanConfig::default()
        .with_discovery_bind(udp_bind)
        .with_announcement_targets(Vec::new())
        .with_peer_discovery_port(kotlin_udp_port)
        .with_tcp_bind(Ipv4Addr::LOCALHOST, TCP_PORT_RANGE)
        .with_announce_interval(Duration::from_secs(60))
        .with_timeouts(
            Duration::from_secs(5),
            Duration::from_secs(5),
            Duration::from_secs(2),
        );

    let shutdown = CancellationToken::new();
    let lan = LanService::start(
        config,
        LocalDeviceInfo {
            device_id: identity.device_id().to_owned(),
            device_name: "InteropMac".to_owned(),
            device_type: DeviceType::Laptop,
            incoming_capabilities: capabilities.incoming,
            outgoing_capabilities: capabilities.outgoing,
        },
        core.clone(),
        commands,
        identity.clone(),
        store.clone(),
        shutdown.clone(),
    )
    .await
    .unwrap();

    let mut events = core.subscribe();
    let event_task = tokio::spawn(async move {
        while let Ok(core_event) = events.recv().await {
            match core_event.event {
                EventData::DeviceConnected(device) => {
                    emit(&format!("EVENT CONNECTED {} {}", device.device_id, device.paired));
                }
                EventData::DeviceDisconnected(device) => {
                    emit(&format!("EVENT DISCONNECTED {}", device.device_id));
                }
                EventData::PairingRequested(pairing) => {
                    emit(&format!(
                        "EVENT PAIR_REQUESTED {} {} {}",
                        pairing.id,
                        pairing.device_id,
                        pairing.verification_code.unwrap_or_default()
                    ));
                }
                EventData::PairingUpdated(pairing) => {
                    if pairing.status == PairingStatus::Accepted {
                        emit(&format!("EVENT PAIRED {}", pairing.device_id));
                    }
                }
                EventData::DeviceUpdated(device) => {
                    if let Some(battery) = BatteryStatus::of(&device) {
                        emit(&format!(
                            "EVENT BATTERY {} {} {}",
                            device.device_id, battery.charge, battery.charging
                        ));
                    }
                }
                _ => {}
            }
        }
    });

    emit(&format!(
        "READY {} {} {}",
        identity.device_id(),
        lan.discovery_addr().port(),
        lan.tcp_addr().port()
    ));

    let mut lines = BufReader::new(tokio::io::stdin()).lines();
    while let Ok(Some(line)) = lines.next_line().await {
        let parts: Vec<&str> = line.split_whitespace().collect();
        match parts.as_slice() {
            ["ANNOUNCE"] => {
                let _ = core.announce();
            }
            ["ANNOUNCE_TO", addr] => {
                if let Ok(host) = addr.parse::<Host>() {
                    let _ = core.announce_to(&host).await;
                }
            }
            ["ACCEPT", pairing_id] => {
                if let Ok(uuid) = pairing_id.parse() {
                    let _ = core.accept_pairing(uuid).await;
                }
            }
            ["FORGET", device_id] => {
                let _ = core.forget_device(device_id).await;
            }
            ["QUIT"] => break,
            [] => {}
            _ => {
                eprintln!("Unknown command: {line}");
            }
        }
    }

    event_task.abort();
    let _ = lan.shutdown().await;
    core.shutdown_transfers(Duration::from_secs(2)).await;
    core.shutdown_plugins().await;
}
