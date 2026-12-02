import CompanionShared
import SwiftUI
import WidgetKit

struct BatteryTimelineEntry: TimelineEntry {
    let date: Date
    let snapshot: BatterySnapshot?
}

struct BatteryTimelineProvider: TimelineProvider {
    private let store = AppGroupStore()

    func placeholder(in context: Context) -> BatteryTimelineEntry {
        BatteryTimelineEntry(
            date: Date(),
            snapshot: BatterySnapshot(
                deviceId: "placeholder",
                phoneName: "Android Phone",
                charge: 82,
                isCharging: true,
                isConnected: true,
                sampledAt: Date(),
                lastSeenAt: Date()
            )
        )
    }

    func getSnapshot(in context: Context, completion: @escaping (BatteryTimelineEntry) -> Void) {
        let entry = BatteryTimelineEntry(date: Date(), snapshot: store.load())
        completion(entry)
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<BatteryTimelineEntry>) -> Void) {
        let now = Date()
        let snapshot = store.load()
        let entry = BatteryTimelineEntry(date: now, snapshot: snapshot)
        let nextRefresh = Calendar.current.date(byAdding: .minute, value: 15, to: now) ?? now.addingTimeInterval(900)
        completion(Timeline(entries: [entry], policy: .after(nextRefresh)))
    }
}

struct BatteryStatusWidgetView: View {
    let entry: BatteryTimelineEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        if let snapshot = entry.snapshot {
            contentView(for: snapshot)
                .containerBackground(.fill.tertiary, for: .widget)
        } else {
            VStack(alignment: .leading, spacing: 6) {
                Image(systemName: "iphone.slash")
                    .font(.title2)
                    .foregroundStyle(.secondary)
                Text("No Paired Phone")
                    .font(.headline)
                Text("Pair in Android–Mac Companion")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .containerBackground(.fill.tertiary, for: .widget)
        }
    }

    @ViewBuilder
    private func contentView(for snapshot: BatterySnapshot) -> some View {
        let stale = snapshot.isStale(referenceDate: entry.date)
        let chargeValue = Double(snapshot.charge ?? 0)
        let tintColor: Color = {
            if !snapshot.isConnected || stale {
                return .secondary
            }
            if snapshot.isCharging {
                return .green
            }
            if (snapshot.charge ?? 100) <= 20 {
                return .orange
            }
            return .accentColor
        }()

        if family == .systemSmall {
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .center) {
                    Gauge(value: chargeValue, in: 0...100) {
                        Image(systemName: snapshot.isCharging ? "bolt.fill" : "iphone")
                    } currentValueLabel: {
                        Text(snapshot.charge.map { "\($0)" } ?? "—")
                            .font(.system(.caption, design: .rounded).bold())
                    }
                    .gaugeStyle(.accessoryCircular)
                    .tint(tintColor)

                    Spacer()

                    Circle()
                        .fill(snapshot.isConnected ? Color.green : Color.secondary.opacity(0.6))
                        .frame(width: 8, height: 8)
                }

                Text(snapshot.phoneName)
                    .font(.headline)
                    .lineLimit(1)

                HStack(spacing: 4) {
                    Text(snapshot.statusSummary)
                    if stale || !snapshot.isConnected {
                        Text("·")
                        Text(snapshot.lastSeenAt, style: .relative)
                    }
                }
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        } else {
            HStack(spacing: 14) {
                Gauge(value: chargeValue, in: 0...100) {
                    Image(systemName: snapshot.isCharging ? "bolt.fill" : "iphone")
                } currentValueLabel: {
                    Text(snapshot.charge.map { "\($0)%" } ?? "—")
                        .font(.system(.caption, design: .rounded).bold())
                }
                .gaugeStyle(.accessoryCircular)
                .tint(tintColor)
                .scaleEffect(1.15)

                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(snapshot.isConnected ? Color.green : Color.secondary.opacity(0.6))
                            .frame(width: 8, height: 8)
                        Text(snapshot.phoneName)
                            .font(.headline)
                            .lineLimit(1)
                    }

                    Text(snapshot.isConnected ? (snapshot.isCharging ? "Charging on LAN" : "Connected on LAN") : "Offline (cached reading)")
                        .font(.subheadline)
                        .foregroundStyle(stale || !snapshot.isConnected ? .secondary : .primary)

                    HStack(spacing: 4) {
                        Text(stale || !snapshot.isConnected ? "Last seen" : "Updated")
                        Text(snapshot.sampledAt ?? snapshot.lastSeenAt, style: .relative)
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }

                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }
    }
}

struct BatteryStatusWidget: Widget {
    let kind: String = AppGroupStore.widgetKind

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: BatteryTimelineProvider()) { entry in
            BatteryStatusWidgetView(entry: entry)
        }
        .configurationDisplayName("Phone Battery")
        .description("Shows your paired Android phone's battery level and connection freshness.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
