import OpalDeskCore
import SwiftUI
import UniformTypeIdentifiers

@MainActor
struct LanguagePriorityControls: View {
    let preferences: PreferencesStore
    @State private var importAvailable = false
    @State private var rejected = false

    private var zh: Bool { preferences.resolvedLocale.language.languageCode?.identifier == "zh" }
    private func label(_ english: String, _ chinese: String) -> String { zh ? chinese : english }

    var body: some View {
        VStack(alignment: .trailing, spacing: 8) {
            if preferences.languagePriorities.isEmpty {
                Text(OpalL10n.text("lang.system"))
                    .foregroundStyle(.secondary)
            } else {
                ForEach(Array(preferences.languagePriorities.enumerated()), id: \.element) { offset, tag in
                    row(offset, tag)
                }
                Text(MacLanguagePacks.priorityCount(preferences.languagePriorities.count)).foregroundStyle(.secondary)
                Button(OpalL10n.text("lang.system")) { preferences.languagePriorities = [] }
            }
            Menu(label("Add language", "添加语言")) {
                ForEach(available, id: \.self) { tag in
                    Button(title(tag)) {
                        preferences.languagePriorities = MacLanguagePacks.normalized(preferences.languagePriorities + [tag])
                    }
                    .disabled(preferences.languagePriorities.count >= 3 || preferences.languagePriorities.contains(tag))
                }
            }
            if MacLanguagePacks.acceptsReviewedImports {
                Button(label("Import reviewed language pack…", "导入已审核的语言包…")) { importAvailable = true }
                if preferences.reviewedLanguage != nil {
                    Button(label("Remove reviewed package", "移除已审核的语言包")) {
                        preferences.removeReviewedLanguage()
                    }
                }
                if rejected {
                    Text(label("The file did not match a trusted release.", "文件未匹配受信任的发布版本。"))
                        .foregroundStyle(.secondary)
                }
            }
            if MacLanguagePacks.sampleAvailable {
                Button(preferences.traditionalChineseInstalled
                    ? label("Uninstall Traditional Chinese", "卸载繁体中文")
                    : label("Install Traditional Chinese sample", "安装繁体中文试用包")) {
                    preferences.traditionalChineseInstalled.toggle()
                }
            }
        }
        .buttonStyle(.bordered)
        .fileImporter(isPresented: $importAvailable, allowedContentTypes: [.data]) { result in
            guard case .success(let url) = result else { return }
            rejected = !importReviewed(url)
        }
    }

    private var available: [String] {
        var choices = ["en", "zh-Hans"]
        if preferences.traditionalChineseInstalled { choices.append("zh-Hant") }
        if let imported = preferences.reviewedLanguage?.locale, !choices.contains(imported) {
            choices.append(imported)
        }
        return choices
    }

    private func importReviewed(_ url: URL) -> Bool {
        let owned = url.startAccessingSecurityScopedResource()
        defer { if owned { url.stopAccessingSecurityScopedResource() } }
        guard url.pathExtension.lowercased() == "opalpack",
              let resource = try? url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey]),
              resource.isRegularFile == true, resource.isSymbolicLink != true,
              let handle = try? FileHandle(forReadingFrom: url) else { return false }
        defer { try? handle.close() }
        guard let bytes = try? handle.read(upToCount: 524_289), bytes.count <= 524_288 else { return false }
        return preferences.installReviewedLanguage(bytes)
    }

    private func title(_ tag: String) -> String {
        switch tag {
        case "en": "English"
        case "zh-Hans": "简体中文"
        case "zh-Hant": preferences.traditionalChineseInstalled ? "繁體中文" : label("繁體中文 (not installed)", "繁體中文（未安装）")
        default: tag
        }
    }

    private func row(_ index: Int, _ tag: String) -> some View {
        HStack {
            Text("\(index + 1). \(title(tag))")
                .fixedSize(horizontal: false, vertical: true)
            Button { move(index, -1) } label: { Image(systemName: "chevron.up") }
                .accessibilityLabel(label("Move language up", "上移语言"))
                .disabled(index == 0)
            Button { move(index, 1) } label: { Image(systemName: "chevron.down") }
                .accessibilityLabel(label("Move language down", "下移语言"))
                .disabled(index == preferences.languagePriorities.count - 1)
            Button { preferences.languagePriorities.remove(at: index) } label: { Image(systemName: "xmark") }
                .accessibilityLabel(label("Remove from language order", "从语言顺序中移除"))
        }
    }

    private func move(_ index: Int, _ offset: Int) {
        var order = preferences.languagePriorities
        let destination = index + offset
        guard order.indices.contains(destination) else { return }
        order.swapAt(index, destination)
        preferences.languagePriorities = order
    }
}
