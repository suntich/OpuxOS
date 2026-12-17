import AppKit
import OpalDeskCore

@MainActor
@resultBuilder
enum NativeCastMenuBuilder {
    static func buildBlock(_ parts: [NSMenuItem]...) -> [NSMenuItem] { parts.flatMap { $0 } }
    static func buildExpression(_ item: NSMenuItem) -> [NSMenuItem] { [item] }
    static func buildExpression(_ items: [NSMenuItem]) -> [NSMenuItem] { items }
    static func buildOptional(_ items: [NSMenuItem]?) -> [NSMenuItem] { items ?? [] }
    static func buildEither(first items: [NSMenuItem]) -> [NSMenuItem] { items }
    static func buildEither(second items: [NSMenuItem]) -> [NSMenuItem] { items }
    static func buildArray(_ groups: [[NSMenuItem]]) -> [NSMenuItem] { groups.flatMap { $0 } }
}

@MainActor
struct NativeCastMenuItems {
    let model: AppModel
    let openWindow: (String, String?) -> Void
    let ownership: CastMenuOwnership?
    private let currentOwner: () -> CastMenuOwnership?

    init(model: AppModel, openWindow: @escaping (String, String?) -> Void,
         currentOwner: (() -> CastMenuOwnership?)? = nil) {
        self.model = model
        self.openWindow = openWindow
        let resolve = currentOwner ?? { [weak model] in model.flatMap { CastMenuOwnership.current(model: $0) } }
        self.currentOwner = resolve
        ownership = resolve()
    }

    private var isDesktop: Bool { ownership?.scope == .desktop }

    private var popout: PopoutAppController? {
        guard case .standalone(let id) = ownership?.scope else { return nil }
        return model.popoutManager.controllers.first { $0.id == id }
    }

    private var authenticated: Bool { ownership?.authenticated == true }
    private var hasFrame: Bool {
        (popout?.videoMetrics.totalFramesDecoded ?? (isDesktop ? model.videoMetrics.totalFramesDecoded : 0)) > 0
    }
    private var currentDevice: String? {
        guard authenticated else { return nil }
        let raw = popout?.authenticatedFingerprint ?? (isDesktop ? model.activeConnection?.fingerprint : nil)
        let id = FingerprintUtil.normalize(raw ?? "")
        return id.isEmpty ? nil : id
    }
    private var title: String? {
        if let popout { return "\(popout.appLabel) · \(popout.deviceName)" }
        return isDesktop ? model.activeConnection?.deviceName : nil
    }

    @NativeCastMenuBuilder
    func makeItems() -> [NSMenuItem] {
        if let title {
            header(title)
            NSMenuItem.separator()
        }
        primary
        NSMenuItem.separator()
        submenu("cast.edge.menu_navigation", navigation)
        submenu("cast.edge.menu_device", device)
        submenu("cast.edge.toolbar_display", display)
        submenu("cast.edge.toolbar_capture", audioAndCapture)
        NSMenuItem.separator()
        if ownership != nil {
            scoped(isDesktop ? "menu.disconnect_home" : "cast.edge.menu_close_standalone",
                   icon: "rectangle.portrait.and.arrow.right", shortcut: "w", modifiers: [.command, .shift]) {
                if let popout { model.popoutManager.closeWindow(id: popout.id) }
                else { model.forceDisconnectAndReturnHome() }
            }
        } else {
            header(OpalL10n.text("cast.edge.menu_focus_cast"))
        }
        command("cast.edge.toolbar_visibility", icon: "rectangle.topthird.inset.filled",
                checked: model.preferences.showCastToolbar, shortcut: "u", modifiers: [.command, .option, .shift]) {
            model.preferences.showCastToolbar.toggle()
        }
        command("menu.quit_opaldesk", shortcut: "q", modifiers: [.command, .option], perform: model.forceTerminateApp)
    }

