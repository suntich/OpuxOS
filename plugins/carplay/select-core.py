#!/usr/bin/env python3
"""Select the initial compiled upstream protocol surface, not a runnable sender."""
from pathlib import Path
import shutil
import json
import hashlib

root = Path(__file__).resolve().parent / 'vendor'
base = 'com/mcarplay/app/'

# Keep the previous strict pairing implementation for now. The inherited pairing
# classes include unauthenticated fallback and must never be enabled as-is.
pending = ['AirPlayCrypto','ControlCipher','StreamFrameCipher','Srp6aClient','PairingClients','PairingHandshake','PairingRejection','Tlv8']
if (root/'core'/base/'video'/'VideoSender.kt').is_file():
    pending = [name for name in pending if name not in ('AirPlayCrypto','StreamFrameCipher')]
for name in pending:
    src=root/'core'/base/'airplay'/f'{name}.kt'
    dst=root/'pending'/base/'airplay'/f'{name}.kt'
    if src.exists():
        if dst.exists(): raise SystemExit(f'duplicate {name}')
        shutil.move(src,dst)
for name in ['ControlCipherTest','StreamFrameCipherTest','PairingRejectionTest','RtspFramerTest']:
    src=root/'test'/base/'airplay'/f'{name}.kt'
    dst=root/'pending-test'/base/'airplay'/f'{name}.kt'
    if src.exists():
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.move(src,dst)
# The handoff policy belongs in core once the full iAP2 sender has been promoted.
if not (root/'core'/base/'iap2'/'Iap2SenderSession.kt').is_file():
    src=root/'core'/base/'iap2'/'WifiHandoffPolicy.kt'
    dst=root/'pending'/base/'iap2'/'WifiHandoffPolicy.kt'
    if src.exists(): shutil.move(src,dst)
manifest_path=root/'UPSTREAM.json'
manifest=json.loads(manifest_path.read_text())
for entry in manifest['files']:
    path=root.parent/entry['local']
    if not path.exists():
        relative=path.relative_to(root)
        alternatives=[root/group/Path(*relative.parts[1:]) for group in ('core','pending','test','pending-test')]
        matches=[p for p in alternatives if p.is_file()]
        if len(matches)!=1: raise SystemExit(f'Cannot locate vendor file: {path}')
        path=matches[0]
    entry['local']=str(path.relative_to(root.parent))
    entry['local_sha256']=hashlib.sha256(path.read_bytes()).hexdigest()
manifest_path.write_text(json.dumps(manifest,indent=2)+'\n')
print('Core excludes upstream permissive pairing and cipher stack; strict existing pairing adapter retained')
