#!/usr/bin/env python3
"""Promote the adapted upstream iAP2 session and its actual dependencies to the test source set."""
import hashlib
import json
import shutil
from pathlib import Path

root=Path(__file__).resolve().parent
vendor=root/'vendor'
base=Path('com/mcarplay/app')
manifest_path=vendor/'UPSTREAM.json'
manifest=json.loads(manifest_path.read_text())
names=['iap2/Iap2SenderSession.kt','iap2/AccessoryAuthenticator.kt','iap2/MfiLengthMemory.kt',
       'iap2/ReceiverProfile.kt','iap2/WifiHandoffPolicy.kt','iap2/WifiCredentialCache.kt',
       'compat/ReceiverCompatibility.kt','compat/ReceiverDetection.kt','compat/ReceiverCapabilities.kt',
       'compat/ScreenReturnStrategy.kt','compat/VehiclePreset.kt','compat/CompatibilityPrefs.kt',
       'net/AirPlayFeatures.kt','transport/DuplexStream.kt','transport/Iap2LinkChannel.kt']
for name in names:
    src=vendor/'pending'/base/name
    dst=vendor/'core'/base/name
    if src.is_file():
        if dst.exists(): raise SystemExit(f'Duplicate {name}')
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.move(src,dst)
    elif not dst.is_file(): raise SystemExit(f'Missing {name}')
for name in ('ConnectionMilestone.kt','ConnectionTimeline.kt','DiagnosticRedactor.kt'):
    relative=Path('app/src/main/java')/base/'diagnostics'/name
    src=root/'.mcarplay-import'/relative
    dst=vendor/'core'/base/'diagnostics'/name
    if not dst.exists():
        if not src.is_file(): raise SystemExit(f'Missing {name}')
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(src,dst)
        manifest['files'].append({'upstream':str(relative),'local':str(dst.relative_to(root)),
                                  'sha256':hashlib.sha256(src.read_bytes()).hexdigest()})
manifest_path.write_text(json.dumps(manifest,indent=2)+'\n')
print('Adapted iAP2 sender and dependencies are in vendor/core')
