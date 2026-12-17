import OpalDeskCore
import CryptoKit
import Foundation
import Observation

/// UserDefaults-backed preferences for `OpalDeskMac`.
@MainActor
@Observable
public final class PreferencesStore {
    private enum Key {
        static let preferredCodec = "opaldesk.pref.codec"
        static let bitrateKbps = "opaldesk.pref.bitrateKbps"
        static let defaultDisplayMode = "opaldesk.pref.displayMode"
        static let defaultDPI = "opaldesk.pref.dpi"
        static let targetFPS = "opaldesk.pref.fps"
        static let audioEnabled = "opaldesk.pref.audioEnabled"
        static let mapCommandToCtrl = "opaldesk.pref.mapCommandToCtrl"
        static let clipboardSyncEnabled = "opaldesk.pref.clipboardSyncEnabled"
        static let resolutionPreset = "opaldesk.pref.resolutionPreset"
        static let customAdbPath = "opaldesk.pref.customAdbPath"
        static let showHUDStats = "opaldesk.pref.showHUDStats"
        static let inputBackend = "opaldesk.pref.inputBackend"
        static let usbTetherDiscoveryEnabled = "opaldesk.pref.usbTetherDiscoveryEnabled"
        static let showCastToolbar = "opaldesk.pref.showCastToolbar"
        static let hideLocalCursor = "opaldesk.pref.hideLocalCursor"
        static let companionAutoConnectEnabled = "opaldesk.pref.companionAutoConnectEnabled"
        static let notificationsSyncEnabled = "opaldesk.pref.notificationsSyncEnabled"
        static let autoCopyOtpEnabled = "opaldesk.pref.autoCopyOtpEnabled"
        static let mediaRemoteControlEnabled = "opaldesk.pref.mediaRemoteControlEnabled"
        static let enableEdgeNavigationGestures = "opaldesk.pref.enableEdgeNavigationGestures"
        static let callControlEnabled = "opaldesk.pref.callControlEnabled"
        static let bleNearbyDiscoveryEnabled = "opaldesk.pref.bleNearbyDiscoveryEnabled"
        static let fileDirectOpenMaxMB = "opaldesk.pref.fileDirectOpenMaxMB"
        static let appLanguage = "opaldesk.pref.appLanguage"
    }

    private let defaults: UserDefaults

    public var preferredCodec: OpalCastVideoCodec {
        didSet { defaults.set(Int(preferredCodec.rawValue), forKey: Key.preferredCodec) }
    }

    public var bitrateKbps: Int {
        didSet {
            let clamped = DisplayPresets.clampBitrateKbps(bitrateKbps)
            if clamped != bitrateKbps {
                bitrateKbps = clamped
                return
            }
            defaults.set(clamped, forKey: Key.bitrateKbps)
        }
    }

    public var defaultDisplayMode: OpalCastDisplayMode {
        didSet { defaults.set(Int(defaultDisplayMode.rawValue), forKey: Key.defaultDisplayMode) }
    }

    public var defaultDPI: Int {
        didSet { defaults.set(defaultDPI, forKey: Key.defaultDPI) }
    }

    public var targetFPS: Int {
        didSet { defaults.set(targetFPS, forKey: Key.targetFPS) }
    }

    public var audioEnabled: Bool {
        didSet { defaults.set(audioEnabled, forKey: Key.audioEnabled) }
    }

    public var mapCommandToCtrl: Bool {
        didSet { defaults.set(mapCommandToCtrl, forKey: Key.mapCommandToCtrl) }
    }

    public var clipboardSyncEnabled: Bool {
        didSet { defaults.set(clipboardSyncEnabled, forKey: Key.clipboardSyncEnabled) }
    }

    public var resolutionPreset: DisplayResolutionPreset {
        didSet { defaults.set(resolutionPreset.rawValue, forKey: Key.resolutionPreset) }
    }

    public var customAdbPath: String {
        didSet { defaults.set(customAdbPath, forKey: Key.customAdbPath) }
    }

    public var showHUDStats: Bool {
        didSet { defaults.set(showHUDStats, forKey: Key.showHUDStats) }
    }

    public var inputBackend: OpalCastInputBackend {
        didSet { defaults.set(inputBackend.rawValue, forKey: Key.inputBackend) }
    }

    /// Beta opt-in (default OFF): discovers Android OpalDesk hosts over macOS USB Tethering (CDC-NCM).
    public var usbTetherDiscoveryEnabled: Bool {
        didSet { defaults.set(usbTetherDiscoveryEnabled, forKey: Key.usbTetherDiscoveryEnabled) }
    }

    /// Retains the optional floating controls. Missing preferences use the native Cast menu.
    public var showCastToolbar: Bool {
        didSet { defaults.set(showCastToolbar, forKey: Key.showCastToolbar) }
    }

