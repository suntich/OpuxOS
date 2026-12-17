"""Generate macOS' isolated signed Traditional Chinese demonstration fixture."""
import base64
import hashlib
import json
import runpy
from pathlib import Path
import tempfile

root = Path(__file__).resolve().parents[2]
api = runpy.run_path(str(root / "scripts/resource-packs-samples.py"))
assets = Path(__file__).parent / "Sources/OpalDeskCore/Resources"
pack = api["sample"]("zh-hant-mac", "language", "繁體中文", "macOS 內建試用語言包", {
    "locale": "zh-Hant", "nativeName": "繁體中文", "messages": {
        "mac.lang.title": "語言優先順序",
        "mac.lang.footer": "缺少的翻譯會依照語言順序回退。",
        "mac.lang.system": "跟隨系統",
        "mac.lang.priority_count": {"arg": "count", "forms": {"other": "已選擇 {count} 種語言"}},
        "mac.settings.section.codec_fps": "影像與幀率",
    },
}, ["mac"])
with tempfile.TemporaryDirectory(dir=root.parent) as temporary:
    key = Path(temporary) / "key.pem"
    run = api["run"]
    key.write_bytes(run(["openssl", "ecparam", "-name", "prime256v1", "-genkey"]))
    public = run(["openssl", "pkey", "-in", str(key), "-pubout", "-outform", "DER"])
    raw = api["envelope"]("Pack", {"schemaVersion": 1, **pack}, key)
    (assets / "MacTraditional.opalpack").write_bytes(raw)
    (assets / "MacTraditionalPin.json").write_text(json.dumps({
        "keyId": api["SAMPLE_KEY"], "publicKey": base64.b64encode(public).decode("ascii"),
        "sha256": hashlib.sha256(raw).hexdigest(),
    }), encoding="utf8")
