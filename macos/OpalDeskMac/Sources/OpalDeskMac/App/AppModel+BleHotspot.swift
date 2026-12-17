import AppKit
import Foundation
import OpalDeskCore
import os

extension AppModel {
    // MARK: - BLE Nearby Authenticated Hotspot Trigger & 20s Auto-Connect Probe

    public func dismissBleHotspotBanner() {
        bleHotspotProbeTask?.cancel()
        bleHotspotProbeTask = nil
        bleHotspotBanner = nil
    }

    public func triggerBleHotspot(for device: DiscoveredBleDevice) {
        guard triggeringBleDeviceId == nil else { return }
        bleHotspotProbeTask?.cancel()
        bleHotspotProbeTask = nil

        let deviceName = device.trustedDevice.deviceName
        triggeringBleDeviceId = device.id
        bleHotspotBanner = BleHotspotBannerState(
            kind: .loading,
            title: OpalL10n.format("app.ble.waking_title_fmt", deviceName),
            message: OpalL10n.text("app.ble.waking_msg")
        )

        Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.triggeringBleDeviceId == device.id {
                    self.triggeringBleDeviceId = nil
                }
            }

            do {
                let response = try await self.discovery.bleScanner.triggerHotspot(
                    for: device,
                    clientId: self.discovery.trustStore.clientId
                )
                self.handleBleHotspotResponse(response, for: device)
            } catch {
                OpalDeskLog.app.warning("BLE hotspot trigger failed for \(deviceName, privacy: .public): \(error.localizedDescription, privacy: .public)")
                let msg = error.localizedDescription
                self.bleHotspotBanner = BleHotspotBannerState(
                    kind: .error,
                    title: OpalL10n.text("app.ble.failed_title"),
                    message: msg
                )
                self.showToast(msg)
            }
        }
    }

    private func handleBleHotspotResponse(_ response: HotspotCommandResponse, for device: DiscoveredBleDevice) {
        let deviceName = device.trustedDevice.deviceName
        let ssid = response.ssid.trimmingCharacters(in: .whitespacesAndNewlines)
        let gatewayIp = response.gatewayIp.trimmingCharacters(in: .whitespacesAndNewlines)
        let port = response.port ?? device.wifiPort
        guard gatewayIp.isEmpty || port > 0 else {
            showToast(OpalL10n.text("app.manual.invalid_port"))
            return
        }
        let detailMsg = response.message.trimmingCharacters(in: .whitespacesAndNewlines)

        switch response.status {
        case .started, .alreadyActive:
            let title = response.status == .alreadyActive
                ? OpalL10n.format("app.ble.already_on_fmt", deviceName)
                : OpalL10n.format("app.ble.enabled_fmt", deviceName)
            var parts: [String] = []
            if !ssid.isEmpty {
                parts.append(OpalL10n.format("app.ble.ssid_fmt", ssid))
            }
            if !gatewayIp.isEmpty {
                parts.append(OpalL10n.format("app.ble.addr_fmt", gatewayIp, Int(port)))
            }
            parts.append(OpalL10n.text("app.ble.join_hint"))
            let message = parts.joined(separator: " · ")

            bleHotspotBanner = BleHotspotBannerState(
                kind: .success,
                title: title,
                message: message,
                ssid: ssid.isEmpty ? nil : ssid,
                gatewayIp: gatewayIp.isEmpty ? nil : gatewayIp,
                port: port
            )
            showToast(ssid.isEmpty ? title : "\(title)：\(ssid)", durationSeconds: 5.0)
            if !gatewayIp.isEmpty {
                startHotspotAutoConnectProbe(device: device, gatewayIp: gatewayIp, port: port, ssid: ssid)
            }

        case .needsUserToggle:
            let base = OpalL10n.text("app.ble.confirm_default")
            let fullMessage = detailMsg.isEmpty ? base : "\(base)（\(detailMsg)）"
            bleHotspotBanner = BleHotspotBannerState(
                kind: .warning,
                title: OpalL10n.text("app.ble.confirm_title"),
                message: fullMessage,
                ssid: ssid.isEmpty ? nil : ssid,
                gatewayIp: gatewayIp.isEmpty ? nil : gatewayIp,
                port: port
            )
            showToast(OpalL10n.text("app.ble.confirm_toast"), durationSeconds: 5.0)
            if !gatewayIp.isEmpty {
                startHotspotAutoConnectProbe(device: device, gatewayIp: gatewayIp, port: port, ssid: ssid)
            }

        case .unauthorized:
            let msg = detailMsg.isEmpty
                ? OpalL10n.text("app.ble.auth_failed_default")
                : detailMsg
            bleHotspotBanner = BleHotspotBannerState(
                kind: .error,
                title: OpalL10n.text("app.ble.auth_failed_title"),
                message: msg
            )
            showToast(msg)

        case .error:
            let msg = detailMsg.isEmpty
                ? OpalL10n.text("app.ble.start_failed_default")
                : detailMsg
            bleHotspotBanner = BleHotspotBannerState(
                kind: .error,
                title: OpalL10n.text("app.ble.start_failed_title"),
                message: msg
            )
            showToast(msg)
        }
    }

    private func startHotspotAutoConnectProbe(
        device: DiscoveredBleDevice,
        gatewayIp: String,
        port: UInt16,
        ssid: String
    ) {
        bleHotspotProbeTask?.cancel()
        let trusted = device.trustedDevice
        let deadline = Date().addingTimeInterval(20.0)

        bleHotspotProbeTask = Task { @MainActor [weak self] in
            guard let self else { return }
            while !Task.isCancelled && Date() < deadline {
                if self.isAnyChannelConnected {
                    self.bleHotspotBanner = nil
                    return
                }
                do {
                    let probedFp = try await OpalCastSession.probeCertificateFingerprint(host: gatewayIp, port: port)
                    guard !Task.isCancelled else { return }
                    if FingerprintUtil.matches(actualFullHex: trusted.certFingerprint, expected: probedFp) {
                        _ = self.discovery.upsertTrustedDevice(
                            deviceName: trusted.deviceName,
                            model: trusted.model,
                            certFingerprint: trusted.certFingerprint,
                            authToken: trusted.authToken,
                            lastHost: gatewayIp,
                            lastPort: port
                        )
                        let endpoint = OpalCastEndpoint(
                            target: .hostPort(host: gatewayIp, port: port),
                            security: .tlsPinned(expectedFingerprint: trusted.certFingerprint),
                            autoReconnect: true
                        )
                        self.connectBackgroundDevice(trusted, endpoint: endpoint)
                        self.bleHotspotBanner = BleHotspotBannerState(
                            kind: .success,
                            title: OpalL10n.format("app.ble.joined_title_fmt", trusted.deviceName),
                            message: OpalL10n.format("app.ble.joined_msg_fmt", gatewayIp, Int(port)),
                            ssid: ssid.isEmpty ? nil : ssid,
                            gatewayIp: gatewayIp,
                            port: port
                        )
                        self.showToast(OpalL10n.format("app.ble.joined_toast_fmt", trusted.deviceName))
                        return
                    }
                } catch {
                    // Expected while Mac has not yet joined the phone hotspot Wi-Fi.
                }
                guard await sleepCancellable(nanoseconds: 1_500_000_000) else { return }
            }

            guard !Task.isCancelled, !self.isAnyChannelConnected else { return }
            let ssidHint = ssid.isEmpty ? OpalL10n.text("app.ble.ssid_generic") : OpalL10n.format("app.ble.ssid_named_fmt", ssid)
            self.bleHotspotBanner = BleHotspotBannerState(
                kind: .info,
                title: OpalL10n.format("app.ble.timeout_title_fmt", ssidHint),
                message: OpalL10n.format("app.ble.timeout_msg_fmt", ssidHint),
                ssid: ssid.isEmpty ? nil : ssid,
                gatewayIp: gatewayIp,
                port: port
            )
        }
    }
}