    @NativeCastMenuBuilder
    private var primary: [NSMenuItem] {
        scoped("cast.edge.menu_open_quick", icon: "square.grid.2x2",
               enabled: isDesktop && model.canUseWorkspaceQuick && !model.workspaceQuick.isPanelOpen) {
            guard model.canUseWorkspaceQuick else { return }
            model.workspaceQuick.present(from: .castMenu, send: model.sendWorkspaceQuick)
        }
        scoped("menu.back", icon: "chevron.backward", enabled: authenticated, shortcut: "[") {
            if let popout { popout.sendAndroidBack() }
            else { model.sendAndroidBack() }
        }
        if isDesktop && model.canExitRemoteFullscreen {
            scoped("display.exit_fullscreen", icon: "pip.exit", perform: model.exitAndroidAppFullscreen)
        }
        if isDesktop {
            scoped(model.isWindowFullscreen ? "cast.edge.exit_local_fullscreen" : "menu.enter_fullscreen",
                   icon: model.isWindowFullscreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right",
                   shortcut: "f", modifiers: [.command, .control], perform: model.toggleMainWindowFullscreen)
        } else if let popout, popout.isNativeFullscreen {
            scoped("cast.edge.exit_local_fullscreen", icon: "arrow.down.right.and.arrow.up.left",
                   shortcut: "f", modifiers: [.command, .control], perform: popout.exitNativeFullscreen)
        }
    }

    @NativeCastMenuBuilder
    private var navigation: [NSMenuItem] {
        if let popout {
            scoped("popout.return_desktop_help", icon: "macwindow.on.rectangle",
                   enabled: authenticated && popout.canReturnToDesktop) {
                if popout.canReturnToDesktop { popout.returnToDesktop() }
            }
        } else {
            scoped("menu.home", icon: "house", enabled: authenticated,
                   shortcut: "h", modifiers: [.command, .shift], perform: model.sendAndroidHome)
            scoped("menu.recents", icon: "rectangle.stack", enabled: authenticated, perform: model.sendAndroidRecents)
        }
    }

    @NativeCastMenuBuilder
    private var device: [NSMenuItem] {
        command("hub.dashboard.title", icon: "macbook.and.iphone") { openWindow(WindowID.deviceDashboard, nil) }
        command("menu.phone_files_ellipsis", icon: "folder", enabled: ownership == nil || currentDevice != nil,
                shortcut: "f", modifiers: [.command, .shift], perform: openPhoneFiles)
        if isDesktop {
            scoped("hub.row.standalone_window", icon: "macwindow.on.rectangle", enabled: authenticated) {
                model.openRemoteAppPicker(for: .activeDesktop)
            }
            scoped("menu.install_apk_ellipsis", icon: "shippingbox", enabled: authenticated,
                   shortcut: "i", modifiers: [.command, .shift]) {
                model.presentApkFileChooser(targetWindow: .main)
            }
        }
        if ownership == nil || model.deviceFileChannel?.fingerprint == currentDevice {
            command(model.finderMountState.isMounted ? "menu.open_finder_disk" : "menu.mount_finder",
                    icon: "externaldrive", enabled: model.isAnyChannelConnected,
                    shortcut: "f", modifiers: [.command, .option]) {
                guard ownership == nil || (ownsCurrentWindow() && model.deviceFileChannel?.fingerprint == currentDevice) else { return }
                if model.finderMountState.isMounted { model.openMountedFinderVolume() }
                else { model.toggleFinderMount() }
            }
        }
        command("menu.shortcuts_ellipsis") { model.openShortcutManager() }
    }

    @NativeCastMenuBuilder
    private var display: [NSMenuItem] {
        if let popout { standaloneDisplay(popout) }
        else if isDesktop { mainDisplay }
        scoped("menu.reload_dpi", icon: "textformat.size",
               enabled: authenticated && (popout != nil || !model.deviceState.topAppPackage.isEmpty)) {
            if let popout { popout.reloadAppDPI() }
            else { model.reloadCurrentAppDPI() }
        }
        scoped("menu.request_idr", icon: "arrow.triangle.2.circlepath", enabled: authenticated) {
            if let popout { popout.requestIDR() }
            else { model.requestIDR() }
        }
    }

