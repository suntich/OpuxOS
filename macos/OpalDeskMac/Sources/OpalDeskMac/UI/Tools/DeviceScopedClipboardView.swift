import AppKit
import OpalDeskCore
import SwiftUI

/// Clipboard controls reuse one authenticated fingerprint + generation, even
/// across the async image conversion and the modal remote-link confirmation.
struct DeviceScopedClipboardView: View {
    let model: AppModel
    let name: String
    let manager: CompanionConnectionManager
    let snapshot: CompanionConnectionManager.ScopedNotificationSnapshot
    let onFailure: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: OpalSpacing.md) {
            HStack {
                Label(name, systemImage: "clipboard").font(.headline).lineLimit(1)
                Spacer(minLength: OpalSpacing.xs)
                OpalGlassIconButton(systemName: "arrow.clockwise", tint: OpalFluidPalette.brandBlue,
                                    size: OpalControlSize.iconButtonCompact, iconSize: 12,
                                    helpText: OpalL10n.text("hub.device.clipboard_refresh")) {
                    if !manager.refreshScopedClipboard(fingerprint: snapshot.fingerprint, generation: snapshot.generation) {
                        onFailure()
                    }
                }
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 160), alignment: .leading)], alignment: .leading) {
                Button(OpalL10n.text("hub.device.clipboard_receive"), action: receiveText)
                    .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .small, isPill: true))
                Button(OpalL10n.text("hub.device.clipboard_send"), action: sendText)
                    .buttonStyle(OpalLiquidButtonStyle(variant: .prominent, size: .small, isPill: true))
                Menu(OpalL10n.text("hub.device.clipboard_image")) {
                    Button(OpalL10n.text("hub.device.clipboard_receive_image"), action: receiveImage)
                    Button(OpalL10n.text("hub.device.clipboard_send_image"), action: sendImage)
                }
                .menuStyle(.borderlessButton)
                Button(OpalL10n.text("hub.device.share_open_on_host"), action: confirmOpenLink)
                    .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .small, isPill: true))
                Button(OpalL10n.text(model.backgroundClipboardFingerprint == snapshot.fingerprint
                    ? "hub.device.clipboard_auto_off" : "hub.device.clipboard_auto_on")) {
                    model.toggleBackgroundClipboard(snapshot.fingerprint, generation: snapshot.generation)
                }
                .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .small, isPill: true))
                .disabled(model.isAuthenticated || model.isCastTransitionInProgress || !model.popoutManager.controllers.isEmpty)
            }
        }
        .padding(OpalSpacing.md)
        .opalGlassSurface(.card, cornerRadius: OpalRadius.tile)
    }

    private func receiveText() {
        guard let value = manager.scopedClipboardText(fingerprint: snapshot.fingerprint, generation: snapshot.generation) else {
            onFailure(); return
        }
        model.clipboardSync.writeLocalTextSuppressingSync(value)
    }

    private func sendText() {
        guard let value = NSPasteboard.general.string(forType: .string),
              manager.sendScopedClipboardText(value, fingerprint: snapshot.fingerprint, generation: snapshot.generation) else {
            onFailure(); return
        }
    }

    private func receiveImage() {
        guard let data = manager.scopedClipboardImage(fingerprint: snapshot.fingerprint, generation: snapshot.generation),
              model.clipboardSync.writeLocalPNGSuppressingSync(data) else {
            onFailure(); return
        }
    }

    private func sendImage() {
        let board = NSPasteboard.general
        let fromPNG = board.data(forType: .png)
        guard let raw = fromPNG ?? board.data(forType: .tiff) else { onFailure(); return }
        let tiff = fromPNG == nil
        Task { @MainActor in
            let png = await Task.detached(priority: .utility) {
                ClipboardSyncManager.normalizePNGData(raw, isTIFF: tiff)
            }.value
            guard model.preferences.clipboardSyncEnabled, let png,
                  manager.sendScopedClipboardImage(png, fingerprint: snapshot.fingerprint, generation: snapshot.generation) else {
                onFailure(); return
            }
        }
    }

    private func confirmOpenLink() {
        guard let raw = NSPasteboard.general.string(forType: .string),
              let url = HostFileInvitation.validatedWebLink(raw) else { onFailure(); return }
        let panel = NSAlert()
        panel.messageText = name
        panel.informativeText = url.absoluteString
        panel.addButton(withTitle: OpalL10n.text("hub.device.share_open_link"))
        panel.addButton(withTitle: OpalL10n.text("common.cancel"))
        if panel.runModal() == .alertFirstButtonReturn,
           !manager.openScopedWebLink(raw, fingerprint: snapshot.fingerprint, generation: snapshot.generation) {
            onFailure()
        }
    }
}
