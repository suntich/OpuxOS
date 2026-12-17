"""Host-owned build policy. Repository descriptors cannot change runtime privileges."""
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1] / "shared/plugins"
VERIFIER = ROOT / "src/io/github/lengsukq/opaldesk/daemon/plugin/OfficialPluginVerifier.java"


def load_policy(rows):
    policy = {}
    for row in rows:
        name = row["id"]
        if (not re.fullmatch(r"[a-z][a-z0-9]{0,31}", name) or name in policy
                or type(row["localOnly"]) is not bool
                or row["abi"] not in ("arm64-v8a", "any")
                or not re.fullmatch(r"io\.github\.lengsukq\.opaldesk\.extensions\." + name + r"\.[A-Za-z][A-Za-z0-9]*", row["entry"])
                or not 1 <= row["minApi"] <= row["hostApi"] <= (4 if name == "moonlight" else 3)
                or (name == "moonlight" and row["minApi"] != 4)
                or not 2048 < row["maxDownloadBytes"] <= 6293516
                or (row["native"] is not None and not re.fullmatch(r"lib[a-z0-9_]+\.so", row["native"]))):
            raise ValueError(f"Invalid trusted plugin: {name}")
        if row.get("connector") is not None:
            if (not row["localOnly"] or row["native"] or row["hostApi"] != 3 or row["minApi"] < 2 or
                    not re.fullmatch(r"io\.github\.lengsukq\.opaldesk\.extensions\." + name + r"\.[A-Za-z0-9]+", row["connector"])):
                raise ValueError("Invalid projection connector")
        policy[name] = row
    if not policy["carplay"]["localOnly"] or policy["carplay"]["native"] is not None:
        raise ValueError("CarPlay is a local DEX-only lab plugin")
    return policy


def enum_rows(policy):
    rows = []
    for name, row in policy.items():
        fields = ("id", "abi", "minApi", "hostApi", "maxDownloadBytes", "native")
        args = ", ".join(json.dumps(row[k]) for k in fields)
        rows.append(f"        {name.upper()}({args},\n"
                    f"                {json.dumps(row['entry'])}, {json.dumps(row['localOnly'])}, {json.dumps(row.get('connector'))})")
    return ",\n".join(rows) + ";\n"


POLICY = load_policy(json.loads((ROOT / "official-plugins.json").read_text(encoding="utf-8")))
source = VERIFIER.read_text(encoding="utf-8")
start = source.index("\n", source.index("// BEGIN official-plugins.json")) + 1
end = source.index("        // END official-plugins.json", start)
updated = source[:start] + enum_rows(POLICY) + source[end:]
if source != updated:
    if __name__ == "__main__" and sys.argv[1:] == ["--write"]:
        VERIFIER.write_text(updated, encoding="utf-8")
    else:
        raise ValueError("Stale trusted registry; run python3 scripts/plugin-policy.py --write")