    @NativeCastMenuBuilder
    private var mainDisplay: [NSMenuItem] {
        scoped(model.isBlackoutActive ? "menu.screen_on" : "menu.screen_off",
               icon: model.isBlackoutActive ? "iphone" : "iphone.slash", enabled: authenticated,
               shortcut: "b", modifiers: [.command, .shift], perform: model.toggleBlackout)
        scoped("menu.toggle_mode", icon: "macwindow", enabled: authenticated, shortcut: "d", modifiers: [.command, .shift],
               perform: model.toggleDisplayMode)
        scoped("menu.rotate_cw", icon: "rotate.right", enabled: authenticated, shortcut: "r", modifiers: [.command, .shift],
               perform: model.rotateClockwise)
        if model.displayMode == .mirror && !model.isWindowFullscreen {
            dockMenuItem(dock: model.mainCastEdgeDock, width: model.currentVideoWidth, height: model.currentVideoHeight) {
                model.resizeDebounceTask?.cancel()
            }
        }
        scoped("display.cursor.single", checked: model.preferences.hideLocalCursor) {
            model.preferences.hideLocalCursor.toggle()
            model.popoutManager.updateHideLocalCursor(model.preferences.hideLocalCursor)
        }
        scoped("settings.hud.title", checked: model.preferences.showHUDStats) { model.preferences.showHUDStats.toggle() }
        if authenticated {
            submenu("settings.bitrate.label", DisplayPresets.bitrateOptionsKbps.map { rate in
                scoped(rate == 0 ? "settings.bitrate.auto_option" : "\(rate / 1000) Mbps",
                       checked: model.preferences.bitrateKbps == rate) { model.applyBitrateKbps(rate) }
            })
        }
    }

    @NativeCastMenuBuilder
    private var audioAndCapture: [NSMenuItem] {
        let muted = popout?.isAudioMuted ?? model.isAudioMuted
        scoped(muted ? "menu.unmute" : "menu.mute", icon: muted ? "speaker.slash" : "speaker.wave.2",
               enabled: authenticated, shortcut: "m", modifiers: [.command, .shift]) {
            if let popout { popout.toggleAudioMute() }
            else { model.toggleAudio() }
        }
        if isDesktop {
            scoped(model.isMicEnabled ? "display.mic.off_help" : "display.mic.on_help",
                   icon: model.isMicEnabled ? "mic.fill" : "mic.slash", enabled: authenticated, perform: model.toggleMicrophone)
            scoped(model.isCameraEnabled ? "display.cam.off_help" : "display.cam.on_help",
                   icon: model.isCameraEnabled ? "video.fill" : "video.slash", enabled: authenticated, perform: model.toggleCamera)
        }
        scoped("menu.screenshot", icon: "camera", enabled: authenticated && hasFrame, shortcut: "s", modifiers: [.command, .shift]) {
            if let popout { popout.captureScreenshot() }
            else { model.captureMainWindowScreenshot() }
        }
        let recording = popout?.isRecording ?? (isDesktop && model.isMainWindowRecording)
        let recordingLabel = OpalL10n.format("menu.stop_recording_fmt", popout?.formattedRecordingDuration ?? model.formattedRecordingDuration)
        scoped(recording ? recordingLabel : "menu.start_recording", icon: recording ? "stop.circle.fill" : "record.circle",
               enabled: authenticated && (hasFrame || recording), shortcut: "v", modifiers: [.command, .shift]) {
            if let popout { popout.toggleRecording() }
            else { model.toggleMainWindowRecording() }
        }
    }

