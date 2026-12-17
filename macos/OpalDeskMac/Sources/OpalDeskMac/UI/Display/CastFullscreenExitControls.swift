import OpalDeskCore
import SwiftUI

struct CastFullscreenExits: Equatable {
    let local: Bool
    let remote: Bool

    var isEmpty: Bool { !local && !remote }
}

/// Fullscreen recovery is independent of the optional toolbar. Only this small handle
/// or the revealed buttons take pointer input; the rest of the canvas stays live.
struct CastFullscreenExitControls: View {
    private enum Layout {
        static let revealSeconds: Duration = .seconds(2.4)
        static let handleWidth: CGFloat = 34
        static let handleHeight: CGFloat = 5
        static let hitHeight = OpalControlSize.iconButtonCompact
    }

    let exits: CastFullscreenExits
    let topPadding: CGFloat
    let exitLocal: () -> Void
    let exitRemote: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var expanded = true
    @State private var hovering = false
    @State private var hideGeneration = 0
    private enum Exit { case local, remote }
    @FocusState private var focusedExit: Exit?

    var body: some View {
        if !exits.isEmpty {
            controls
                .padding(.top, topPadding)
                .padding(.trailing, OpalSpacing.md)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                .onAppear { reveal() }
                .onChange(of: exits) { _, _ in reveal() }
                .onChange(of: focusedExit) { _, _ in hideGeneration &+= 1 }
                .task(id: hideGeneration) {
                    guard !hovering && focusedExit == nil else { return }
                    do { try await Task.sleep(for: Layout.revealSeconds) } catch { return }
                    guard !hovering && focusedExit == nil else { return }
                    withAnimation(OpalMotion.animation(OpalMotion.quick, reduceMotion: reduceMotion)) {
                        expanded = false
                    }
                }
        }
    }

    @ViewBuilder
    private var controls: some View {
        if expanded {
            HStack(spacing: OpalSpacing.xxs) {
                if exits.remote {
                    exitButton(.remote, "display.exit_fullscreen", icon: "pip.exit", run: exitRemote)
                }
                if exits.local {
                    exitButton(.local, "cast.edge.exit_local_fullscreen",
                               icon: "arrow.down.right.and.arrow.up.left", run: exitLocal)
                }
            }
            .padding(OpalSpacing.xxs)
            .opalFloatingGlassCapsule()
            .onHover { updateHover($0) }
        } else {
            Button(action: reveal) {
                Capsule()
                    .fill(.white.opacity(0.76))
                    .frame(width: Layout.handleWidth / 2, height: Layout.handleHeight)
                    .frame(width: Layout.handleWidth, height: Layout.hitHeight)
                    .opalFloatingGlassCapsule()
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .help(OpalL10n.text("cast.edge.show_fullscreen_exits"))
            .accessibilityLabel(OpalL10n.text("cast.edge.show_fullscreen_exits"))
            .accessibilityIdentifier("cast.fullscreen.exits.reveal")
            .onHover { if $0 { reveal() } }
        }
    }

    private func exitButton(_ exit: Exit, _ key: String, icon: String, run: @escaping () -> Void) -> some View {
        Button(action: run) {
            Label(OpalL10n.text(key), systemImage: icon)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, OpalSpacing.sm)
                .frame(minHeight: Layout.hitHeight)
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .opalInteractiveHover(cornerRadius: OpalRadius.control, lift: false)
        .focused($focusedExit, equals: exit)
        .accessibilityIdentifier(exit == .local ? "cast.fullscreen.exit.local" : "cast.fullscreen.exit.remote")
    }

    private func updateHover(_ pointing: Bool) {
        hovering = pointing
        hideGeneration &+= 1
    }

    private func reveal() {
        withAnimation(OpalMotion.animation(OpalMotion.quick, reduceMotion: reduceMotion)) {
            expanded = true
        }
        hideGeneration &+= 1
    }
}
