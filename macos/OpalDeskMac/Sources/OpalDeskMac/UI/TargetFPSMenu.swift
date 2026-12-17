import OpalDeskCore
import SwiftUI

/// Commit only a complete value, so typing "175" never sends three encoder restarts.
struct TargetFPSMenu: View {
    let value: Int
    let apply: (Int) -> Void
    @State private var editing = false
    @State private var draft = ""
    @FocusState private var focused: Bool

    private func label(_ fps: Int) -> String {
        fps == DisplayPresets.automaticFPS ? OpalL10n.text("common.auto") : "\(fps) FPS"
    }

    private func commit() {
        guard let fps = DisplayPresets.customFPS(draft) else { return }
        editing = false
        apply(fps)
    }

    var body: some View {
        Menu {
            ForEach(DisplayPresets.fpsOptions, id: \.self) { fps in
                Button { apply(fps) } label: {
                    if fps == value { Label(label(fps), systemImage: "checkmark") }
                    else { Text(label(fps)) }
                }
            }
            Divider()
            Button {
                draft = DisplayPresets.fpsOptions.contains(value) ? "" : String(value)
                editing = true
            } label: {
                Label(OpalL10n.text("settings.fps.custom"), systemImage: "slider.horizontal.3")
            }
        } label: {
            Text(label(value)).monospacedDigit()
        }
        .frame(width: 115)
        .accessibilityLabel(OpalL10n.text("settings.fps.label"))
        .accessibilityValue(label(value))
        .popover(isPresented: $editing) {
            VStack(alignment: .leading, spacing: 10) {
                Text(OpalL10n.text("settings.fps.custom")).font(.headline)
                let range = DisplayPresets.fpsRange
                TextField("\(range.lowerBound)–\(range.upperBound) FPS", text: $draft)
                    .textFieldStyle(.roundedBorder)
                    .accessibilityLabel(OpalL10n.text("settings.fps.label"))
                    .focused($focused)
                    .onSubmit(commit)
                if !draft.isEmpty && DisplayPresets.customFPS(draft) == nil {
                    Text(OpalL10n.text("settings.fps.invalid")).font(.caption).foregroundStyle(.red)
                }
                HStack {
                    Spacer()
                    Button(OpalL10n.text("common.cancel")) { editing = false }.keyboardShortcut(.cancelAction)
                    Button(OpalL10n.text("common.done"), action: commit)
                        .keyboardShortcut(.defaultAction)
                        .disabled(DisplayPresets.customFPS(draft) == nil)
                }
            }
            .padding(16)
            .frame(width: 240)
            .onAppear { focused = true }
        }
    }
}
