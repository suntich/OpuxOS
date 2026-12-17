#!/usr/bin/env python3
"""Export ordinary Android localization keys, or migrate safe legacy bilingual text."""
import argparse
import hashlib
import json
import re
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parent.parent
TARGETS = {"helper": "android-host", "receiver": "android-cast"}
NATIVE_OR_PROTECTED = re.compile(
    r"(?:^|/)(?:adb|auth|bootstrap|security|permissions?|notifications?|diagnostics|update|ipc|service|network|"
    r"plugins?|uiinput|interop)(?:/|$)|"
    r"(?:Activation|Pairing|Permission|Trust|Security|Feedback|Diagnostics|Update|OfficialPlugin|PluginSettings|"
    r"Privacy|Unlock|Confirm|Delete|Reset|Sentry|Adb|Shizuku|RemoteCommand|RemoteAccess|WidgetActionRouter|GitHubRoutePicker)",
    re.IGNORECASE,
)
UNSAFE_TEXT = re.compile(
    r"\b(?:allow|permission|password|pairing|install|uninstall|remove|delete|reset|trust|certificate|"
    r"authorized|authorize|authenticat[eion]+|disconnect|disconnecting|token|warning|consent|"
    r"shizuku|root|wipe|secret|pin|confirm|clear data)\b|"
    r"授权|权限|配对|信任|密码|签名|验证码|卸载|删除|确认|清空|恢复默认|断开|风险",
    re.IGNORECASE,
)
# Only local variables and field reads. Expressions with calls, operators, side effects or
# unequal arguments stay where they were until manually reviewed.
FIELD = r"[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*"
EXPRESSION = FIELD + r"(?:\s*[+-]\s*[0-9]{1,4})?"
INTERPOLATION = re.compile(r"(?<!\\)\$(?:\{(" + EXPRESSION + r")\}|([A-Za-z_]\w*))")
TOKEN = r'"(?:\\.|[^\\\"$\r\n]|\$(?:\{' + EXPRESSION + r'\}|[A-Za-z_]\w*))*"'
LIST = TOKEN + r"(?:\s*,\s*" + TOKEN + r")*\s*,?"
IF_LIST = re.compile(r"\bif\s*\(\s*(isZh|zh|chinese)\s*\)\s*listOf\(\s*(" + LIST
                     + r")\)\s*else\s*listOf\(\s*(" + LIST + r")\)")
FORMAT_SINK = re.compile(
    r"\b(?:ofPattern|SimpleDateFormat|MessageFormat|String\.format|Regex|Pattern\.compile|"
    r"Uri\.parse|getIdentifier)\s*\([^)]*$", re.DOTALL,
)
IF_STRING = re.compile(r"\bif\s*\(\s*(isZh|zh|chinese)\s*\)\s*(" + TOKEN + r")\s*else\s*(" + TOKEN + r")(?!\s*[.+?])")
BILINGUAL_HELPER = re.compile(
    r"\bfun\s+(tr|text|t)\(\s*(\w+)\s*:\s*String\s*,\s*(\w+)\s*:\s*String\s*\)"
    r"\s*=\s*if\s*\((isZh|zh|chinese)\)\s*\2\s+else\s+\3\b"
)
BILINGUAL_CALL = re.compile(r"(?<![\w.])(?P<name>tr|text|t)\(\s*(" + TOKEN + r")\s*,\s*(" + TOKEN + r")\s*\)")
DECLARED = re.compile(r'\bpackText\(\s*("[-a-z0-9._]+"),\s*(' + TOKEN + r'),\s*(' + TOKEN + r')')
NATIVE_CALL = re.compile(r"(?<![\w.])getString(?=\(\s*R\.string\.)")
CONTEXT_CALL = re.compile(r"\b(activity|context|ctx|applicationContext)\.getString(?=\(\s*R\.string\.)")
RESOURCES_CALL = re.compile(r"\bresources\.getString(?=\(\s*R\.string\.)")
ARGUMENT = re.compile(r"\{([A-Za-z][A-Za-z0-9_]{0,31})}")
ANDROID_FORMAT = re.compile(r"%(?:(\d+)\$)?[-+# 0,(<]*\d*(?:\.\d+)?([sdif])|%%")
NO_PACK_TEXT = {"ok", "yes", "no", "cancel", "continue", "close", "allow", "deny", "confirm",
                "同意", "取消", "确定", "确认", "继续", "关闭", "允许", "拒绝"}


