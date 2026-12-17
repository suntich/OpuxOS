import Foundation

enum MacMessageArgument {
    case text(String)
    case integer(Int)
}

enum MacLanguageMessage: Decodable, Sendable {
    case plain(String)
    case plural(selector: String, forms: [String: String])

    private struct Plural: Decodable {
        let arg: String
        let forms: [String: String]
    }

    init(from decoder: Decoder) throws {
        let value = try decoder.singleValueContainer()
        if let raw = try? value.decode(String.self) { self = .plain(raw) }
        else {
            let plural = try value.decode(Plural.self)
            self = .plural(selector: plural.arg, forms: plural.forms)
        }
    }

    func isValid(names: Set<String>) -> Bool {
        switch self {
        case let .plain(pattern): Self.valid(pattern, names: names)
        case let .plural(selector, forms):
            names.contains(selector) && forms["other"] != nil &&
                Set(forms.keys).isSubset(of: ["zero", "one", "two", "few", "many", "other"]) &&
                forms.values.allSatisfy { Self.valid($0, names: names) }
        }
    }

    func render(locale: String, count: Int? = nil) -> String? {
        render(locale: locale, values: count.map { ["count": .integer($0)] } ?? [:])
    }

    func render(locale: String, values: [String: MacMessageArgument]) -> String? {
        let pattern: String
        switch self {
        case .plain(let text): pattern = text
        case let .plural(selector, forms):
            guard case let .integer(count)? = values[selector],
                  let category = Self.category(count, locale: locale),
                  let text = forms[category] ?? forms["other"] else { return nil }
            pattern = text
        }
        guard Self.valid(pattern, names: Set(values.keys)) else { return nil }
        let matches = pattern.ranges(of: /\{[A-Za-z][A-Za-z0-9_]*\}/)
        var result = pattern
        for range in matches.reversed() {
            let key = String(pattern[range].dropFirst().dropLast())
            guard let value = values[key] else { return nil }
            switch value {
            case .text(let text): result.replaceSubrange(range, with: "\u{2068}" + text + "\u{2069}")
            case .integer(let number):
                result.replaceSubrange(range, with: number.formatted(.number.locale(Locale(identifier: locale))))
            }
        }
        return result
    }

    private static func category(_ count: Int, locale: String) -> String? {
        let language = Locale(identifier: locale).language.languageCode?.identifier
        let count = count.magnitude
        switch language {
        case "en", "de", "es", "it", "nl", "sv", "el": return count == 1 ? "one" : "other"
        case "fr": return count == 0 || count == 1 ? "one" : "other"
        case "zh", "ja", "ko", "vi", "th", "id": return "other"
        default: return nil // Use a trusted bundled format for unimplemented CLDR rules.
        }
    }

    private static func valid(_ pattern: String, names: Set<String>) -> Bool {
        guard !pattern.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              pattern.count <= 1_200, !pattern.contains(where: { "<>%".contains($0) }),
              !pattern.unicodeScalars.contains(where: {
                  CharacterSet.controlCharacters.contains($0) || (0x202a...0x202e).contains($0.value) ||
                      (0x2066...0x2069).contains($0.value)
              })
        else { return false }
        var remainder = pattern
        for name in names {
            let marker = "{" + name + "}"
            guard remainder.contains(marker) else { return false }
            remainder = remainder.replacingOccurrences(of: marker, with: "")
        }
        return !remainder.contains("{") && !remainder.contains("}")
    }
}
