import SwiftUI
import OpalDeskCore

struct DeviceFileTargetPicker: View {
    @Bindable var model: AppModel
    @Environment(\.openWindow) private var openWindow
    var allowSelection: Bool = true

    var body: some View {
        let presence = model.devicePresence
        HStack(spacing: 8) {
            Image(systemName: "iphone")
                .foregroundStyle(.secondary)
            Picker(OpalL10n.text("files.device.target"), selection: Binding(
                get: { model.fileDeviceFingerprint ?? "" },
                set: { model.selectFileDevice($0) }
            )) {
                Text(OpalL10n.text("files.device.choose")).tag("")
                ForEach(model.fileDeviceChoices) { device in
                    let status = presence.row(for: device.id)?.label() ?? OpalL10n.text("files.device.offline")
                    Text(device.name + " · " + status + " · " + String(device.id.prefix(8))).tag(device.id)
                }
                if let selected = model.fileDeviceFingerprint,
                   !model.fileDeviceChoices.contains(where: { $0.id == selected }) {
                    Text(model.fileDeviceName).tag(selected)
                }
            }
            .labelsHidden()
            .frame(minWidth: 140, idealWidth: 190, maxWidth: 230)
            .disabled(!allowSelection || !model.canSwitchFileDevice)
            Circle().fill(model.isFileDeviceConnected ? Color.green : Color.secondary)
                .frame(width: 7, height: 7)
            Text(model.fileConnectionLabel(model.fileDeviceFingerprint, connected: model.isFileDeviceConnected))
                .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                .fixedSize()
            if !model.isFileDeviceConnected, let selected = model.fileDeviceFingerprint {
                Button {
                    model.selectFileDevice(selected)
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .buttonStyle(.borderless)
                .help(OpalL10n.text("files.device.reconnect"))
                .disabled(model.apkInstallState.isInProgress)
            }
            if let selected = model.fileDeviceFingerprint {
                Button {
                    openWindow(id: "device-files", value: selected)
                } label: {
                    Image(systemName: "macwindow.badge.plus")
                }
                .buttonStyle(.borderless)
                .help("Open independent device window")
            }
        }
        .controlSize(.small)
    }
}
