import argparse
import json
import re
import subprocess
from pathlib import Path

HERE = Path(__file__).resolve().parent
RES = HERE / "Sources/OpalDeskCore/Resources"
# Unknown keys never become authoritative. Restrict action/confirmation, trust and native prompts.
PROTECTED = re.compile(r"pair|auth|cert|credential|permission|trust|confirm|alert|install|upgrade|update|delete|remove|disconnect|restore|reset|revoke|security|privacy|password|token|secret|pin_|otp|sentry|diagnostic|feedback|clipboard|command|quit|screen_off|screen_on|mount|adb|usb|erase|clear|uninstall|submit|destructive|warning|dialog|popout_open_title|popout_reload_btn|popout_focus_btn|share_open_link|common[.]ok$|signing|apply_|overwrite|callback|blocked|danger|cancel",re.I)
# Include the AppKit menu, floating toolbar, popouts and fullscreen escape controls.
TRUSTED_CONTROLS = re.compile(
    r"(?:^|[._])(?:call|calls|sms|dial|dialer|cam|camera|mic|microphone|grant|close|exit|recording|"
    r"screenshot|blackout|share|reload)(?:[._]|$)|show_fullscreen_exits|toolbar_visibility_help",
    re.I,
)
FORMAT = re.compile(r"%(?:%|@|d)")
def schema():
    result = {"mac.lang.priority_count": {"count": "integer"}}
    for table in sorted((RES / "en.lproj").glob("*.strings")):
        data = json.loads(subprocess.check_output(["/usr/bin/plutil","-convert","json","-o","-",str(table)]))
        for key, value in data.items():
            if PROTECTED.search(key) or TRUSTED_CONTROLS.search(key) or "%" in FORMAT.sub("", value):
                continue
            fields = [piece for piece in FORMAT.findall(value) if piece != "%%"]
            result["mac."+key] = {"arg"+str(i+1): "string" if field=="%@" else "integer" for i,field in enumerate(fields)}
    return json.dumps(result,ensure_ascii=False,sort_keys=True,separators=(",",":"))+"\n"

if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--check",action="store_true")
    args=parser.parse_args()
    target=RES/"MacTranslationKeys.json"
    generated=schema()
    if args.check:
        if target.read_text()!=generated:
            raise SystemExit("Run export-language-keys.py to update the eligible key schema")
    else:
        target.write_text(generated)
