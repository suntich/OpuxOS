import OpalDeskCore
import SwiftUI

/// Appearance and per-app preferences for the independent window menu.
struct PopoutAppearanceMenuItems: View {
    let controller: PopoutAppController

    var body: some View {
        Menu(OpalL10n.text("popout.menu.aspect_section")) {
            ForEach(PopoutAspectPreset.allCases) { preset in
                Button {
                    controller.applyAspectPreset(preset)
                } label: {
                    HStack {
                        Label(preset.title, systemImage: preset.systemImage)
                        if controller.activePreset == preset { Image(systemName: "checkmark") }
                    }
                }
            }
        }
        dpiMenu
        Menu(OpalL10n.text("popout.opacity_a11y")) {
            ForEach(opacitySteps, id: \.self) { percent in
                Button {
                    controller.setWindowOpacity(Double(percent) / 100)
                } label: {
                    HStack {
                        Text("\(percent)%")
                        if Int((controller.windowOpacity * 100).rounded()) == percent { Image(systemName: "checkmark") }
                    }
                }
            }
        }
        Button {
            controller.setCompatibilityResolution(!controller.isCompatibilityResolution)
        } label: {
            HStack {
                Text(OpalL10n.text("popout.menu.compat_res"))
                if controller.isCompatibilityResolution { Image(systemName: "checkmark") }
            }
        }
        Button {
            controller.toggleFavorite()
        } label: {
            Label(
                controller.isFavorite ? OpalL10n.text("popout.menu.pinned_fav") : OpalL10n.text("popout.menu.pin_fav"),
                systemImage: controller.isFavorite ? "star.fill" : "star"
            )
        }
        Divider()
        Button(OpalL10n.text("popout.menu.reload_window"), systemImage: "arrow.clockwise") {
            controller.retryStart()
        }
        Button(OpalL10n.text("popout.menu.refresh_idr"), systemImage: "arrow.triangle.2.circlepath") {
            controller.requestIDR()
        }
    }

    private var opacitySteps: [Int] {
        let range = DisplayPresets.popoutOpacityRange
        return Array(stride(from: Int(range.upperBound * 100), through: Int(range.lowerBound * 100), by: -5))
    }

    private var dpiMenu: some View {
        Menu(OpalL10n.text("popout.menu.custom_dpi")) {
            dpiOption(nil)
            Divider()
            ForEach(PopoutAppController.customDpiOptions, id: \.self) { dpiOption($0) }
        }
    }

    private func dpiOption(_ dpi: Int?) -> some View {
        let title = dpi.map { "\($0) DPI" } ?? OpalL10n.text("common.auto")
        return Button {
            controller.setCustomDpi(dpi)
        } label: {
            HStack {
                Text(title)
                if controller.customDpi == dpi { Image(systemName: "checkmark") }
            }
        }
    }
}
