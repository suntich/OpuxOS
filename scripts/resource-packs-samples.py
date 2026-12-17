#!/usr/bin/env python3
"""Generate app-owned, exactly pinned sample envelopes; never sign a production catalog."""
import base64
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "shared/resourcepacks/assets/resourcepacks/samples"
SAMPLE_KEY = "opaldesk-bundled-samples-v1"


def encode(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def run(args, data=None):
    return subprocess.run(args, input=data, check=True, capture_output=True).stdout


def fixed_signature(der):
    assert der[0] == 48 and der[1] == len(der) - 2
    position, values = 2, []
    for _ in range(2):
        assert der[position] == 2
        size = der[position + 1]
        position += 2
        values.append(int.from_bytes(der[position:position + size], "big").to_bytes(32, "big"))
        position += size
    assert position == len(der)
    return b"".join(values)


def envelope(kind, payload, key):
    raw = encode(payload)
    signed = f"OpalDeskResource{kind}/1\n".encode("ascii") + raw
    signature = run(["openssl", "dgst", "-sha256", "-sign", str(key)], signed)
    return encode({"schemaVersion": 1, "keyId": SAMPLE_KEY,
                   "payload": base64.b64encode(raw).decode("ascii"),
                   "signature": base64.b64encode(fixed_signature(signature)).decode("ascii")})


def sample(suffix, kind, title, description, content, targets=None, version=1):
    return dict(id="opaldesk.sample." + suffix, type=kind, versionCode=version, channel="stable",
                targets=targets or ["android-host"], title=title, description=description,
                publisher="OpalDesk · Built-in sample", content=content)


def samples():
    host = "android-host."
    return [
        sample("zh-hant", "language", "繁體中文", "內建翻譯範例：擴充中心與語言設定", {
            "locale": "zh-Hant", "nativeName": "繁體中文",
            "messages": {host + key: value for key, value in {
                "extensions.title": "擴充中心", "extensions.components": "元件",
                "extensions.languages": "語言包", "extensions.installed": "已安裝",
                "extensions.language_priority": "語言優先順序", "extensions.community_widgets": "社群小工具",
                "language.follow_system": "跟隨系統", "language.add": "新增 {name}",
                "language.fallback_help": "最多選擇三種語言。缺少翻譯時依序使用下一種語言。",
                "language.priority_first": "第一語言", "language.priority_second": "第二語言",
                "language.priority_third": "第三語言",
            }.items()} | {
                "android-cast.res.app_name": "OpalCast",
                "android-cast.res.home_language_label": "語言",
                "android-cast.language.follow_system": "跟隨系統",
                "android-cast.language.add": "新增 {name}",
                "android-cast.language.fallback_help": "最多選擇三種語言。缺少翻譯時依序使用下一種語言。",
            },
        }, ["android-host", "android-cast"], version=2),
        sample("ja", "language", "日本語", "内蔵の翻訳サンプル：拡張機能と代替言語", {
            "locale": "ja", "nativeName": "日本語",
            "messages": {
                "android-host.extensions.official": "機能プラグイン",
                "android-host.extensions.language_priority": "言語の優先順位",
                "android-host.language.follow_system": "システムに従う",
                "android-host.language.add": "{name} を追加",
                "android-cast.res.home_language_label": "言語",
                "android-cast.language.follow_system": "システムに従う",
                "android-cast.language.add": "{name} を追加",
            },
        }, ["android-host", "android-cast"]),
        sample("desk-metrics", "component", "Desk essentials", "A clock and battery card.",
               {"components": [{"id": "time_battery", "title": "Time & battery",
                                "template": "paired_metrics", "placements": ["desktop", "dock"],
                                "bindings": ["clock", "battery"], "action": "none", "accent": "teal"},
                               {"id": "favorite_app", "title": "Favorite app",
                                "template": "shortcut", "placements": ["desktop"],
                                "bindings": [], "action": "launch_app", "accent": "violet"},
                               {"id": "workspace_group", "title": "Task group",
                                "template": "shortcut", "placements": ["desktop"],
                                "bindings": [], "action": "launch_group", "accent": "graphite"}]}, version=2),
        sample("teal-theme", "theme", "Tidal glass", "A teal accent with frosted dock chrome.",
               {"accent": "teal", "glass": "frosted", "icons": "round"}, version=2),
    ]


def main():
    with tempfile.TemporaryDirectory() as temp:
        key = Path(temp) / "sample-private.pem"
        key.write_bytes(run(["openssl", "ecparam", "-name", "prime256v1", "-genkey"]))
        public = run(["openssl", "pkey", "-in", str(key), "-pubout", "-outform", "DER"])
        entries, pins = [], []
        for pack in samples():
            path = f"packs/{pack['id']}/{pack['versionCode']}.opalpack"
            payload = envelope("Pack", {"schemaVersion": 1, **pack}, key)
            file = ASSETS / path
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(payload)
            digest = hashlib.sha256(payload).hexdigest()
            pins.append(digest)
            entries.append({**{k: v for k, v in pack.items() if k != "content"}, "path": path,
                            "size": len(payload), "sha256": digest})
        catalog = envelope("Catalog", {"schemaVersion": 1, "sequence": 1, "entries": entries, "revoked": []}, key)
        (ASSETS / "catalog.json").write_bytes(catalog)
        pins.append(hashlib.sha256(catalog).hexdigest())
        (ASSETS / "pin.json").write_bytes(encode({
            "keyId": SAMPLE_KEY, "publicKey": base64.b64encode(public).decode("ascii"), "sha256": pins,
        }))


if __name__ == "__main__":
    main()
