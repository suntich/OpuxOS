"""Trusted plugin artifact channel endpoints and signature domains."""

CHANNELS = {
    "stable": ("lengsukq/OpalDesk", "main", "plugins/dist", b"OPL1", "OpalDeskPlugin/1"),
    "beta": ("Su163/OpalDesk", "plugin-beta", "plugins/dist-beta", b"OPB1", "OpalDeskPlugin/1/beta"),
}


def canonical_manifest(channel, identity, version, api, abi, size, digest):
    _, _, _, _, domain = CHANNELS[channel]
    return f"{domain}\n{identity}\n{version}\n{api}\n{abi}\n{size}\n{digest}\n".encode("ascii")
