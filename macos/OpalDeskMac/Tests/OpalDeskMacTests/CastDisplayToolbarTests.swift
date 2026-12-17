import AppKit
import OpalDeskCore
import SwiftUI
import Testing
@testable import OpalDeskMac

@MainActor
struct CastDisplayToolbarTests {
    @Test func normalWindowClampsIdentityAndDoesNotScaleToolbarWithCanvas() {
        for canvasWidth: CGFloat in [390, 820, 1360, 2048] {
            let fit = CastDisplayToolbarFit(
                availableWidth: controlsWidth(in: canvasWidth), authenticated: true,
                hasWorkspace: true, hasRemoteFullscreen: true
            )
            #expect(fit.showsBack)
            #expect(fit.deviceWidth == CastDisplayToolbarFit.deviceWidthLimit)
        }
    }

    @Test func smallWindowUsesGlyphAndMovesBackToOverflowBeforeEssentialControls() {
        let compact = CastDisplayToolbarFit(
            availableWidth: controlsWidth(in: 288), authenticated: true,
            hasWorkspace: true, hasRemoteFullscreen: true
        )
        #expect(compact.showsBack)
        #expect((CastToolbarLayout.controlSize..<CastDisplayToolbarFit.minimumNameWidth).contains(compact.deviceWidth))
        let minimum = CastDisplayToolbarFit(
            availableWidth: controlsWidth(in: 222), authenticated: true,
            hasWorkspace: true, hasRemoteFullscreen: true
        )
        #expect(!minimum.showsBack)
        #expect(minimum.deviceWidth == 0)
    }

    @Test func connectingNeverOffersRemoteBack() {
        let fit = CastDisplayToolbarFit(
            availableWidth: controlsWidth(in: 820), authenticated: false,
            hasWorkspace: false, hasRemoteFullscreen: false
        )
        #expect(!fit.showsBack)
    }

    @Test func nativeMenuRetainsToolbarWhileTrackingButDoesNotRevealAnExplicitlyCollapsedBar() {
        let toolbar = HoverToolbarController()
        toolbar.handleMenuTrackingChanged(true)
        toolbar.handleCanvasInteract()
        #expect(toolbar.isVisible(forceVisible: false))
        toolbar.handleMenuTrackingChanged(false)
        toolbar.collapse()
        toolbar.handleMenuTrackingChanged(true)
        #expect(!toolbar.isMenuTracking)
        #expect(!toolbar.isVisible(forceVisible: false))
    }

    @Test func moreButtonFitsPointerTargetInNativeLayout() {
        let more = NSHostingView(rootView: CastToolbarMoreMenu {
            Button("A sample command") {}
        })
        #expect(more.fittingSize == CGSize(width: CastToolbarLayout.controlSize, height: CastToolbarLayout.controlSize))
    }

    @Test func overflowStringsResolveInEnglishAndSimplifiedChinese() {
        let keys = ["more", "device", "display", "capture", "screenshot", "connected", "connecting"]
        for key in keys.map({ "cast.edge.toolbar_" + $0 }) {
            #expect(OpalL10n.text(key, language: .en) != key)
            #expect(OpalL10n.text(key, language: .zhHans) != key)
            #expect(OpalL10n.text(key, language: .zhHans) != OpalL10n.text(key, language: .en))
        }
    }

    private func controlsWidth(in canvasWidth: CGFloat) -> CGFloat {
        CastToolbarLayout.controlsWidth(in: canvasWidth - 2 * CastToolbarLayout.edgeMargin, canCollapse: true)
    }
}
