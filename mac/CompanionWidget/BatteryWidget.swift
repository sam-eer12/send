import CompanionShared
import SwiftUI
import WidgetKit

struct BatteryTimelineEntry: TimelineEntry {
    let date: Date
    let snapshot: BatterySnapshot?
    let localMacBattery: LocalBatteryReading?
    let localMacName: String
}

struct BatteryTimelineProvider: TimelineProvider {
    private let store = AppGroupStore()

    func placeholder(in context: Context) -> BatteryTimelineEntry {
        BatteryTimelineEntry(
            date: Date(),
            snapshot: BatterySnapshot(
                deviceId: "placeholder",
                phoneName: "Android Phone",
                charge: 50,
                isCharging: false,
                isConnected: true,
                sampledAt: Date(),
                lastSeenAt: Date(),
                macName: "MacBook Air",
                macCharge: 79,
                macIsCharging: true
            ),
            localMacBattery: LocalBatteryReading(charge: 79, isCharging: true, isOnACPower: true),
            localMacName: "MacBook Air"
        )
    }

    func getSnapshot(in context: Context, completion: @escaping (BatteryTimelineEntry) -> Void) {
        let snapshot = store.load()
        let entry = BatteryTimelineEntry(
            date: Date(),
            snapshot: snapshot,
            localMacBattery: MacLocalBattery.current(),
            localMacName: snapshot?.macName ?? Host.current().localizedName ?? "Mac"
        )
        completion(entry)
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<BatteryTimelineEntry>) -> Void) {
        let now = Date()
        let snapshot = store.load()
        let entry = BatteryTimelineEntry(
            date: now,
            snapshot: snapshot,
            localMacBattery: MacLocalBattery.current(),
            localMacName: snapshot?.macName ?? Host.current().localizedName ?? "Mac"
        )
        let nextRefresh = Calendar.current.date(byAdding: .minute, value: 15, to: now) ?? now.addingTimeInterval(900)
        completion(Timeline(entries: [entry], policy: .after(nextRefresh)))
    }
}

struct BatteryStatusWidgetView: View {
    let entry: BatteryTimelineEntry
    @Environment(\.widgetFamily) private var family

    private var resolvedMacCharge: Int? {
        entry.localMacBattery?.charge ?? entry.snapshot?.macCharge
    }

    private var resolvedMacCharging: Bool {
        entry.localMacBattery?.isCharging ?? entry.snapshot?.macIsCharging ?? false
    }

    var body: some View {
        Group {
            if family == .systemSmall {
                smallLayout
            } else {
                mediumLayout
            }
        }
        .containerBackground(.ultraThinMaterial, for: .widget)
    }

