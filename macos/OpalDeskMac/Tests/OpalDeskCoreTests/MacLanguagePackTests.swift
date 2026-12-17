import CryptoKit
import XCTest
@testable import OpalDeskCore

final class MacLanguagePackTests: XCTestCase {
    override func tearDown() {
        MacLanguagePacks.update(priorities: nil, traditionalChinese: false)
        super.tearDown()
    }

    func testSampleVerifiesAndOnlyOverridesApprovedPlainStrings() {
        XCTAssertTrue(MacLanguagePacks.sampleAvailable)
        MacLanguagePacks.update(priorities: ["zh-Hant", "en", "zh-Hans"], traditionalChinese: true)
        XCTAssertEqual(OpalL10n.text("lang.title"), "語言優先順序")
        XCTAssertEqual(MacLanguagePacks.priorityCount(3), "已選擇 3 種語言")
        XCTAssertEqual(OpalL10n.text("menu.quit_opaldesk"), "Quit OpalCast")
        XCTAssertEqual(OpalL10n.text("lang.title", language: .en), "Language")
    }

    func testRemoveSampleWithoutDestroyingConfiguredOrder() {
        let order = ["zh-TW", "fr-FR", "zh-Hans"]
        MacLanguagePacks.update(priorities: order, traditionalChinese: true)
        XCTAssertEqual(OpalL10n.text("lang.title"), "語言優先順序")
        XCTAssertEqual(MacLanguagePacks.priorityCount(3), "已選擇 3 種語言")
        XCTAssertEqual(OpalL10n.text("menu.quit_opaldesk"), "退出 OpalCast")
        MacLanguagePacks.update(priorities: order, traditionalChinese: false)
        XCTAssertEqual(OpalL10n.text("lang.title"), "语言")
        MacLanguagePacks.update(priorities: order, traditionalChinese: true)
        XCTAssertEqual(OpalL10n.text("lang.title"), "語言優先順序")
        XCTAssertEqual(MacLanguagePacks.priorityCount(3), "已選擇 3 種語言")
    }

    func testRejectsUnconfiguredImportAndUnsafePlaceholders() {
        XCTAssertFalse(MacLanguagePacks.acceptsReviewedImports)
        XCTAssertNil(MacLanguagePacks.inspectReviewed(Data()))
        XCTAssertFalse(MacLanguageMessage.plain("Unknown {wrong}").isValid(names: ["count"]))
        XCTAssertFalse(MacLanguageMessage.plain("%@").isValid(names: []))
        XCTAssertFalse(MacLanguageMessage.plural(selector: "count", forms: ["one": "{count}"])
            .isValid(names: ["count"]))
        let plural = MacLanguageMessage.plural(selector: "count", forms: ["one": "{count} item", "other": "{count} items"])
        XCTAssertEqual(plural.render(locale: "en", count: 1), "1 item")
        XCTAssertEqual(plural.render(locale: "en", count: 2), "2 items")
    }

    func testReviewedSignatureAcceptsOrdinaryMenuAndRejectsSecurityKey() throws {
        let key = P256.Signing.PrivateKey()
        func inspect(_ name: String) throws -> MacLanguagePacks.ReviewedMetadata? {
            let payload = try JSONSerialization.data(withJSONObject: [
                "schemaVersion": 1, "id": "test.lang.ja", "type": "language", "versionCode": 1,
                "targets": ["mac"], "content": ["locale": "ja", "messages": [name: "戻る"]],
            ])
            let signature = try key.signature(for: Data("OpalDeskResourcePack/1\n".utf8) + payload)
            let envelope = try JSONSerialization.data(withJSONObject: [
                "schemaVersion": 1, "keyId": "test", "payload": payload.base64EncodedString(),
                "signature": signature.rawRepresentation.base64EncodedString(),
            ])
            let digest = SHA256.hash(data: envelope).map { String(format: "%02x", $0) }.joined()
            let pin = MacLanguagePacks.Pin(keyId: "test", publicKey: key.publicKey.derRepresentation, sha256: digest)
            return MacLanguagePacks.inspectReviewed(envelope, trustedPins: [pin])
        }
        XCTAssertEqual(try inspect("mac.menu.back")?.locale, "ja")
        XCTAssertNil(try inspect("mac.menu.install_apk_ellipsis"))
        XCTAssertNil(try inspect("mac.never_exported"))
        XCTAssertEqual(try inspect("mac.cast.edge.menu_title")?.locale, "ja")
        for action in ["cast.edge.menu_close_standalone", "cast.edge.show_fullscreen_exits",
                       "cast.edge.exit_local_fullscreen", "display.exit_fullscreen", "menu.exit_fullscreen",
                       "display.mic.on_help", "display.cam.on_help", "call.action.answer_help",
                       "hub.device.share_receive", "menu.start_recording"] {
            XCTAssertNil(try inspect("mac." + action), action)
        }
    }

    func testNormalizedPriorityClampsAndRejectsMalformedTags() {
        XCTAssertEqual(MacLanguagePacks.normalized(["zh-Hant", "zh_hant", "?", "ja", "en", "fr"]),
                       ["zh-Hant", "ja", "en"])
        XCTAssertTrue(MacLanguagePacks.traditional("zh-HK"))
        XCTAssertFalse(MacLanguagePacks.traditional("zh-Hans-HK"))
    }
}
