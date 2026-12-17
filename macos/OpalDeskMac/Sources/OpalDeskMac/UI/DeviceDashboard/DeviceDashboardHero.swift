import OpalDeskCore
import SwiftUI

struct DeviceDashboardHero: View {
    let data: DeviceDashboardData
    let onRefresh: () -> Void

    private var deviceName: String { data.row.name.isEmpty ? OpalL10n.text("common.android_device") : data.row.name }

    var body: some View {
        VStack(alignment: .leading, spacing: OpalSpacing.md) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .center, spacing: OpalSpacing.xl) {
                    identity.frame(minWidth: 285)
                    Spacer(minLength: 0)
                    DeviceDashboardArtwork(isOnline: data.row.isOnline, isCompact: false)
                }
                HStack(alignment: .top, spacing: OpalSpacing.md) {
                    identity
                    Spacer(minLength: 0)
                    DeviceDashboardArtwork(isOnline: data.row.isOnline, isCompact: true)
                }
            }
            Divider().opacity(0.65)
            DeviceDashboardMetrics(status: data.status, connected: data.hasCompanion, onRefresh: onRefresh)
        }
        .padding(OpalSpacing.xl)
        .frame(maxWidth: .infinity, alignment: .leading)
        .opalGlassSurface(.panel, cornerRadius: OpalRadius.stageOverlay, tint: OpalFluidPalette.brandBlue)
    }

    private var identity: some View {
        VStack(alignment: .leading, spacing: OpalSpacing.sm) {
            HStack(spacing: OpalSpacing.sm) {
                Text(OpalL10n.text("hub.dashboard.android"))
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(OpalFluidPalette.secondaryText)
                StatusBadgeView(
                    text: OpalL10n.text(data.summaryKey),
                    color: data.row.isOnline ? OpalFluidPalette.brandEmerald :
                        data.row.isPending || data.row.failed ? OpalFluidPalette.brandAmber : .secondary,
                    showDot: data.row.isOnline
                )
            }
            Text(deviceName)
                .font(.largeTitle.weight(.semibold))
                .lineLimit(2)
                .truncationMode(.middle)
                .accessibilityAddTraits(.isHeader)
            if !data.modelName.isEmpty {
                Text(data.modelName)
                    .font(.callout)
                    .foregroundStyle(OpalFluidPalette.secondaryText)
                    .lineLimit(1)
            }
            connectionStates.padding(.top, OpalSpacing.xs)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .contain)
    }

    private var connectionStates: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: OpalSpacing.sm) {
                castState.fixedSize()
                companionState.fixedSize()
            }
            VStack(alignment: .leading, spacing: OpalSpacing.xs) {
                castState
                companionState
            }
        }
    }

    private var castState: some View {
        let subtitle: String = if let transport = data.transport {
            // The TLS endpoint can be reached over Ethernet or tethering, too.
            // Do not label every verified network cast as direct Wi-Fi.
            switch transport {
            case .wirelessWiFi: OpalL10n.text("hub.dashboard.cast_network")
            case .wiredUSB, .wirelessADB: transport.shortBadge
            }
        } else if data.row.isCasting {
            OpalL10n.text("hub.dashboard.popout_stream")
        } else {
            OpalL10n.text("hub.dashboard.cast_idle")
        }
        return connectionTag(icon: "display", title: OpalL10n.text("hub.dashboard.cast_channel"),
                             subtitle: subtitle, active: data.row.isCasting, tint: OpalFluidPalette.brandBlue)
    }

    private var companionState: some View {
        let subtitle: String = switch data.companionLink {
        case .pairedTLS: OpalL10n.text("hub.dashboard.authenticated_lan")
        case .localADB: OpalL10n.text("hub.dashboard.authenticated_adb")
        case nil: OpalL10n.text((data.row.companion ?? .disconnected).phaseLabelKey)
        }
        return connectionTag(icon: "link", title: OpalL10n.text("hub.dashboard.companion_channel"),
                             subtitle: subtitle, active: data.hasCompanion, tint: OpalFluidPalette.brandEmerald)
    }

    private func connectionTag(icon: String, title: String, subtitle: String, active: Bool, tint: Color) -> some View {
        HStack(spacing: OpalSpacing.xs) {
            Image(systemName: icon).foregroundStyle(active ? tint : OpalFluidPalette.secondaryText)
            Text(title).fontWeight(.semibold)
            Text(subtitle).foregroundStyle(OpalFluidPalette.secondaryText)
        }
        .font(.caption)
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .opalGlassSurface(.inset, cornerRadius: OpalRadius.control, tint: active ? tint : nil)
        .accessibilityElement(children: .combine)
    }
}

