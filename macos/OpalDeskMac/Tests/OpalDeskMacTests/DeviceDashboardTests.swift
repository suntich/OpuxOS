import AppKit
import OpalDeskCore
import SwiftUI
import Testing
@testable import OpalDeskMac

struct DeviceDashboardTests {
    private let phone = String(repeating: "ab", count: 32)
    private let tablet = String(repeating: "cd", count: 32)

    @Test func missingAndInvalidTelemetryNeverBecomesAPlaceholder() throws {
        #expect(DeviceDashboardStatus(.init(batteryPct: 68)) == nil)
        let invalid = try DeviceStatePayload.decode(from: Data(
            #"{"batteryPct":101,"chargingState":-1,"networkType":"unknown","storageFreeBytes":32,"storageTotalBytes":12}"#.utf8
        ))
        #expect(DeviceDashboardStatus(invalid) == nil)
        let real = try DeviceStatePayload.decode(from: Data(
            #"{"batteryPct":0,"chargingState":0,"networkType":"ethernet","storageFreeBytes":0,"storageTotalBytes":12}"#.utf8
        ))
        let status = try #require(DeviceDashboardStatus(real))
        #expect(status.battery == 0)
        #expect(status.isCharging == false)
        #expect(status.network == .ethernet)
        #expect(status.storage == .init(freeBytes: 0, totalBytes: 12))
    }

    @Test func explicitDeviceSelectionNeverFallsBackToAnotherLivePeer() {
        let first = DevicePresence.Row(id: phone, name: "Same name", companion: .authenticating(deviceName: "Same name"), isCasting: false)
        let second = DevicePresence.Row(id: tablet, name: "Same name", companion: nil, isCasting: true)
        #expect(DeviceDashboardData.selectedRow(from: [first, second], explicitID: nil, preferredID: nil)?.id == tablet)
        #expect(DeviceDashboardData.selectedRow(from: [first, second], explicitID: phone, preferredID: tablet)?.id == phone)
        #expect(DeviceDashboardData.selectedRow(from: [second], explicitID: phone, preferredID: tablet) == nil)
    }

    @Test func notificationsDistinguishNoResponseAndEmptyAndExcludeCodesFromPreview() {
        typealias State = DeviceDashboardData.NotificationState
        let sample = RemoteNotificationItem(key: "test", pkg: "example.source", title: "A test notification")
        let code = RemoteNotificationItem(key: "secret", pkg: "example.sms", title: "Verification", otpCode: "100000")
        #expect(State(enabled: false, connected: true, items: [sample]) == .disabled)
        #expect(State(enabled: true, connected: false, items: [sample]) == .requiresConnection)
        #expect(State(enabled: true, connected: true, items: nil) == .waiting)
        #expect(State(enabled: true, connected: true, items: []) == .synchronized(count: 0, previews: []))
        #expect(State(enabled: true, connected: true, items: [code, sample]) == .synchronized(count: 2, previews: [sample]))
    }

    @Test func scopedToolsKeepExactDeviceAcrossWindowCoding() throws {
        let route = DeviceDashboardToolRoute(fingerprint: phone, tool: .clipboard)
        #expect(try JSONDecoder().decode(DeviceDashboardToolRoute.self, from: JSONEncoder().encode(route)) == route)
        #expect(route != DeviceDashboardToolRoute(fingerprint: tablet, tool: .clipboard))
        #expect(route != DeviceDashboardToolRoute(fingerprint: phone, tool: .notifications))
    }

    @MainActor @Test func rendersAtNativeNarrowAndWideWidths() throws {
        let paths: [(CGFloat, ColorScheme, Bool, String)] = [
            (940, .light, true, "OpalCast-macOS-设备面板-浅色.png"),
            (450, .dark, true, "OpalCast-macOS-设备面板-深色窄窗.png"),
            (640, .light, false, "OpalCast-macOS-设备面板-随行认证中.png")
        ]
        let previewDirectory = ProcessInfo.processInfo.environment["OPAL_DASHBOARD_PREVIEW_DIR"]
        // This preview-only override is never used by the normal test run.
        let originalLanguage = OpalL10n.currentPreference
        if previewDirectory != nil { OpalL10n.currentPreference = .zhHans }
        defer { if previewDirectory != nil { OpalL10n.currentPreference = originalLanguage } }

        for (width, scheme, companion, filename) in paths {
            let data = try sample(connected: companion)
            let view = DeviceDashboardPage(rows: [data.row], data: data, unavailableSelection: false,
                                           onSelect: { _ in }, onAction: { _ in })
            .padding(OpalSpacing.xxl)
            .overlay(alignment: .topTrailing) {
                Text("演示数据").font(.caption).foregroundStyle(OpalFluidPalette.secondaryText)
                    .padding(OpalSpacing.xxl)
            }
            .frame(width: width, alignment: .leading)
            .fixedSize(horizontal: true, vertical: true)
            .background(OpalAmbientBackdrop())
            .environment(\.colorScheme, scheme)
            let hosting = NSHostingView(rootView: view)
            let appearanceName: NSAppearance.Name = scheme == .dark ? .darkAqua : .aqua
            let appearance = try #require(NSAppearance(named: appearanceName))
            hosting.appearance = appearance
            let size = hosting.fittingSize
            #expect(abs(size.width - width) < 1)
            #expect(size.height > 270 && size.height < 1000)
            guard let previewDirectory else { continue }
            hosting.frame = CGRect(origin: .zero, size: size)
            hosting.layoutSubtreeIfNeeded()
            let image = try #require(hosting.bitmapImageRepForCachingDisplay(in: hosting.bounds))
            appearance.performAsCurrentDrawingAppearance {
                hosting.cacheDisplay(in: hosting.bounds, to: image)
            }
            let png = try #require(image.representation(using: .png, properties: [:]))
            #expect(png.count > 10_000)
            try png.write(to: URL(fileURLWithPath: previewDirectory, isDirectory: true).appendingPathComponent(filename))
        }
    }

    private func sample(connected: Bool) throws -> DeviceDashboardData {
        let state = try DeviceStatePayload.decode(from: Data(
            #"{"batteryPct":78,"chargingState":1,"networkType":"wifi","storageFreeBytes":38710000000,"storageTotalBytes":128000000000}"#.utf8
        ))
        let name = "演示手机"
        let items = [
            RemoteNotificationItem(key: "calendar", pkg: "example.calendar", appLabel: "日历",
                                   title: "设计评审", text: "今天 15:00 · 产品设计"),
            RemoteNotificationItem(key: "files", pkg: "example.files", appLabel: "文件",
                                   title: "传输完成", text: "设计参考.pdf")
        ]
        return DeviceDashboardData(
            row: .init(id: phone, name: name, companion: connected ? .connected(deviceName: name) :
                        .authenticating(deviceName: name), isCasting: true),
            modelName: "Opal Demo · Android", transport: .wirelessWiFi(displayTarget: "", host: nil, port: nil),
            companionLink: connected ? .pairedTLS : nil, status: connected ? DeviceDashboardStatus(state) : nil,
            notifications: .init(enabled: true, connected: connected, items: connected ? items : nil),
            clipboardPreference: true, canClipboard: connected, canDial: connected ? true : nil,
            dialGeneration: connected ? 1 : nil, projection: .main, canOpenApps: true
        )
    }
}