def message_key(path: Path, english: str) -> str:
    words = re.findall(r"[a-z0-9]+", english.lower())[:5]
    name = re.sub(r"([a-z0-9])([A-Z])", r"\1_\2", path.stem).lower()
    digest = hashlib.sha256((name + "\x00" + english).encode()).hexdigest()[:8]
    return ".".join(("ui", name, "_".join(words)[:36] or "label", digest))


def decode_template(chinese_source: str, english_source: str):
    english_fields = list(dict.fromkeys(m.group(1) or m.group(2) for m in INTERPOLATION.finditer(english_source)))
    chinese_fields = {m.group(1) or m.group(2) for m in INTERPOLATION.finditer(chinese_source)}
    if set(english_fields) != chinese_fields or len(english_fields) > 8:
        return None
    params = {field: f"arg{index + 1}" for index, field in enumerate(english_fields)}
    def materialize(token):
        src = INTERPOLATION.sub(lambda match: "{" + params[match.group(1) or match.group(2)] + "}", token)
        return json.loads(src)
    try:
        chinese, english = materialize(chinese_source), materialize(english_source)
    except ValueError:
        return None
    if not english.strip() or not chinese.strip() or UNSAFE_TEXT.search(english + " " + chinese):
        return None
    if {english.strip().lower(), chinese.strip()} & NO_PACK_TEXT:
        return None
    if any("{" in plain or "}" in plain for plain in (ARGUMENT.sub("", english), ARGUMENT.sub("", chinese))):
        return None
    return chinese, english, params


def call_for(path, original, condition, chinese_source, english_source):
    decoded = decode_template(chinese_source, english_source)
    if decoded is None:
        return original
    chinese, english, fields = decoded
    arguments = ""
    # The runtime receives a typed number when the original Kotlin value is numeric.
    if fields:
        pairs = [f'"{name}" to io.github.lengsukq.opaldesk.l10n.packArgument({field})'
                 for field, name in fields.items()]
        arguments = ", mapOf(" + ", ".join(pairs) + ")"
    values = f"{json.dumps(english, ensure_ascii=False)}, {json.dumps(chinese, ensure_ascii=False)}"
    return f'packText("{message_key(path, english)}", {values}, {condition}{arguments})'


def ensure_import(code: str, name: str) -> str:
    if f"import {name}" in code:
        return code
    imports = list(re.finditer(r"^import .+\n", code, re.MULTILINE))
    if imports:
        end = imports[-1].end()
        return code[:end] + f"import {name}\n" + code[end:]
    return re.sub(r"^(package .+\n)", rf"\1\nimport {name}\n", code, count=1, flags=re.MULTILINE)


def is_format_argument(code, match):
    return bool(FORMAT_SINK.search(code[max(0, match.start() - 200):match.start()]))


def translate_literals(path: Path, original: str) -> str:
    def rewrite_if(match):
        return match.group() if is_format_argument(original, match) else call_for(path, match.group(), *match.groups())
    code = IF_STRING.sub(rewrite_if, original)
    if {"settings", "widgets", "ui"} & set(path.parts):
        def rewrite_options(match):
            condition, zh_list, en_list = match.groups()
            chinese, english = re.findall(TOKEN, zh_list), re.findall(TOKEN, en_list)
            if len(chinese) != len(english) or len(chinese) > 10 or is_format_argument(code, match):
                return match.group()
            parts = [call_for(path, "", condition, cn, en) for cn, en in zip(chinese, english)]
            return "listOf(" + ", ".join(parts) + ")" if all(parts) else match.group()
        code = IF_LIST.sub(rewrite_options, code)
    helpers = {}
    for name, _, _, flag in BILINGUAL_HELPER.findall(original):
        helpers.setdefault(name, set()).add(flag)
    flags = {name: next(iter(values)) for name, values in helpers.items() if len(values) == 1}
    def rewrite_call(match):
        name, chinese, english = match.groups()
        condition = flags.get(name)
        if not condition or is_format_argument(code, match):
            return match.group()
        return call_for(path, match.group(), condition, chinese, english)
    return BILINGUAL_CALL.sub(rewrite_call, code)