    public var hideLocalCursor: Bool {
        didSet { defaults.set(hideLocalCursor, forKey: Key.hideLocalCursor) }
    }

    /// Automatically maintains a lightweight background `.companion` link to trusted LAN devices.
    public var companionAutoConnectEnabled: Bool {
        didSet { defaults.set(companionAutoConnectEnabled, forKey: Key.companionAutoConnectEnabled) }
    }

    /// Mirrors Android status bar notifications into macOS Notification Center and the Menu Bar.
    public var notificationsSyncEnabled: Bool {
        didSet { defaults.set(notificationsSyncEnabled, forKey: Key.notificationsSyncEnabled) }
    }

    /// Automatically copies detected SMS/app OTP verification codes to the macOS clipboard.
    public var autoCopyOtpEnabled: Bool {
        didSet { defaults.set(autoCopyOtpEnabled, forKey: Key.autoCopyOtpEnabled) }
    }

    /// Mirrors active Android media playback to `MPNowPlayingInfoCenter` and forwards media keys.
    public var mediaRemoteControlEnabled: Bool {
        didSet { defaults.set(mediaRemoteControlEnabled, forKey: Key.mediaRemoteControlEnabled) }
    }

    /// Enables two-finger trackpad edge swipe navigation (Predictive Back, Home, Notification shade) and rotation.
    public var enableEdgeNavigationGestures: Bool {
        didSet { defaults.set(enableEdgeNavigationGestures, forKey: Key.enableEdgeNavigationGestures) }
    }

    /// Displays the floating macOS Call Control HUD and enables quick answering/dialing for Android phone calls.
    public var callControlEnabled: Bool {
        didSet { defaults.set(callControlEnabled, forKey: Key.callControlEnabled) }
    }

    /// Passively scans nearby trusted Android phones via BLE and enables 1-click authenticated hotspot triggering.
    public var bleNearbyDiscoveryEnabled: Bool {
        didSet { defaults.set(bleNearbyDiscoveryEnabled, forKey: Key.bleNearbyDiscoveryEnabled) }
    }

    /// Max file size in MB (default 10; 0 disables) eligible for direct-open from the bounded temp cache.
    public var fileDirectOpenMaxMB: Int {
        didSet {
            let clamped = FileBrowserPresentation.clampDirectOpenMaxMB(fileDirectOpenMaxMB)
            if clamped != fileDirectOpenMaxMB {
                fileDirectOpenMaxMB = clamped
                return
            }
            defaults.set(clamped, forKey: Key.fileDirectOpenMaxMB)
        }
    }

    /// Display language preference (`system`, `zh-Hans`, or `en`).
    public var appLanguage: AppLanguage {
        didSet {
            defaults.set(appLanguage.rawValue, forKey: Key.appLanguage)
            languagePriorities = appLanguage == .system ? [] : [appLanguage.rawValue]
        }
    }

    public private(set) var localizationRevision = 0

    public var languagePriorities: [String] {
        didSet {
            defaults.set(languagePriorities, forKey: "opaldesk.pref.languagePriorities")
            applyLanguagePriorities()
        }
    }

    public var traditionalChineseInstalled: Bool {
        didSet {
            defaults.set(traditionalChineseInstalled, forKey: "opaldesk.pref.traditionalChineseInstalled")
            applyLanguagePriorities()
        }
    }

    public private(set) var reviewedLanguageData: Data?

    public var reviewedLanguage: MacLanguagePacks.ReviewedMetadata? {
        reviewedLanguageData.flatMap(MacLanguagePacks.inspectReviewed)
    }

    func installReviewedLanguage(_ bytes: Data) -> Bool {
        guard let approved = MacLanguagePacks.inspectReviewed(bytes) else { return false }
        let floorKey = "opaldesk.pref.languageVersion." + approved.id
        let digest = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        let previous = defaults.dictionary(forKey: floorKey)
        let version = previous?["version"] as? Int ?? 0
        guard approved.version > version || (approved.version == version && previous?["digest"] as? String == digest)
        else { return false }
        defaults.set(["version": approved.version, "digest": digest], forKey: floorKey)
        defaults.set(bytes, forKey: "opaldesk.pref.reviewedLanguage")
        reviewedLanguageData = bytes
        applyLanguagePriorities()
        return true
    }

    func removeReviewedLanguage() {
        defaults.removeObject(forKey: "opaldesk.pref.reviewedLanguage")
        reviewedLanguageData = nil
        applyLanguagePriorities()
    }

    private func applyLanguagePriorities() {
        MacLanguagePacks.update(priorities: languagePriorities, traditionalChinese: traditionalChineseInstalled, reviewed: reviewedLanguageData)
        OpalL10n.currentPreference = MacLanguagePacks.displayLocale.map {
            $0.language.languageCode?.identifier == "zh" ? .zhHans : .en
        } ?? appLanguage
        localizationRevision &+= 1
    }

