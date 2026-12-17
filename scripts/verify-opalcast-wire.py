#!/usr/bin/env python3
"""Verify OpalCast TCP framing across source trees, without loading any SDK."""
import argparse
import base64
import json
from pathlib import Path
import re
import struct

ROOT = Path(__file__).resolve().parents[1]
CONTRACT = ROOT / "shared/opalcast"
FILES = {
    "host": "bridge/src/io/github/lengsukq/opaldesk/daemon/stream/OpalCastProtocol.java",
    "android": "receiver/src/io/github/lengsukq/opalcast/net/OpalCastWireCodec.kt",
    "swift": "macos/OpalDeskMac/Sources/OpalDeskCore/Protocol/OpalCastConstants.swift",
    "web": "site/cast/js/protocol.js",  # also staged by windows/scripts/sync-frontend.mjs
}
HEADER = struct.Struct(">4sBBIQ")


def check(condition, message):
    if not condition:
        raise ValueError(message)


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def swift_name(name):
    first, *tail = name.lower().split("_")
    return first + "".join(word.capitalize() for word in tail)


def bindings(spec, platform):
    skipped = spec["omittedDeclarations"].get(platform, [])
    check(set(skipped) <= spec["frames"].keys(), f"{platform}: unknown omitted frame")
    return {(swift_name(k) if platform == "swift" else "TYPE_" + k): v
            for k, v in spec["frames"].items() if k not in skipped}


def emit(spec, platform):
    prefix = {"host": "public static final int", "android": "const val",
              "swift": "case", "web": "export const"}[platform]
    for name, value in bindings(spec, platform).items():
        print(f"{prefix} {name} = 0x{value:02X}" + (";" if platform in ("host", "web") else ""))


def verify_source(spec, platform):
    source = read(FILES[platform])
    swift = platform == "swift"
    if swift:
        enum = source.split("enum OpalCastFrameType:", 1)[1].split("\n}", 1)[0]
        rows = re.findall(r"^\s*case\s+(\w+)\s*=\s*(\w+)\s*$", enum, re.M)
    else:
        rows = re.findall(r"^\s*(?:public static final int|const val|export const)\s+"
                          r"(TYPE_\w+)\s*=\s*(\w+)\s*;?\s*(?://.*)?$", source, re.M)
    actual = {name: int(number, 0) for name, number in rows}
    expected = bindings(spec, platform)
    check(len(rows) == len(actual), f"{platform}: duplicate declaration")
    delta = {k: (expected.get(k), actual.get(k)) for k in expected.keys() | actual.keys()
             if expected.get(k) != actual.get(k)}
    check(not delta, f"{platform}: frame drift (spec, source): {delta}")
    for field, name in [("headerSize", "HEADER_SIZE"), ("maxPayloadLength", "MAX_PAYLOAD_LEN")]:
        key = field if swift else name
        match = re.search(rf"\b{key}\b(?:\s*:\s*\w+)?\s*=\s*([0-9_ *]+)\s*;?\s*(?://.*)?$", source, re.M)
        check(match, f"{platform}: missing {key}")
        value = 1
        for factor in match[1].split("*"):
            value *= int(factor)
        check(value == spec[field], f"{platform}: {field} differs")
    if platform in ("swift", "web"):
        key = "version" if swift else "PROTOCOL_VERSION"
        version = re.search(rf"\b{key}\b(?:\s*:\s*Int)?\s*=\s*(\d+)\b", source)
        check(version and int(version[1]) == spec["version"], f"{platform}: version differs")
        magic = re.search(r"(?:magicBytes: \[UInt8\]|MAGIC_BYTES)\s*=\s*(?:new Uint8Array\()?\[([^]]+)\]", source)
        check(magic and bytes(int(x.strip(), 0) for x in magic[1].split(",")) == spec["magic"].encode("ascii"),
              f"{platform}: magic differs")
    elif platform == "host":
        check("PROTOCOL_VERSION = BridgeBuildConfig.OPALCAST_PROTOCOL_VERSION" in source,
              "host: protocol version no longer tracks Gradle")
        magic = re.search(r"\bMAGIC\s*=\s*(0x\w+);", source)
        check(magic and int(magic[1], 0).to_bytes(4, "big") == spec["magic"].encode("ascii"), "host: magic differs")
    else:
        for index, value in enumerate(spec["magic"].encode("ascii")):
            match = re.search(rf"hdr\[{index}\]\s*=\s*(0x\w+)", source)
            check(match and int(match[1], 0) == value, f"android: magic byte {index} differs")