    @NativeCastMenuBuilder
    private func standaloneDisplay(_ popout: PopoutAppController) -> [NSMenuItem] {
        scoped(popout.isPinnedOnTop ? "popout.unpin_shortcut" : "popout.pin_shortcut",
               icon: popout.isPinnedOnTop ? "pin.fill" : "pin", perform: popout.togglePinnedOnTop)
        if !popout.isNativeFullscreen {
            dockMenuItem(dock: popout.castEdgeDock, width: popout.currentVideoWidth, height: popout.currentVideoHeight,
                         willPreview: popout.cancelCanvasResizeForPreview)
        }
        submenu("popout.opacity_a11y", [100, 90, 80, 70, 60, 50, 40].map { percent in
            scoped("\(percent)%", checked: Int((popout.windowOpacity * 100).rounded()) == percent) {
                popout.setWindowOpacity(Double(percent) / 100)
            }
        })
        submenu("popout.menu.aspect_section", PopoutAspectPreset.allCases.map { preset in
            scoped(preset.title, icon: preset.systemImage, checked: popout.activePreset == preset) { popout.applyAspectPreset(preset) }
        })
        submenu("popout.menu.custom_dpi", ([nil] + PopoutAppController.customDpiOptions.map(Optional.some)).map { dpi in
            scoped(dpi.map { "\($0) DPI" } ?? "common.auto", checked: popout.customDpi == dpi) { popout.setCustomDpi(dpi) }
        })
        scoped("popout.menu.compat_res", checked: popout.isCompatibilityResolution) {
            popout.setCompatibilityResolution(!popout.isCompatibilityResolution)
        }
        scoped(popout.isFavorite ? "popout.menu.pinned_fav" : "popout.menu.pin_fav",
               icon: popout.isFavorite ? "star.fill" : "star", perform: popout.toggleFavorite)
        scoped("popout.menu.reload_window", icon: "arrow.clockwise", perform: popout.retryStart)
    }

    private func dockMenuItem(dock: CastEdgeWindowController, width: Int, height: Int,
                              willPreview: @escaping () -> Void) -> NSMenuItem {
        scoped(dock.isPreview ? "cast.edge.preview_restore" : "cast.edge.preview_enter",
               icon: "pip.enter", enabled: dock.isPreview || (authenticated && hasFrame)) {
            let reduceMotion = NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
            if dock.isPreview { dock.restore(reduceMotion: reduceMotion); return }
            let aspect = CGFloat(max(width, 1)) / CGFloat(max(height, 1))
            dock.dockNearest(aspect: aspect, reduceMotion: reduceMotion, onWillPreview: willPreview)
        }
    }

    private func ownsCurrentWindow() -> Bool {
        guard let ownership else { return false }
        return ownership == currentOwner()
    }

    private func scoped(_ title: String, icon: String? = nil, enabled: Bool = true, checked: Bool = false,
                        shortcut: String = "", modifiers: NSEvent.ModifierFlags = [.command],
                        perform: @escaping () -> Void) -> NSMenuItem {
        command(title, icon: icon, enabled: ownership != nil && enabled, checked: checked, shortcut: shortcut, modifiers: modifiers) {
            if ownsCurrentWindow() { perform() }
        }
    }

    private func command(_ title: String, icon: String? = nil, enabled: Bool = true, checked: Bool = false,
                         shortcut: String = "", modifiers: NSEvent.ModifierFlags = [.command],
                         perform: @escaping () -> Void) -> NSMenuItem {
        NativeCastMenuAction.make(OpalL10n.text(title), icon: icon, enabled: enabled, checked: checked,
                                  shortcut: shortcut, modifiers: modifiers, perform: perform)
    }

    private func header(_ title: String) -> NSMenuItem {
        let item = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        item.isEnabled = false
        return item
    }

    private func submenu(_ key: String, _ items: [NSMenuItem]) -> NSMenuItem {
        let title = OpalL10n.text(key)
        let menu = NSMenu(title: title)
        menu.items = items
        let item = NSMenuItem(title: title, action: nil, keyEquivalent: "")
        item.submenu = menu
        return item
    }

    private func openPhoneFiles() {
        if ownership == nil {
            openWindow(WindowID.fileBrowser, nil)
            return
        }
        guard ownsCurrentWindow(), let device = currentDevice else { return }
        if isDesktop && model.deviceConnections.existing(device)?.isAuthenticated != true {
            guard model.canSwitchFileDevice else { return }
            model.selectFileDevice(device)
        }
        openWindow("device-files", device)
    }
}
