import base64
import hashlib
import json
import shutil
import runpy
import struct
import subprocess
import tempfile
from unittest.mock import patch
from subprocess import CompletedProcess
from pathlib import Path

module = runpy.run_path(str(Path(__file__).with_name("build-plugins.py")))
policy = runpy.run_path(str(Path(__file__).with_name("plugin-policy.py")))
rows = list(policy["POLICY"].values())
assert set(module["HOST_IDS"]) == {"moonlight", "ipv6", "carplay", "iccoa", "airplay"}
assert policy["POLICY"]["moonlight"]["minApi"] == policy["POLICY"]["moonlight"]["hostApi"] == 4
for invalid in (rows + [rows[0]], [dict(r, localOnly=False) for r in rows],
                [dict(r, minApi=3) if r["id"] == "moonlight" else r for r in rows],
                [dict(r, hostApi=4) if r["id"] == "ipv6" else r for r in rows]):
    try:
        policy["load_policy"](invalid)
        raise AssertionError("Invalid plugin registration must be rejected")
    except ValueError:
        pass
next_version = module["next_version"]
assert next_version(1000000, "same", "same") == 1000000
assert next_version(1000003, "same", "same", api_changed=True) == 1000004
try:
    next_version(1000003, "same", "same", requested=1000003, api_changed=True)
    raise AssertionError("Expected API-only change at same version to fail")
except ValueError:
    pass
assert next_version(1000999, "old", "new") == 1001000
assert module["version_name"](1001000) == "1.1.0"
assert next_version(1002003, "old", "new", bump="major") == 2000000
assert next_version(1002003, "old", "new", bump="minor") == 1003000
assert next_version(1002003, "same", "same", bump="patch") == 1002004
assert next_version(1002003, "old", "new", requested=2000000) == 2000000
assert next_version(1002003, "same", "same", requested=1002003) == 1002003
assert module["PARSE_VERSION"]("2.10.3") == 2010003
for kwargs in ({"requested": 1002002}, {"requested": 1002003}, {"requested": 1000000000},
               {"requested": 2000000, "bump": "patch"}):
    try:
        next_version(1002003, "old", "new", **kwargs)
        raise AssertionError("Expected invalid requested version to fail")
    except ValueError:
        pass
newest = module["newest_baseline"]
local = (Path("local"), (1000000, "a", 3))
remote = (Path("remote"), (1000001, "b", 4))
assert newest(local, remote) == remote
assert newest(remote, local) == remote
assert newest(None, remote) == remote
assert newest(local, None) == local
assert newest(None, None) is None
assert newest(local, (Path("remote"), (1000000, "a", 3))) == local
for metadata in ((1000000, "b", 3), (1000000, "a", 4)):
    try:
        newest(local, (Path("remote"), metadata))
        raise AssertionError("Expected same-version digest/API collision to fail")
    except ValueError:
        pass
try:
    next_version(999999999, "old", "new")
    raise AssertionError("Expected exhausted version to fail")
except ValueError:
    pass
with tempfile.TemporaryDirectory() as tmp:
    dex = Path(tmp) / "plugin.dex"
    native = Path(tmp) / "plugin.so"
    dex.write_bytes(b"dex")
    native.write_bytes(b"elf")
    for lib in (None, native):
        n = lib.read_bytes() if lib else b""
        expected = hashlib.sha256(b"OPC2" + struct.pack(">II", 3, len(n)) + b"dex" + n).hexdigest()
        assert module["payload_digest"](dex, lib) == expected
    asset = Path(tmp) / "asset"
    for exit_code, status, expected in ((0, "200", True), (22, "404", False), (56, "000", None), (22, "403", None), (0, "302", None)):
        with patch("subprocess.run", return_value=CompletedProcess([], exit_code, status, "")):
            if expected is None:
                try:
                    module["fetch_asset"]("https://example.invalid", asset, 2048)
                    raise AssertionError("Unexpected network response must stop")
                except ValueError:
                    pass
            else:
                assert module["fetch_asset"]("https://example.invalid", asset, 2048) == expected
print("PASS: automatic/explicit version, semantic bumps, downgrade/collision rejection, newest verified baseline, payload digest")
print("PASS: only HTTP 404 means absence; network and other HTTP errors fail closed")
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    source = Path(__file__).resolve().parents[1] / "plugins"
    for identity in module["HOST_IDS"]:
        (root / identity).mkdir()
        shutil.copyfile(source / identity / "plugin.json", root / identity / "plugin.json")
    specs, checks = module["discover_specs"](root)
    assert set(specs) == set(module["HOST_IDS"])
    assert "testGameStreamEnetNative" in checks["moonlight"]
    (root / "unknown").mkdir()
    (root / "unknown" / "plugin.json").write_text(json.dumps({"id": "unknown"}))
    try:
        module["discover_specs"](root)
        raise AssertionError("Unknown host ID must be rejected")
    except ValueError:
        pass
print("PASS: directory build registration and host capability boundary")