def verify_vectors(spec):
    raw = (CONTRACT / "test-vectors/frames.tsv").read_text(encoding="ascii")
    names = set()
    for line in raw.splitlines():
        if not line or line.startswith("#"):
            continue
        name, code, flags, timestamp, body, wire = line.split("\t")
        check(name not in names, f"{name}: duplicate vector")
        names.add(name)
        check(spec["frames"][name] == int(code), f"{name}: wrong frame type")
        payload = base64.b64decode(body, validate=True) if body != "-" else b""
        check(len(payload) <= spec["maxPayloadLength"], f"{name}: payload too long")
        expected = HEADER.pack(spec["magic"].encode("ascii"), int(code), int(flags), len(payload), int(timestamp))
        check(expected + payload == base64.b64decode(wire, validate=True), f"{name}: golden bytes differ")
        if name == "HELLO":
            check(json.loads(payload)["protocolVersion"] == spec["version"], "HELLO version differs")
    check({"HELLO", "PING", "VIDEO_FRAME", "REQUEST_IDR", "INPUT_KEY", "SYSTEM_ACTION",
           "INPUT_TEXT", "FILE_OP_REQUEST"} <= names, "missing required golden frames")
    return len(names)


def verify_default_ports():
    vectors = read(CONTRACT / "test-vectors/cast-ports.tsv")
    default = re.search(r"^absent\t([0-9]+)$", vectors, re.MULTILINE)
    check(default and 1 <= int(default[1]) <= 65535, "missing default destination port")
    bindings = {
        "shared/network/src/io/github/lengsukq/opaldesk/net/CastPort.java": "DEFAULT",
        "bridge/src/io/github/lengsukq/opaldesk/daemon/stream/RemoteStreamServer.java": "DEFAULT_WIFI_PORT",
        FILES["swift"]: "defaultWifiPort",
        "site/cast/js/endpoint.js": "DEFAULT_CAST_PORT",
        "windows/src-tauri/src/usb_tether.rs": "DEFAULT_CAST_PORT",
    }
    for path, key in bindings.items():
        match = re.search(rf"\b{key}\b(?:\s*:\s*\w+)?\s*=\s*([0-9_]+)\b", read(path))
        check(match and int(match[1]) == int(default[1]), f"{path}: destination port differs from vectors")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--emit", choices=FILES, help="print frame declarations for a reviewed source update")
    args = parser.parse_args()
    spec = json.loads((CONTRACT / "wire.json").read_text(encoding="utf-8"))
    values = list(spec["frames"].values())
    check(len(values) == len(set(values)) and all(0 <= v <= 255 for v in values), "invalid frame codes")
    check(spec["headerSize"] == HEADER.size and spec["byteOrder"] == "big", "invalid wire header")
    if args.emit:
        emit(spec, args.emit)
        return
    version = re.search(r'extra\["opalCastProtocolVersion"\]\s*=\s*(\d+)', read("build.gradle.kts"))
    check(version and int(version[1]) == spec["version"], "Gradle version differs")
    for module in ("receiver", "bridge"):
        check('rootProject.extra["opalCastProtocolVersion"]' in read(module + "/build.gradle.kts"),
              f"{module}: protocol version no longer tracks root build config")
    for platform in FILES:
        verify_source(spec, platform)
    verify_default_ports()
    count = verify_vectors(spec)
    print(f"OpalCast v{spec['version']}: {len(values)} frame IDs, {count} golden frames; host, Android, Swift, Windows/Web OK")


if __name__ == "__main__":
    main()
