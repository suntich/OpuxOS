import AppKit
import OpalDeskCore
import SwiftUI

enum WindowID {
    static let main = "main"
    static let fileBrowser = "file-browser"
    static let deviceDashboard = "device-dashboard"
    static let deviceDashboardTool = "device-dashboard-tool"
}

@MainActor
final class OpalDeskAppDelegate: NSObject, NSApplicationDelegate {
    var onTerminate: (@MainActor () -> Void)?
    var castMenu: NativeCastMenuController?

    var onOpenURLs: (@MainActor ([URL]) -> Void)? {
        didSet {
            flushPendingURLsIfReady()
        }
    }

    var servicesProvider: Any? {
        didSet {
            registerServicesProviderIfAvailable()
        }
    }

    private var pendingOpenURLs: [URL] = []

    func applicationDidFinishLaunching(_ notification: Notification) {
        registerServicesProviderIfAvailable()
        castMenu?.install()
    }

    func application(_ application: NSApplication, open urls: [URL]) {
        guard !urls.isEmpty else { return }
        if let onOpenURLs {
            onOpenURLs(urls)
        } else {
            pendingOpenURLs.append(contentsOf: urls)
        }
    }

    func applicationWillTerminate(_ notification: Notification) {
        onTerminate?()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        // Stay resident in the macOS Menu Bar when the main window is closed.
        false
    }

    private func flushPendingURLsIfReady() {
        guard let onOpenURLs, !pendingOpenURLs.isEmpty else { return }
        let queued = pendingOpenURLs
        pendingOpenURLs.removeAll()
        onOpenURLs(queued)
    }

    private func registerServicesProviderIfAvailable() {
        guard let servicesProvider, let app = NSApp else { return }
        app.servicesProvider = servicesProvider
        NSUpdateDynamicServices()
    }
}

@main
struct OpalDeskMacApp: App {
    @NSApplicationDelegateAdaptor(OpalDeskAppDelegate.self) private var appDelegate
    @State private var model = AppModel()

    var body: some Scene {
        let resolvedLocale = model.preferences.resolvedLocale
        let resolvedDirection: LayoutDirection = resolvedLocale.language.characterDirection == .rightToLeft ? .rightToLeft : .leftToRight
        Window("OpalCast", id: WindowID.main) {
            MainWindowRootView(model: model, appDelegate: appDelegate)
                .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
        }
        .defaultSize(width: 1180, height: 740)
        .onChange(of: model.preferences.localizationRevision) { _, _ in
            appDelegate.castMenu?.install()
        }

        Window(OpalL10n.text("hub.dashboard.title"), id: WindowID.deviceDashboard) {
            ScrollView {
                DeviceDashboardView(model: model)
                    .padding(OpalSpacing.xxl)
                    .frame(maxWidth: 1040)
                    .frame(maxWidth: .infinity)
            }
            .frame(minWidth: 380, minHeight: 430)
            .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
            .background(OpalAmbientBackdrop())
        }
        .defaultSize(width: 920, height: 570)

        WindowGroup(OpalL10n.text("hub.dashboard.tools"), id: WindowID.deviceDashboardTool, for: DeviceDashboardToolRoute.self) { $route in
            if let route {
                Group {
                    if route.tool == .files {
                        DeviceFileWorkspaceView(model: model, fingerprint: route.fingerprint, onlyCompanion: true)
                    } else {
                        DeviceNotificationsView(model: model, scope: route)
                    }
                }
                .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
            }
        }
        .defaultSize(width: 680, height: 545)

        Window(OpalL10n.text("window.file_browser"), id: WindowID.fileBrowser) {
            FileBrowserWindowHostView(model: model)
                .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
        }
        .defaultSize(width: 980, height: 640)

        WindowGroup(OpalL10n.text("window.file_browser"), id: "device-files", for: String.self) { $fingerprint in
            if let fingerprint {
                DeviceFileWorkspaceView(model: model, fingerprint: fingerprint)
                    .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
            }
        }
        .defaultSize(width: 760, height: 540)

        Window(OpalL10n.text("hub.device.notifications"), id: "device-notifications") {
            DeviceNotificationsView(model: model)
                .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
        }
        .defaultSize(width: 560, height: 600)

        MenuBarExtra {
            MenuBarHostView(model: model, appDelegate: appDelegate)
                .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
        } label: {
            Image(systemName: menuBarIconName)
                .symbolRenderingMode(.hierarchical)
        }
        .menuBarExtraStyle(.window)

        Settings {
            SettingsView(model: model)
                .environment(\.locale, resolvedLocale)
                .environment(\.layoutDirection, resolvedDirection)
        }
    }

    private var menuBarIconName: String {
        if model.isAuthenticated {
            return "macbook.and.iphone"
        }
        if model.companionState.isConnected {
            return "iphone.radiowaves.left.and.right"
        }
        return "display"
    }
}

// MARK: - Shared Integration Helpers (DRY across Scenes)

@MainActor
private func wireSharedAppIntegration(
    model: AppModel,
    appDelegate: OpalDeskAppDelegate,
    openWindow: OpenWindowAction
) {
    model.onRequestOpenMainWindow = {
        openWindow(id: WindowID.main)
        NSApp.activate(ignoringOtherApps: true)
    }
    model.onRequestOpenFileBrowserWindow = {
        openWindow(id: WindowID.fileBrowser)
        NSApp.activate(ignoringOtherApps: true)
    }
    appDelegate.onTerminate = {
        model.cleanupOnTerminate()
    }
    appDelegate.onOpenURLs = { urls in
        model.handleIncomingURLs(urls)
    }
    appDelegate.servicesProvider = model.finderServicesProvider
    if appDelegate.castMenu == nil {
        appDelegate.castMenu = NativeCastMenuController(model: model) { id, device in
            if let device { openWindow(id: id, value: device) }
            else { openWindow(id: id) }
            NSApp.activate(ignoringOtherApps: true)
        }
    }
    appDelegate.castMenu?.install()
}