    public var resolvedLocale: Locale {
        let _ = localizationRevision
        return MacLanguagePacks.displayLocale ?? OpalL10n.resolveLanguage(preference: appLanguage).locale
    }

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults

        let codecRaw = defaults.object(forKey: Key.preferredCodec) as? Int
        self.preferredCodec = codecRaw.flatMap { OpalCastVideoCodec(rawValue: UInt8($0)) } ?? .hevc

        if let storedBitrate = defaults.object(forKey: Key.bitrateKbps) as? Int {
            self.bitrateKbps = DisplayPresets.clampBitrateKbps(storedBitrate)
        } else {
            self.bitrateKbps = DisplayPresets.defaultBitrateKbps
        }

        let modeRaw = defaults.object(forKey: Key.defaultDisplayMode) as? Int
        let parsedMode = modeRaw.flatMap { OpalCastDisplayMode(rawValue: UInt8($0)) }
        self.defaultDisplayMode = (parsedMode == .mirror) ? .mirror : .dex

        let storedDPI = defaults.integer(forKey: Key.defaultDPI)
        self.defaultDPI = DisplayPresets.dpiOptions.contains(storedDPI)
            ? storedDPI
            : DisplayPresets.automaticReceiverDPI

        let storedFPS = defaults.object(forKey: Key.targetFPS) as? Int ?? DisplayPresets.defaultFPS
        self.targetFPS = DisplayPresets.isValidTargetFPS(storedFPS)
            ? storedFPS
            : DisplayPresets.defaultFPS

        self.audioEnabled = defaults.object(forKey: Key.audioEnabled) as? Bool ?? true
        self.mapCommandToCtrl = defaults.object(forKey: Key.mapCommandToCtrl) as? Bool ?? true
        self.clipboardSyncEnabled = defaults.object(forKey: Key.clipboardSyncEnabled) as? Bool ?? true

        let presetRaw = defaults.string(forKey: Key.resolutionPreset) ?? DisplayResolutionPreset.matchWindow.rawValue
        self.resolutionPreset = DisplayResolutionPreset(rawValue: presetRaw) ?? .matchWindow

        self.customAdbPath = defaults.string(forKey: Key.customAdbPath) ?? ""
        self.showHUDStats = defaults.object(forKey: Key.showHUDStats) as? Bool ?? false

        let backendRaw = defaults.string(forKey: Key.inputBackend) ?? OpalCastInputBackend.auto.rawValue
        self.inputBackend = OpalCastInputBackend(rawValue: backendRaw) ?? .auto

        self.usbTetherDiscoveryEnabled = defaults.object(forKey: Key.usbTetherDiscoveryEnabled) as? Bool ?? false
        self.showCastToolbar = defaults.object(forKey: Key.showCastToolbar) as? Bool ?? false
        self.hideLocalCursor = defaults.object(forKey: Key.hideLocalCursor) as? Bool ?? false
        self.companionAutoConnectEnabled = defaults.object(forKey: Key.companionAutoConnectEnabled) as? Bool ?? true
        self.notificationsSyncEnabled = defaults.object(forKey: Key.notificationsSyncEnabled) as? Bool ?? true
        self.autoCopyOtpEnabled = defaults.object(forKey: Key.autoCopyOtpEnabled) as? Bool ?? false
        self.mediaRemoteControlEnabled = defaults.object(forKey: Key.mediaRemoteControlEnabled) as? Bool ?? true
        self.enableEdgeNavigationGestures = defaults.object(forKey: Key.enableEdgeNavigationGestures) as? Bool ?? true
        self.callControlEnabled = defaults.object(forKey: Key.callControlEnabled) as? Bool ?? true
        self.bleNearbyDiscoveryEnabled = defaults.object(forKey: Key.bleNearbyDiscoveryEnabled) as? Bool ?? true
        if let storedDirectOpen = defaults.object(forKey: Key.fileDirectOpenMaxMB) as? Int {
            self.fileDirectOpenMaxMB = FileBrowserPresentation.clampDirectOpenMaxMB(storedDirectOpen)
        } else {
            self.fileDirectOpenMaxMB = FileBrowserPresentation.defaultDirectOpenMaxMB
        }

        let langRaw = defaults.string(forKey: Key.appLanguage) ?? AppLanguage.system.rawValue
        let resolvedPref = AppLanguage(rawValue: langRaw) ?? .system
        self.appLanguage = resolvedPref
        self.languagePriorities = MacLanguagePacks.normalized(defaults.stringArray(forKey: "opaldesk.pref.languagePriorities")
            ?? (resolvedPref == .system ? [] : [resolvedPref.rawValue]))
        self.traditionalChineseInstalled = defaults.bool(forKey: "opaldesk.pref.traditionalChineseInstalled")
        self.reviewedLanguageData = defaults.data(forKey: "opaldesk.pref.reviewedLanguage")
        self.applyLanguagePriorities()
    }
}
