#!/usr/bin/env python3
"""Build public, exact-digest-pinned Web language samples with a throwaway key."""
import base64
import hashlib
import json
from pathlib import Path
import runpy
import tempfile

root = Path(__file__).resolve().parents[1]
contract = runpy.run_path(str(root / "scripts/resource-packs-samples.py"))
sample = contract["sample"]
envelope = contract["envelope"]
run = contract["run"]
phrases = {
    "zh-Hant": ("繁體中文", {
        "lang.label": "語言", "lang.followSystem": "跟隨系統", "workspace.deviceLibrary": "裝置",
        "workspace.chooseDevice": "選擇裝置以檢視桌面及工具。", "workspace.castAction": "開始投影",
        "workspace.selectDevice": "開啟 {name}", "common.close": "關閉",
        "diag.unreadCount": {"arg": "count", "forms": {"other": "有 {count} 則新回覆"}},
        "fm.selectedCount": "已選取 {count} 項",
        "nativeTray.showMain": "顯示 OpalCast 主控台",
        "nativeTray.showToolbar": "顯示投影工具列",
        "nativeTray.openFiles": "手機檔案",
        "nativeTray.openStorage": "儲存空間分析",
    }),
    "ja": ("日本語", {
        "lang.label": "言語", "workspace.deviceLibrary": "デバイス", "workspace.toolsHeading": "デバイスのツール",
        "workspace.chooseDevice": "デバイスを選択してデスクトップとツールを表示します。", "common.close": "閉じる",
        "fm.storageFree": "空き容量 {free}",
    }),
}
with tempfile.TemporaryDirectory() as temporary:
    key = Path(temporary) / "sample-private.pem"
    key.write_bytes(run(["openssl", "ecparam", "-name", "prime256v1", "-genkey"]))
    public = run(["openssl", "pkey", "-in", str(key), "-pubout", "-outform", "DER"])
    fixtures = []
    for locale, (native, dictionary) in phrases.items():
        messages = {f"{surface}.{name}": value for surface in ("web", "windows") for name, value in dictionary.items()}
        payload = sample("web-" + locale.lower(), "language", native, "Bundled translation preview",
                         {"locale": locale, "nativeName": native, "messages": messages}, ["web", "windows"])
        payload["versionCode"] = 2
        packet = envelope("Pack", {"schemaVersion": 1, **payload}, key)
        fixtures.append({"id": payload["id"], "label": native, "digest": hashlib.sha256(packet).hexdigest(),
                         "envelope": packet.decode()})
    config = {"keyId": contract["SAMPLE_KEY"], "publicKey": base64.b64encode(public).decode(), "fixtures": fixtures}
    output = root / "site/cast/js/locales/resource_samples/language_samples.js"
    output.write_text("// Generated app-owned sample fixtures; no private key is distributed.\n" +
                      "export const LANGUAGE_SAMPLES = " + json.dumps(config, ensure_ascii=False, indent=2) + ";\n")
