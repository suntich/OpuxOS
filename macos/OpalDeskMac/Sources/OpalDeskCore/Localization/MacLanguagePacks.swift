import CryptoKit
import Foundation
import os

public enum MacLanguagePacks {
    private struct Envelope: Decodable {
        let schemaVersion: Int
        let keyId: String
        let payload: Data
        let signature: Data
    }

    private struct Pack: Decodable, Sendable {
        struct Content: Decodable, Sendable {
            let locale: String
            let messages: [String: MacLanguageMessage]
        }
        let schemaVersion: Int
        let id: String
        let type: String
        let versionCode: Int
        let targets: [String]
        let content: Content
    }

    struct Pin: Decodable {
        let keyId: String
        let publicKey: Data
        let sha256: String
    }

    private struct State: Sendable {
        var priorities: [String]?
        var traditionalChinese = false
        var reviewed: Pack?
    }

    private static let state = OSAllocatedUnfairLock(initialState: State())
    private static let sample = loadSample()

    public static var sampleAvailable: Bool { sample != nil }

    public static func update(priorities: [String]?, traditionalChinese: Bool, reviewed: Data? = nil) {
        let verified = reviewed.flatMap { reviewedPack($0, pins: reviewedPins) }
        state.withLock {
            $0 = State(priorities: priorities.map(normalized), traditionalChinese: traditionalChinese, reviewed: verified)
        }
    }

    public static var acceptsReviewedImports: Bool { !reviewedPins.isEmpty }

    public struct ReviewedMetadata: Equatable, Sendable {
        public let id: String
        public let locale: String
        public let version: Int
    }

    public static func inspectReviewed(_ bytes: Data) -> ReviewedMetadata? {
        inspectReviewed(bytes, trustedPins: reviewedPins)
    }

    static func inspectReviewed(_ bytes: Data, trustedPins: [Pin]) -> ReviewedMetadata? {
        guard let pack = reviewedPack(bytes, pins: trustedPins) else { return nil }
        return ReviewedMetadata(id: pack.id, locale: pack.content.locale, version: pack.versionCode)
    }

    public static func normalized(_ tags: [String]) -> [String] {
        var result = [String]()
        for raw in tags {
            let tag = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "_", with: "-")
            guard tag.range(of: #"^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$"#, options: .regularExpression) != nil,
                  tag.count <= 60 else { continue }
            let normalized = Locale(identifier: tag).identifier.replacingOccurrences(of: "_", with: "-")
            if !result.contains(where: { $0.caseInsensitiveCompare(normalized) == .orderedSame }) {
                result.append(normalized)
            }
            if result.count == 3 { break }
        }
        return result
    }

    static func traditional(_ tag: String) -> Bool {
        let parts = tag.lowercased().split(separator: "-")
        guard parts.first == "zh", !parts.contains("hans") else { return false }
        return parts.contains("hant") || parts.contains { ["tw", "hk", "mo"].contains($0) }
    }

    static func builtin(for tag: String) -> ResolvedLanguage? {
        switch tag.lowercased().split(separator: "-").first {
        case "zh": return traditional(tag) ? nil : .zhHans
        case "en": return .en
        default: return nil
        }
    }

    public static var displayLocale: Locale? {
        let current = state.withLock { $0 }
        return candidates(current)?.first(where: {
            builtin(for: $0) != nil || localizedPack($0, current) != nil
        }).map { Locale(identifier: $0) }
    }

    static func text(_ key: String, builtinText: (ResolvedLanguage) -> String?) -> String? {
        let current = state.withLock { $0 }
        guard let ordered = candidates(current) else { return nil }
        for tag in ordered {
            if let word = localizedPack(tag, current)?.content.messages["mac." + key]?.render(locale: tag) {
                return word
            }
            if let locale = builtin(for: tag), let word = builtinText(locale) { return word }
        }
        let primary = ordered.first ?? ""
        return (primary.lowercased().hasPrefix("zh") ? builtinText(.zhHans) : nil) ?? builtinText(.en)
    }

    public static func priorityCount(_ count: Int) -> String {
        let current = state.withLock { $0 }
        for tag in candidates(current) ?? [] {
            if let rendered = localizedPack(tag, current)?.content.messages["mac.lang.priority_count"]?.render(locale: tag, count: count) {
                return rendered
            }
            if let builtin = builtin(for: tag) {
                return countLabel(count, builtin)
            }
        }
        return countLabel(count, OpalL10n.resolveLanguage(preference: OpalL10n.currentPreference))
    }

    private static func countLabel(_ count: Int, _ language: ResolvedLanguage) -> String {
        let formatted = count.formatted(.number.locale(language.locale))
        if language == .zhHans { return "已选择 " + formatted + " 种语言" }
        return formatted + (count == 1 ? " language selected" : " languages selected")
    }

    private static func candidates(_ current: State) -> [String]? {
        current.priorities.map { $0.isEmpty ? normalized(Locale.preferredLanguages) : $0 }
    }