def transform(path: Path, target: str, original: str) -> str:
    relative = path.relative_to(ROOT).as_posix()
    if NATIVE_OR_PROTECTED.search(relative) or path.stem.startswith(("PackLocalized", "ExtensionCenter", "ResourcePack",
                                                                    "ReceiverLanguagePacks", "LanguagePriority")):
        return original
    code = translate_literals(path, original)
    if code != original:
        ns = "io.github.lengsukq.opaldesk." + ("ui" if target == "android-host" else "l10n")
        if f"import {ns}.packText" not in code and not code.startswith(f"package {ns}\n"):
            code = ensure_import(code, ns + ".packText")
    if target == "android-host":
        code = code.replace("import androidx.compose.ui.res.stringResource\n",
                            "import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource\n")
    code = CONTEXT_CALL.sub(r"\1.packString", code)
    if "/ui/" in relative or path.stem.endswith("Activity"):
        code = NATIVE_CALL.sub("packString", code)
        code = RESOURCES_CALL.sub("resources.packResourceString", code)
    if code.count("packString(") > original.count("packString("):
        code = ensure_import(code, "io.github.lengsukq.opaldesk.l10n.packString")
    if code.count("resources.packResourceString(") > original.count("resources.packResourceString("):
        code = ensure_import(code, "io.github.lengsukq.opaldesk.l10n.packResourceString")
    return code if len(code.splitlines()) <= 799 else original


def resources(module: str, target: str) -> dict:
    messages = {}
    for path in sorted((ROOT / module / "res" / "values").glob("*.xml")):
        for entry in ElementTree.parse(path).getroot():
            if entry.tag not in {"string", "plurals"} or entry.get("translatable") == "false":
                continue
            name = entry.get("name")
            source = entry.find("item[@quantity='other']") if entry.tag == "plurals" else entry
            if name and source is not None:
                messages[f"{target}.res.{name}"] = "".join(source.itertext())
    return messages


def model_dictionary():
    """The modeled labels already have stable identities; never use translated text as their key."""
    source = ROOT / "helper/src/io/github/lengsukq/opaldesk"
    result = {}

    def source_of(path):
        return (source / path).read_text(encoding="utf-8")

    def add(key, token):
        try:
            result["android-host." + key] = json.loads(token)
        except ValueError:
            pass

    def fields(text, key, names):
        for field in names:
            found = re.search(r"\b" + field + r"En\s*=\s*(" + TOKEN + ")", text)
            if found:
                add(key + "." + field, found.group(1))

    desktop = source_of("widgets/DesktopWidgetModels.kt")
    for match in re.finditer(r"DesktopWidgetSpec\(\s*type\s*=\s*DesktopWidgetType\.(\w+),(.*?)\n\s*\)",
                             desktop, re.DOTALL):
        fields(match.group(2), "widget." + match.group(1).lower(), ("title", "subtitle"))
    dock = source_of("widgets/DockWidgetModels.kt")
    for match in re.finditer(r'^\s+[A-Z][A-Z0-9_]+\(\s*id = "([a-z_]+)",(.*?)\n\s*\)', dock,
                             re.MULTILINE | re.DOTALL):
        fields(match.group(2), "dock." + match.group(1), ("title", "subtitle", "badge"))
    category = source_of("settings/DexSettingsModels.kt")
    for match in re.finditer(r"DexSettingsCategoryMeta\(\s*category\s*=\s*DexSettingsCategory\.(\w+),(.*?)\n\s*\),",
                             category, re.DOTALL):
        fields(match.group(2), "settings.group." + match.group(1).lower(), ("title", "subtitle"))
    settings = source_of("settings/DexSettingsSearchIndex.kt")
    for match in re.finditer(r"^\s+([A-Z0-9_]+)\(DexSettingsCategory\.[A-Z_]+,\s*" + TOKEN
                             + r",\s*(" + TOKEN + r")", settings, re.MULTILINE):
        add("settings.item." + match.group(1).lower(), match.group(2))
    console = source_of("ui/ConsoleSettingsPage.kt")
    for match in re.finditer(r"^\s+([A-Z0-9_]+)\(\s*" + TOKEN + r",\s*(" + TOKEN + r"),\s*Keys\.",
                             console, re.MULTILINE):
        add("console.settings." + match.group(1).lower(), match.group(2))
    bars = source_of("bar/BarLayoutModels.kt")
    ids = dict(re.findall(r'const val (\w+) = "([a-z_]+)"', bars))
    for match in re.finditer(r'c\((?:"([a-z_]+)"|BarComponentId\.(\w+)),\s*' + TOKEN
                             + r",\s*(" + TOKEN + r")\)", bars):
        key = match.group(1) or ids.get(match.group(2), "")
        if key and key not in {"close", "fullscreen", "brand"}:
            add("bar." + key + ".label", match.group(3))
    return result