/// Generic Android-shaped artwork, not a captured screen or a claimed device model.
private struct DeviceDashboardArtwork: View {
    let isOnline: Bool
    let isCompact: Bool
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        let side: CGFloat = isCompact ? 63 : 140
        let width: CGFloat = isCompact ? 33 : 68
        let height: CGFloat = isCompact ? 56 : 117
        let tint = isOnline ? OpalFluidPalette.brandIndigo : OpalFluidPalette.tertiaryText
        let shell = RoundedRectangle(cornerRadius: isCompact ? 9 : 17, style: .continuous)
        ZStack {
            Circle()
                .fill(RadialGradient(colors: [tint.opacity(0.23), tint.opacity(0.00)], center: .center,
                                     startRadius: 0, endRadius: side * 0.53))
            Circle().strokeBorder(tint.opacity(0.25), lineWidth: 1).padding(isCompact ? 1 : 8)
            if !isCompact {
                Circle().strokeBorder(tint.opacity(0.13), lineWidth: 1).padding(24)
                Circle().fill(tint.opacity(0.55)).frame(width: 5, height: 5).offset(x: 52, y: -32)
            }
            shell
                .fill(LinearGradient(colors: [OpalFluidPalette.cardTop, tint.opacity(0.47), OpalFluidPalette.cardBottom],
                                     startPoint: .topLeading, endPoint: .bottomTrailing))
                .overlay(shell.strokeBorder(tint.opacity(0.52), lineWidth: contrast == .increased ? 2 : 1))
                .overlay {
                    Image(systemName: "link")
                        .font(.system(size: isCompact ? 13 : 26, weight: .semibold))
                        .foregroundStyle(tint)
                }
                .overlay(alignment: .top) {
                    Capsule().fill(tint.opacity(0.56)).frame(width: width * 0.23, height: 3).padding(.top, 5)
                }
                .frame(width: width, height: height)
                .rotationEffect(.degrees(isCompact ? -7 : -12))
                .shadow(color: tint.opacity(reduceTransparency ? 0 : 0.19), radius: 14, y: 5)
        }
        .frame(width: side, height: side)
        .accessibilityHidden(true)
        .allowsHitTesting(false)
    }
}

private struct DeviceDashboardMetrics: View {
    let status: DeviceDashboardStatus?
    let connected: Bool
    let onRefresh: () -> Void

    var body: some View {
        HStack(alignment: .center, spacing: OpalSpacing.sm) {
            if let status {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: OpalSpacing.lg) { metrics(status) }.fixedSize(horizontal: true, vertical: false)
                    VStack(alignment: .leading, spacing: OpalSpacing.sm) { metrics(status) }
                }
            } else {
                Label(
                    OpalL10n.text(connected ? "hub.dashboard.status_waiting" : "hub.dashboard.status_unavailable"),
                    systemImage: "waveform.path.ecg"
                )
                .font(.callout)
                .foregroundStyle(OpalFluidPalette.secondaryText)
                .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
            if connected {
                OpalGlassIconButton(
                    systemName: "arrow.clockwise", tint: OpalFluidPalette.brandBlue,
                    size: OpalControlSize.iconButtonCompact, iconSize: 12, helpText: OpalL10n.text("hub.dashboard.refresh")
                ) { onRefresh() }
            }
        }
    }

    @ViewBuilder
    private func metrics(_ status: DeviceDashboardStatus) -> some View {
        if let battery = status.battery {
            let suffix = status.isCharging == true ? " · " + OpalL10n.text("hub.device.status_charging") : ""
            metric(icon: batterySymbol(battery, charging: status.isCharging == true),
                   title: OpalL10n.text("hub.dashboard.battery"), value: "\(battery)%\(suffix)")
        } else if status.isCharging == true {
            metric(icon: "bolt.fill", title: OpalL10n.text("hub.dashboard.battery"),
                   value: OpalL10n.text("hub.device.status_charging"))
        }
        if let network = status.network {
            metric(icon: network.systemImage, title: OpalL10n.text("hub.dashboard.network"),
                   value: OpalL10n.text("hub.dashboard.network." + network.rawValue))
        }
        if let storage = status.storage {
            let free = ByteCountFormatter.string(fromByteCount: storage.freeBytes, countStyle: .file)
            metric(icon: "internaldrive", title: OpalL10n.text("hub.dashboard.storage"), value: free)
        }
    }

    private func metric(icon: String, title: String, value: String) -> some View {
        Label {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.caption).foregroundStyle(OpalFluidPalette.secondaryText)
                Text(value).font(.subheadline.weight(.semibold)).monospacedDigit()
            }
        } icon: {
            Image(systemName: icon).font(.system(size: 16, weight: .medium))
                .foregroundStyle(OpalFluidPalette.brandBlue).frame(width: 26)
        }
        .accessibilityElement(children: .combine)
    }

    private func batterySymbol(_ battery: Int, charging: Bool) -> String {
        if charging { return "battery.100percent.bolt" }
        switch battery {
        case 0...10: return "battery.0percent"
        case 11...35: return "battery.25percent"
        case 36...65: return "battery.50percent"
        case 66...90: return "battery.75percent"
        default: return "battery.100percent"
        }
    }
}