release_version = module["release_version"]
stable = (Path("stable"), (1000003, "same", 3))
beta = (Path("beta"), (1000004, "same", 4))
assert release_version(None, stable, "same", 4) == 1000004
assert release_version(stable, beta, "same", 4) == 1000005
assert release_version(beta, stable, "same", 4) == 1000004
assert release_version(beta, stable, "changed", 4) == 1000005
assert release_version(None, None, "same", 4, initial=1000000) == 1000000
for current, other, requested in ((None, stable, 1000003), (stable, beta, 1000004),
                                  (stable, (Path("beta"), stable[1]), 1000004)):
    try:
        release_version(current, other, "same", 4, requested=requested)
    except ValueError:
        pass
    else:
        raise AssertionError("Cross-channel version reuse must be rejected")
assert module["CHANNELS"]["stable"][:3] == ("lengsukq/OpalDesk", "main", "plugins/dist")
assert module["CHANNELS"]["beta"][:3] == ("Su163/OpalDesk", "plugin-beta", "plugins/dist-beta")
print("PASS: same-device version floor across beta and stable, including promotion and API4 cutover")

with tempfile.TemporaryDirectory() as tmp:
    scripts = Path(__file__).resolve().parent
    root = scripts.parent
    verifier = module["VERIFIER"]
    official = root / "plugins/dist/ipv6/opaldesk-ipv6.oplugin"
    native_fixture = root / "plugins/dist/moonlight/opaldesk-moonlight.oplugin"
    key = Path(tmp) / "public.pem"
    public_der = base64.b64decode((root / "plugins/official-public-key.txt").read_text().strip(), validate=True)
    subprocess.run(["openssl", "pkey", "-pubin", "-inform", "DER", "-out", str(key)],
                   input=public_der, check=True, capture_output=True)
    original = verifier["package"](official, "ipv6", key)
    verifier["package"](native_fixture, "moonlight", key, historical=True)
    for vehicle in ("carplay", "iccoa"):
        fixture = module["path_for"](root / "plugins/dist", vehicle)
        verifier["package"](fixture, vehicle, key, historical=True)
    candidate = Path(tmp) / "opaldesk-ipv6.oplugin"

    def replace_headers(magic):
        candidate.write_bytes(magic + official.read_bytes()[4:])
        sidecar = module["sidecar"](official)
        module["sidecar"](candidate).write_bytes(magic + sidecar.read_bytes()[4:])

    replace_headers(b"OPL1")
    try:
        verifier["package"](candidate, "ipv6", key, channel="beta")
    except ValueError:
        pass
    else:
        raise AssertionError("Stable artifact must not be accepted by the beta importer")
    replace_headers(b"OPB1")
    try:
        verifier["package"](candidate, "ipv6", key)
    except ValueError:
        pass
    else:
        raise AssertionError("Beta container must not be accepted by the stable importer")
    try:
        verifier["package"](candidate, "ipv6", key, channel="beta")
    except subprocess.CalledProcessError:
        pass
    else:
        raise AssertionError("Replacing magic without signing in the beta domain must fail")
    with patch("subprocess.run", return_value=CompletedProcess([], 0)) as mock:
        assert verifier["package"](candidate, "ipv6", key, channel="beta") == original
        canonical = mock.call_args.kwargs["input"]
        original_canonical = verifier["CHANNEL_SPEC"]["canonical_manifest"](
            "stable", "ipv6", original[0], original[2], "any",
            len(official.read_bytes()) - len(module["sidecar"](official).read_bytes()), original[1],
        )
        assert canonical == original_canonical.replace(b"OpalDeskPlugin/1\n", b"OpalDeskPlugin/1/beta\n", 1)
print("PASS: stable signature compatibility; cross-channel import and magic-only relabel rejected")

download = module["download_baseline"]
with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    for channel, owner, branch, dist in (
        ("stable", "lengsukq/OpalDesk", "main", "plugins/dist"),
        ("beta", "Su163/OpalDesk", "plugin-beta", "plugins/dist-beta"),
    ):
        with patch.dict(download.__globals__, {"fetch_asset": lambda *args: False}):
            assert download("moonlight", work, channel=channel) is None
        urls = []
        def missing_manifest(url, *_):
            urls.append(url)
            return not url.endswith(".manifest")
        with patch.dict(download.__globals__, {"fetch_asset": missing_manifest}):
            try:
                download("moonlight", work, channel=channel)
            except ValueError as error:
                assert "missing manifest" in str(error)
            else:
                raise AssertionError("Partial release must be rejected")
        prefix = f"https://raw.githubusercontent.com/{owner}/{branch}/{dist}/moonlight/opaldesk-moonlight.oplugin"
        assert urls == [prefix + ".manifest", prefix]
print("PASS: channel-specific baseline fetches, no legacy fallback, partial releases rejected")

with tempfile.TemporaryDirectory() as tmp:
    prior = Path(tmp) / "prior.oplugin"
    imported = Path(tmp) / "imported.oplugin"
    prior.write_bytes(b"fixed original package")
    imported.write_bytes(prior.read_bytes())
    current = (prior, (1000004, "same", 4))
    verify_import = module["validate_import_version"]
    verify_import(current, None, imported, 1000004, "same", 4)
    imported.write_bytes(b"same payload but re-signed")
    try:
        verify_import(current, None, imported, 1000004, "same", 4)
    except ValueError:
        pass
    else:
        raise AssertionError("Same-version import changed signed package bytes")
print("PASS: same-version re-import requires exact signed package bytes")
