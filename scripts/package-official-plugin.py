#!/usr/bin/env python3
"""Build stable OPL1 or beta OPB1 containers. The release private key must be supplied outside the repo."""
import argparse
import hashlib
import os
from pathlib import Path
import struct
import re
import runpy
import subprocess
import tempfile

MAX_PAYLOAD = 32 * 1024 * 1024
POLICY = runpy.run_path(str(Path(__file__).with_name("plugin-policy.py")))["POLICY"]
CHANNEL_SPEC = runpy.run_path(str(Path(__file__).with_name("plugin-channels.py")))
CHANNELS = CHANNEL_SPEC["CHANNELS"]
HOST_APIS = {name: item["hostApi"] for name, item in POLICY.items()}
MAX_DEX = 2 * 1024 * 1024
MAX_NATIVE = 4 * 1024 * 1024


def version_code(name):
    if not re.fullmatch(r"(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})", name):
        raise argparse.ArgumentTypeError("Version must be MAJOR.MINOR.PATCH (each 0-999)")
    major, minor, patch = map(int, name.split("."))
    code = major * 1000000 + minor * 1000 + patch
    if code == 0:
        raise argparse.ArgumentTypeError("Version must be greater than 0.0.0")
    return code


def field(value):
    raw = value.encode("ascii")
    return bytes([len(raw)]) + raw


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--channel", choices=CHANNELS, default="stable")
    parser.add_argument("--id", choices=tuple(HOST_APIS), required=True)
    parser.add_argument("--experimental-carplay", action="store_true", help="Explicitly package the CarPlay lab candidate; not a published release")
    versions = parser.add_mutually_exclusive_group(required=True)
    versions.add_argument("--version", type=int, help="Monotonic encoded version (legacy CLI)")
    versions.add_argument("--version-name", type=version_code, dest="version", help="MAJOR.MINOR.PATCH, e.g. 1.0.0")
    parser.add_argument("--abi", choices=("arm64-v8a", "any"), required=True)
    parser.add_argument("--dex", type=Path, required=True, help="Compiled plugin DEX")
    parser.add_argument("--native", type=Path, help="Moonlight arm64 shared library")
    parser.add_argument("--key", type=Path, required=True, help="External EC release signing key (PEM)")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, help="Signed release metadata sidecar; defaults to OUTPUT.manifest")
    parser.add_argument("--experimental-iccoa", action="store_true")
    parser.add_argument("--experimental-airplay", action="store_true")
    args = parser.parse_args()
    if (args.id == "iccoa") != args.experimental_iccoa:
        parser.error("ICCOA requires --experimental-iccoa")
    if (args.id == "carplay") != args.experimental_carplay:
        parser.error("CarPlay packaging requires explicit --experimental-carplay")
    if (args.id == "airplay") != args.experimental_airplay:
        parser.error("AirPlay requires --experimental-airplay")
    if not 1 <= args.version <= 999999999:
        parser.error("version code must be in 1..999999999")
    trusted = POLICY[args.id]
    if (trusted["native"] is not None) != (args.native is not None) or args.abi != trusted["abi"]:
        parser.error("Moonlight requires arm64 native code; other plugins require only DEX")
    with args.dex.open("rb") as source:
        dex = source.read(MAX_DEX + 1)
    if not 112 <= len(dex) <= MAX_DEX or dex[:4] != b"dex\n" or dex[7] != 0:
        parser.error("invalid DEX")
    native = b""
    if args.native:
        with args.native.open("rb") as source:
            native = source.read(MAX_NATIVE + 1)
        if not 64 <= len(native) <= MAX_NATIVE or native[:6] != b"\x7fELF\x02\x01" or native[16:20] != b"\x03\x00\xb7\x00":
            parser.error("invalid arm64 ELF")
    payload = b"OPC2" + struct.pack(">II", len(dex), len(native)) + dex + native
    if len(payload) > trusted["maxDownloadBytes"] - 2048:
        parser.error(f"{args.id}: package exceeds bounded Helper transfer")
    if not 1 <= len(payload) <= MAX_PAYLOAD:
        parser.error("payload size out of bounds")
    manifest = args.manifest or Path(str(args.output) + ".manifest")
    root = Path(__file__).resolve().parents[1]
    wrong_dist = root / CHANNELS["stable" if args.channel == "beta" else "beta"][2]
    if args.output.resolve().is_relative_to(wrong_dist) or manifest.resolve().is_relative_to(wrong_dist):
        parser.error("Output belongs to the other plugin channel")
    protected = {args.dex.resolve(), args.key.resolve()}
    if args.native:
        protected.add(args.native.resolve())
    if args.output.resolve() in protected or manifest.resolve() in protected | {args.output.resolve()}:
        parser.error("output must not overwrite payload or signing key")
    digest = hashlib.sha256(payload).hexdigest()
    host_api = HOST_APIS[args.id]
    canonical = CHANNEL_SPEC["canonical_manifest"](
        args.channel, args.id, args.version, host_api, args.abi, len(payload), digest,
    )
    signature = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", str(args.key)],
        input=canonical, capture_output=True, check=True,
    ).stdout
    if not 1 <= len(signature) <= 1024:
        raise ValueError("Invalid signature length")
    header = (
        CHANNELS[args.channel][3] + field(args.id) + struct.pack(">qi", args.version, host_api)
        + field(args.abi) + struct.pack(">q", len(payload)) + field(digest)
        + struct.pack(">H", len(signature)) + signature
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=args.output.parent, delete=False) as out:
        staged = Path(out.name)
        try:
            out.write(header)
            out.write(payload)
            out.flush()
            os.fsync(out.fileno())
            out.close()
            os.replace(staged, args.output)
        finally:
            staged.unlink(missing_ok=True)
    print(f"{args.output}: {len(header) + len(payload)} bytes")
    manifest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=manifest.parent, delete=False) as out:
        staged = Path(out.name)
        try:
            out.write(header)
            out.flush()
            os.fsync(out.fileno())
            out.close()
            os.replace(staged, manifest)
        finally:
            staged.unlink(missing_ok=True)
    print(f"{manifest}: {len(header)} bytes")


if __name__ == "__main__":
    main()
