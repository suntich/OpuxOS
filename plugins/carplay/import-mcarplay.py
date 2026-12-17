#!/usr/bin/env python3
"""Import an audited, pinned mCarPlay source snapshot; never import an APK or build outputs."""
from pathlib import Path
import shutil
import subprocess
import hashlib
import json

ROOT = Path(__file__).resolve().parent
CHECKOUT = ROOT / '.mcarplay-import'
REV = 'a9faadf9c3f0745e0c98c271006878ad3456df0d'
BASE = CHECKOUT / 'app/src/main/java/com/mcarplay/app'
TEST = CHECKOUT / 'app/src/test/java/com/mcarplay/app'
DEST = ROOT / 'vendor'

# Compile only reviewed protocol primitives and tests. The full sender, Android transport,
# compatibility and media sources remain separate pending host adaptation and authentication.
CORE = {
    'iap2/Iap2LinkEngine.kt', 'iap2/Iap2LinkPacket.kt', 'iap2/Iap2Csm.kt',
    'iap2/Iap2ControlStream.kt', 'iap2/Iap2MessageIds.kt', 'iap2/Iap2Notifications.kt',
    'iap2/EaSessionStop.kt', 'iap2/WifiHandoffPolicy.kt', 'iap2/IdentificationRejection.kt',
    'airplay/RtspFramer.kt', 'airplay/BinaryPlist.kt', 'airplay/Tlv8.kt',
    'airplay/PlistShape.kt', 'airplay/DisplayGeometry.kt', 'airplay/PairingRejection.kt',
    'airplay/AirPlayCrypto.kt', 'airplay/ControlCipher.kt', 'airplay/StreamFrameCipher.kt',
    'airplay/Srp6aClient.kt', 'airplay/PairingClients.kt', 'airplay/PairingHandshake.kt',
}
TESTS = {
    'iap2/Iap2LinkEngineTest.kt', 'iap2/Iap2CodecsTest.kt', 'iap2/Iap2MessageIdsTest.kt',
    'airplay/RtspFramerTest.kt', 'airplay/BinaryPlistTest.kt', 'airplay/BplistExtendedLengthTest.kt',
    'airplay/ControlCipherTest.kt', 'airplay/StreamFrameCipherTest.kt', 'airplay/PlistShapeTest.kt',
    'airplay/PairingRejectionTest.kt',
}
PACKAGES = ('iap2','airplay','transport','bt','net','compat','audio','video','input')

def main():
    head = subprocess.check_output(['git','-C',str(CHECKOUT),'rev-parse','HEAD'],text=True).strip()
    if head != REV: raise SystemExit('Unexpected upstream commit')
    if DEST.exists(): raise SystemExit('Vendor already exists; refuse to overwrite local adaptations')
    manifest = []
    def copy(src, dest):
        if not src.is_file() or src.is_symlink(): raise SystemExit(f'Invalid source: {src}')
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src,dest)
        manifest.append({'upstream':str(src.relative_to(CHECKOUT)), 'local':str(dest.relative_to(ROOT)),
                         'sha256':hashlib.sha256(src.read_bytes()).hexdigest()})
    for package in PACKAGES:
        for src in sorted((BASE / package).rglob('*.kt')):
            name=src.relative_to(BASE).as_posix()
            # No copied activity, capture/encoder implementation, CarLife/CarWith stack or diagnostic service.
            if package in ('audio','video','input') and src.name.endswith('Activity.kt'): continue
            group='core' if name in CORE else 'pending'
            copy(src,DEST/group/'com/mcarplay/app'/name)
    for name in sorted(TESTS): copy(TEST/name,DEST/'test/com/mcarplay/app'/name)
    for name in ('LICENSE','NOTICE','THIRD_PARTY_NOTICES.md'):
        copy(CHECKOUT/name,DEST/name)
    for src in sorted((CHECKOUT/'docs/licenses').glob('*.txt')): copy(src,DEST/'docs/licenses'/src.name)
    (DEST/'UPSTREAM.json').write_text(json.dumps({'repo':'https://github.com/wangxso/mcarplay','commit':REV,'files':manifest},indent=2)+'\n')
    print(f'Imported {len(manifest)} files; protocol source core={len(CORE)}, tests={len(TESTS)}; pending sources not compiled')

if __name__ == '__main__': main()