def format_schema(text):
    parameters = {}
    index = 1
    def named(match):
        nonlocal index
        if match.group() == "%%":
            return "%"
        number, kind = match.groups()
        if not number:
            number = str(index)
            index += 1
        name = "arg" + number
        parameters[name] = "text-or-number" if kind == "s" else ("decimal" if kind == "f" else "integer")
        return "{" + name + "}"
    template = ANDROID_FORMAT.sub(named, text)
    return template, parameters


def protected_names():
    path = next((ROOT / "shared/localization/src").rglob("AndroidPackStrings.kt"))
    block = path.read_text().split("private val protectedNames = Regex(", 1)[1].split("    )", 1)[0]
    regex = "".join(json.loads(s) for s in re.findall(r'"(?:\\.|[^"])*"', block))
    return re.compile(regex)


def export_schema(dictionary):
    blocked = protected_names()
    ordinary = {}
    for key, text in dictionary.items():
        if not key.endswith(".extensions.installed") and blocked.search(key.split(".res.", 1)[1] if ".res." in key else key):
            continue
        template, arguments = format_schema(text) if ".res." in key else (
            text, dict.fromkeys(ARGUMENT.findall(text), "text-or-number"))
        if "{" in ARGUMENT.sub("", template) or "}" in ARGUMENT.sub("", template):
            continue
        ordinary[key] = {"source": template, "parameters": arguments}
    return {"schemaVersion": 1, "fallback": "en", "ordinary": ordinary}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="migrate source in the current checkout")
    parser.add_argument("--export", type=Path, help="write built-in key dictionary for translator onboarding")
    parser.add_argument("--schema", type=Path, help="write ordinary keys, message references and argument types")
    args = parser.parse_args()
    dictionary = model_dictionary()
    count = 0
    for module, target in TARGETS.items():
        dictionary.update(resources(module, target))
        for path in sorted((ROOT / module / "src").rglob("*.kt")):
            original = path.read_text(encoding="utf-8")
            updated = transform(path, target, original)
            if updated != original:
                count += 1
                if args.apply:
                    path.write_text(updated, encoding="utf-8")
            for key_source, english_source, _ in DECLARED.findall(updated):
                try:
                    dictionary[target + "." + json.loads(key_source)] = json.loads(english_source)
                except ValueError:
                    continue
    output = export_schema(dictionary)
    for path, data in ((args.export, dictionary), (args.schema, output)):
        if path:
            path.write_text(json.dumps(data, ensure_ascii=False, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    print(f"{len(dictionary)} built-in message keys; {len(output['ordinary'])} ordinary schema keys; "
          f"{count} files with migration candidates")


if __name__ == "__main__":
    main()