    private var smallLayout: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 14) {
                ringColumn(
                    charge: resolvedMacCharge,
                    isCharging: resolvedMacCharging,
                    isConnected: true,
                    label: "Mac",
                    useComputerSymbol: true
                )

                if let snapshot = entry.snapshot {
                    let stale = snapshot.isStale(referenceDate: entry.date)
                    ringColumn(
                        charge: snapshot.charge,
                        isCharging: snapshot.isCharging,
                        isConnected: snapshot.isConnected && !stale,
                        label: snapshot.phoneName,
                        useComputerSymbol: false
                    )
                } else {
                    ringColumn(
                        charge: nil,
                        isCharging: false,
                        isConnected: false,
                        label: "Pair",
                        useComputerSymbol: false
                    )
                }
            }
            .frame(maxWidth: .infinity)

            if let snapshot = entry.snapshot {
                HStack(spacing: 4) {
                    Circle()
                        .fill(snapshot.isConnected ? Color.green : Color.secondary.opacity(0.6))
                        .frame(width: 6, height: 6)
                    Text(snapshot.phoneName)
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    Text(snapshot.statusSummary)
                }
                .font(.caption2)
                .foregroundStyle(.secondary)
            } else {
                Text("Pair phone in Kin")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
    }

    private var mediumLayout: some View {
        HStack(spacing: 18) {
            deviceDetailTile(
                title: entry.localMacName,
                charge: resolvedMacCharge,
                isCharging: resolvedMacCharging,
                isConnected: true,
                subtitle: resolvedMacCharging ? "Charging" : "This Mac",
                useComputerSymbol: true,
                timestamp: nil
            )

            Divider()
                .opacity(0.3)

            if let snapshot = entry.snapshot {
                let stale = snapshot.isStale(referenceDate: entry.date)
                deviceDetailTile(
                    title: snapshot.phoneName,
                    charge: snapshot.charge,
                    isCharging: snapshot.isCharging,
                    isConnected: snapshot.isConnected && !stale,
                    subtitle: snapshot.isConnected ? (snapshot.isCharging ? "Charging" : "Connected") : "Offline",
                    useComputerSymbol: false,
                    timestamp: snapshot.sampledAt ?? snapshot.lastSeenAt
                )
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    Image(systemName: "iphone.slash")
                        .font(.title2)
                        .foregroundStyle(.secondary)
                    Text("No Paired Phone")
                        .font(.headline)
                    Text("Pair in Kin")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func ringColumn(
        charge: Int?,
        isCharging: Bool,
        isConnected: Bool,
        label: String,
        useComputerSymbol: Bool
    ) -> some View {
        let tint = ringColor(charge: charge, isCharging: isCharging, isConnected: isConnected)
        return VStack(spacing: 5) {
            ZStack {
                Gauge(value: Double(charge ?? 0), in: 0...100) {
                    EmptyView()
                } currentValueLabel: {
                    EmptyView()
                }
                .gaugeStyle(.accessoryCircularCapacity)
                .tint(tint)

                if useComputerSymbol {
                    Image("ms_computer")
                        .renderingMode(.template)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 16, height: 16)
                        .foregroundStyle(isConnected ? .primary : .secondary)
                } else {
                    Image(systemName: isCharging ? "bolt.fill" : "iphone")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(isConnected ? .primary : .secondary)
                }
            }

            Text(charge.map { "\($0)%" } ?? "—")
                .font(.system(.subheadline, design: .rounded).bold())
                .foregroundStyle(isConnected ? .primary : .secondary)

            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
    }

    private func deviceDetailTile(
        title: String,
        charge: Int?,
        isCharging: Bool,
        isConnected: Bool,
        subtitle: String,
        useComputerSymbol: Bool,
        timestamp: Date?
    ) -> some View {
        let tint = ringColor(charge: charge, isCharging: isCharging, isConnected: isConnected)
        return HStack(spacing: 12) {
            ZStack {
                Gauge(value: Double(charge ?? 0), in: 0...100) {
                    EmptyView()
                } currentValueLabel: {
                    EmptyView()
                }
                .gaugeStyle(.accessoryCircularCapacity)
                .tint(tint)
                .scaleEffect(1.08)

                if useComputerSymbol {
                    Image("ms_computer")
                        .renderingMode(.template)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 16, height: 16)
                        .foregroundStyle(isConnected ? .primary : .secondary)
                } else {
                    Image(systemName: isCharging ? "bolt.fill" : "iphone")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(isConnected ? .primary : .secondary)
                }
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(charge.map { "\($0)%" } ?? "—")
                    .font(.system(.title3, design: .rounded).bold())
                Text(title)
                    .font(.caption.bold())
                    .lineLimit(1)
                if let timestamp {
                    HStack(spacing: 3) {
                        Text(subtitle)
                        Text("·")
                        Text(timestamp, style: .relative)
                    }
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                } else {
                    Text(subtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func ringColor(charge: Int?, isCharging: Bool, isConnected: Bool) -> Color {
        guard let charge, isConnected else { return .secondary }
        if isCharging { return .green }
        if charge <= 20 { return .orange }
        return .green
    }
}

struct BatteryStatusWidget: Widget {
    let kind: String = AppGroupStore.widgetKind

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: BatteryTimelineProvider()) { entry in
            BatteryStatusWidgetView(entry: entry)
        }
        .configurationDisplayName("Kin Batteries")
        .description("Shows your MacBook and paired Android phone battery levels.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