/// Shared APK installer sheet modifier so `MainWindowRootView` and `FileBrowserWindowHostView` stay DRY.
private struct ApkInstallerSheetHostModifier: ViewModifier {
    @Bindable var model: AppModel
    let targetWindow: ApkInstallerContext.PresentationTarget

    func body(content: Content) -> some View {
        content.sheet(item: installerBinding) { ctx in
            ApkInstallerSheet(
                packageURL: ctx.packageURL,
                preloadedInfo: ctx.preloadedInfo,
                installState: model.apkInstallState,
                targetDeviceName: model.isFileDeviceConnected ? model.fileDeviceName : nil,
                targetPicker: AnyView(DeviceFileTargetPicker(model: model, allowSelection: ctx.remoteFilePath == nil)),
                onInstall: { info, replaceExisting, allowDowngrade in
                    model.startApkInstallation(
                        info: info,
                        replaceExisting: replaceExisting,
                        allowDowngrade: allowDowngrade
                    )
                },
                onCancel: {
                    model.dismissApkInstaller()
                }
            )
        }
    }

    private var installerBinding: Binding<ApkInstallerContext?> {
        Binding(
            get: {
                guard let ctx = model.apkInstallerContext, ctx.targetWindow == targetWindow else { return nil }
                return ctx
            },
            set: { newValue in
                if newValue == nil {
                    model.dismissApkInstaller()
                }
            }
        )
    }
}

// MARK: - Window Root Hosts

private struct MainWindowRootView: View {
    @Bindable var model: AppModel
    let appDelegate: OpalDeskAppDelegate
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        Group {
            if model.isShowingDisplayCanvas {
                DisplayWindowView(model: model)
                    .navigationTitle(windowTitle)
            } else {
                DeviceHubView(model: model)
                    .navigationTitle("OpalCast")
                    .modifier(OpalTitleFreeToolbar())
            }
        }
        .frame(minWidth: model.mainCastEdgeDock.isPreview ? 0 : 820,
               minHeight: model.mainCastEdgeDock.isPreview ? 0 : 540)
        .onAppear {
            wireSharedAppIntegration(model: model, appDelegate: appDelegate, openWindow: openWindow)
        }
        .onOpenURL { url in
            model.handleIncomingURL(url)
        }
        .modifier(ApkInstallerSheetHostModifier(model: model, targetWindow: .main))
        .sheet(isPresented: $model.isShortcutManagerPresented) {
            ShortcutManagerSheet(
                availableApps: model.shortcutAppCandidates(),
                onLaunchShortcut: { shortcut in
                    model.isShortcutManagerPresented = false
                    model.handleIncomingURL(shortcut.deepLinkURL)
                },
                onClose: {
                    model.isShortcutManagerPresented = false
                }
            )
        }
    }

    private var windowTitle: String {
        guard let conn = model.activeConnection else { return "OpalCast" }
        let appLabel = model.deviceState.topAppLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        return appLabel.isEmpty ? conn.deviceName : "\(conn.deviceName) · \(appLabel)"
    }
}

/// Removes the redundant macOS 15+ titlebar text when our borderless fluid canvas renders its own header.
private struct OpalTitleFreeToolbar: ViewModifier {
    func body(content: Content) -> some View {
        if #available(macOS 15, *) {
            content.toolbar(removing: .title)
        } else {
            content
        }
    }
}

private struct FileBrowserWindowHostView: View {
    @Bindable var model: AppModel

    var body: some View {
        RemoteFileBrowserWindowView(
            deviceName: model.fileDeviceName.isEmpty ? OpalL10n.text("common.android_device") : model.fileDeviceName,
            isConnected: model.isFileDeviceConnected,
            currentPath: model.fileBrowserCurrentPath,
            items: model.fileBrowserItems,
            isLoadingFiles: model.isLoadingFileBrowser,
            filesError: model.fileBrowserError,
            storageReport: model.fileBrowserStorageReport,
            isScanningStorage: model.isScanningRemoteStorage,
            storageError: model.fileBrowserStorageError,
            transfers: model.fileBrowserTransfers,
            finderMountState: model.finderMountState,
            quickLookLoadingPath: model.quickLookLoadingPath,
            directOpenMaxMB: model.preferences.fileDirectOpenMaxMB,
            actions: model.makeFileBrowserActions(),
            devicePicker: AnyView(DeviceFileTargetPicker(model: model))
        )
        .id(model.fileDeviceFingerprint ?? "")
        .modifier(OpalTitleFreeToolbar())
        .background(WindowChromeConfigurator(isImmersiveCanvas: false))
        .onAppear {
            model.ensureFileBrowserInitialLoad()
        }
        .onChange(of: model.isFileDeviceConnected) { _, connected in
            if connected {
                model.ensureFileBrowserInitialLoad()
            }
        }
        .onChange(of: model.fileDeviceChoices) { _, _ in
            model.ensureFileBrowserInitialLoad()
        }
        .modifier(ApkInstallerSheetHostModifier(model: model, targetWindow: .fileBrowser))
    }
}

private struct MenuBarHostView: View {
    @Bindable var model: AppModel
    let appDelegate: OpalDeskAppDelegate
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        MenuBarView(model: model)
            .onAppear {
                wireSharedAppIntegration(model: model, appDelegate: appDelegate, openWindow: openWindow)
            }
    }
}