    private static func localizedPack(_ tag: String, _ current: State) -> Pack? {
        if let reviewed = current.reviewed {
            let exact = tag.caseInsensitiveCompare(reviewed.content.locale) == .orderedSame
            let variants = tag.lowercased().split(separator: "-")
            let base = variants.first.map(String.init)
            let languageScript = variants.count > 1 && variants[1].count == 4
                ? variants.prefix(2).joined(separator: "-") : nil
            let compatible = (languageScript ?? base) == reviewed.content.locale.lowercased()
            if exact || compatible || (reviewed.content.locale == "zh-Hant" && traditional(tag)) { return reviewed }
        }
        return traditional(tag) && current.traditionalChinese ? sample : nil
    }

    private static let reviewedPins: [Pin] = {
        guard let url = OpalL10n.resourceBundle.url(forResource: "MacReviewedLanguagePins", withExtension: "json"),
              let bytes = try? Data(contentsOf: url), bytes.count <= 16_384,
              let pins = try? JSONDecoder().decode([Pin].self, from: bytes), pins.count <= 24
        else { return [] }
        return pins
    }()

    private static func reviewedPack(_ bytes: Data, pins: [Pin]) -> Pack? {
        guard bytes.count <= 524_288, !pins.isEmpty else { return nil }
        let digest = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        guard let pin = pins.first(where: { $0.sha256 == digest }),
              let pack = verifiedPack(bytes, pin, digest: digest), pack.id != sample?.id,
              pack.versionCode > 0 && pack.versionCode <= 999_999_999,
              pack.id.range(of: #"^[a-z][a-z0-9.-]{2,79}$"#, options: .regularExpression) != nil,
              normalized([pack.content.locale]) == [pack.content.locale],
              builtin(for: pack.content.locale) == nil
        else { return nil }
        return pack
    }

    private static func loadSample() -> Pack? {
        let bundle = OpalL10n.resourceBundle
        guard let packURL = bundle.url(forResource: "MacTraditional", withExtension: "opalpack"),
              let pinURL = bundle.url(forResource: "MacTraditionalPin", withExtension: "json"),
              let bytes = try? Data(contentsOf: packURL), bytes.count <= 524_288,
              let pinData = try? Data(contentsOf: pinURL),
              let pin = try? JSONDecoder().decode(Pin.self, from: pinData),
              let pack = verifiedPack(bytes, pin),
              pack.id == "opaldesk.sample.zh-hant-mac", pack.versionCode == 1,
              pack.content.locale == "zh-Hant"
        else { return nil }
        return pack
    }

    private static func verifiedPack(_ bytes: Data, _ pin: Pin, digest: String? = nil) -> Pack? {
        let checksum = digest ?? SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
        guard checksum == pin.sha256,
              let envelope = try? JSONDecoder().decode(Envelope.self, from: bytes),
              envelope.schemaVersion == 1, envelope.keyId == pin.keyId,
              envelope.payload.count <= 368_640, envelope.signature.count == 64,
              let publicKey = try? P256.Signing.PublicKey(derRepresentation: pin.publicKey),
              let signature = try? P256.Signing.ECDSASignature(rawRepresentation: envelope.signature),
              publicKey.isValidSignature(signature, for: Data("OpalDeskResourcePack/1\n".utf8) + envelope.payload),
              let pack = try? JSONDecoder().decode(Pack.self, from: envelope.payload),
              pack.schemaVersion == 1, pack.type == "language", pack.targets.contains("mac"),
              pack.content.messages.allSatisfy({ key, message in
                  if !key.hasPrefix("mac.") { return true }
                  guard let spec = translationKeys[key] else { return false }
                  return message.isValid(names: Set(spec.keys))
              })
        else { return nil }
        return pack
    }

    static let translationKeys: [String: [String: String]] = {
        guard let url = OpalL10n.resourceBundle.url(forResource: "MacTranslationKeys", withExtension: "json"),
              let bytes = try? Data(contentsOf: url),
              let result = try? JSONDecoder().decode([String: [String: String]].self, from: bytes)
        else { return [:] }
        return result
    }()

    static func formatted(_ key: String, args: [CVarArg], trusted: (ResolvedLanguage) -> String?) -> String? {
        let current = state.withLock { $0 }
        let fullKey = "mac." + key
        guard let spec = translationKeys[fullKey], args.count == spec.count, let ordered = candidates(current)
        else { return nil }
        var values: [String: MacMessageArgument] = [:]
        for (idx, argument) in args.enumerated() {
            let label = "arg" + String(idx + 1)
            switch spec[label] {
            case "string":
                guard let value = argument as? String else { return nil }
                values[label] = .text(value)
            case "integer":
                guard let value = argument as? Int else { return nil }
                values[label] = .integer(value)
            default:
                return nil
            }
        }
        for tag in ordered {
            if let translated = localizedPack(tag, current)?.content.messages[fullKey]?.render(locale: tag, values: values) {
                return translated
            }
            if let lang = builtin(for: tag), let result = trusted(lang) { return result }
        }
        return nil
    }
}
