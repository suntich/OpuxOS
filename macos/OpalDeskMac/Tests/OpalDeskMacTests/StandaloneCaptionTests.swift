import AppKit
import OpalDeskCore
import Testing
@testable import OpalDeskMac

@MainActor
struct StandaloneCaptionTests {
    private func makePopout(width: CGFloat = 420) -> (PopoutAppController, NSWindow) {
        _ = NSApplication.shared
        let endpoint = OpalCastEndpoint(target: .hostPort(host: "127.0.0.1", port: 1),
                                        security: .wiredLocalhostPlaintext, autoReconnect: false)
        let context = PopoutConnectionContext(endpoint: endpoint, transportHint: .usb, clientId: "caption-test",
            authToken: "", preferredCodec: .hevc, targetFPS: 30, bitrateKbps: 3000, mapCommandToCtrl: false, audioEnabled: false)
        let store = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let controller = PopoutAppController(appPackage: "test.popout", appActivity: "", appLabel: "QQ · 长标题测试",
            deviceKey: "sample", deviceName: "Local", connectionContext: context, trustStore: TrustStore(storageURL: store))
        let window = PopoutWindowManager().makePopoutWindow(for: controller, initialSize: CGSize(width: width, height: 510),
                                                           cascadeIndex: 0, onFilesDropped: { _ in })
        controller.hostWindow = window
        controller.castEdgeDock.attach(to: window)
        return (controller, window)
    }

    @Test func nativeTitlebarRemainsOutsideVideoAtNarrowAndWideSizes() throws {
        for width: CGFloat in [320, 420, 800] {
            let (controller, window) = makePopout(width: width)
            defer { window.close() }
            let content = try #require(window.contentView)
            window.alphaValue = 0
            window.orderBack(nil)
            window.displayIfNeeded()
            content.superview?.layoutSubtreeIfNeeded()
            #expect(window.title == controller.appLabel)
            #expect(!window.styleMask.contains(.fullSizeContentView))
            #expect(content.bounds.size == CGSize(width: width, height: 510))
            let items = window.titlebarAccessoryViewControllers
            #expect(items.count == 2)
            let title = try #require(items.first?.view)
            let actions = try #require(items.last?.view)
            let caption = title.convert(title.bounds, to: nil)
            let controls = actions.convert(actions.bounds, to: nil)
            #expect(caption.minY >= content.bounds.height)
            #expect(controls.minY >= content.bounds.height)
            #expect(controls.minX - caption.maxX >= 20)
            for type: NSWindow.ButtonType in [.closeButton, .miniaturizeButton, .zoomButton] {
                let button = try #require(window.standardWindowButton(type))
                #expect(!button.isHidden)
                #expect(button.convert(button.bounds, to: nil).maxX <= caption.minX)
            }
            // Click the visible pin through AppKit, not through the controller.
            let target = CGPoint(x: controls.minX + 44, y: controls.midY)
            for kind: NSEvent.EventType in [.leftMouseDown, .leftMouseUp] {
                let event = try #require(NSEvent.mouseEvent(with: kind, location: target, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
                    windowNumber: window.windowNumber, context: nil, eventNumber: 1, clickCount: 1, pressure: 1))
                window.sendEvent(event)
            }
            #expect(controller.isPinnedOnTop)
            #expect(window.level == .floating)
            #expect(content.bounds.size == CGSize(width: width, height: 510))
        }
    }

    @Test func edgePreviewRestoresExactlyTheSameNativeChromeAndVideo() throws {
        let (controller, window) = makePopout()
        defer { window.close() }
        let content = try #require(window.contentView)
        let frame = window.frame
        let size = content.bounds.size
        let dock = controller.castEdgeDock
        dock.dockNearest(aspect: 0.6, reduceMotion: true, onWillPreview: controller.cancelCanvasResizeForPreview)
        #expect(dock.isPreview && dock.suppressesCanvasResize)
        #expect(window.titlebarAccessoryViewControllers.allSatisfy { $0.isHidden })
        #expect(window.styleMask.contains(.fullSizeContentView))
        #expect(window.standardWindowButton(.closeButton)?.isHidden == true)
        dock.restore(reduceMotion: true)
        #expect(window.contentView === content)
        #expect(!window.styleMask.contains(.fullSizeContentView))
        #expect(window.titlebarAccessoryViewControllers.allSatisfy { !$0.isHidden })
        #expect(window.standardWindowButton(.closeButton)?.isHidden == false)
        #expect(frame == window.frame)
        #expect(size == content.bounds.size)
    }
}
