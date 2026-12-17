#!/usr/bin/env python3
"""Select upstream media transport and HID components for isolated host testing."""
from pathlib import Path
import json, hashlib, shutil

root=Path(__file__).resolve().parent
vendor=root/'vendor'
base=Path('com/mcarplay/app')
manifest_file=vendor/'UPSTREAM.json'
manifest=json.loads(manifest_file.read_text())
names=['airplay/AirPlayCrypto.kt','airplay/StreamFrameCipher.kt','airplay/TimingServer.kt','net/TcpLiveness.kt',
       'video/VideoSender.kt','video/ExternalVideoSource.kt','video/VideoEndNotification.kt',
       'video/EncoderCapability.kt','video/VideoCanvasState.kt','video/VideoOutputHealth.kt',
       'video/TranscodePolicy.kt','video/EncoderFormatPlan.kt','video/OverflowKeyFrameRecovery.kt',
       'video/PassthroughFrameQueue.kt','video/CarWithTranscoder.kt','video/PassthroughStreamStats.kt',
       'video/EncoderFormatPolicy.kt','video/ScreenOutputGate.kt',
       'input/TouchReports.kt','input/HidNavigation.kt','input/ConsumerKeys.kt','input/MediaKeyEdge.kt','input/SiriButtonEdge.kt',
       'audio/AudioProfile.kt','audio/AudioSyncPacket.kt','audio/ExternalAudioPacer.kt','audio/UdpSendGate.kt']
for name in names:
    src=vendor/'pending'/base/name; dst=vendor/'core'/base/name
    if src.is_file():
        if dst.exists(): raise SystemExit(f'Duplicate {name}')
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.move(src,dst)
    elif not dst.is_file(): raise SystemExit(f'Missing {name}')

def import_file(relative, target):
    src=root/'.mcarplay-import'/relative
    if target.exists(): return
    if not src.is_file(): raise SystemExit(f'Missing {relative}')
    target.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(src,target)
    manifest['files'].append({'upstream':str(relative),'local':str(target.relative_to(root)),
                              'sha256':hashlib.sha256(src.read_bytes()).hexdigest()})

# Reuse the upstream H.264 syntax parser needed for sender statistics, not the CarLife service/transport.
name='carlife/CarLifeVideoParser.kt'
import_file(Path('app/src/main/java')/base/name,vendor/'core'/base/name)
tests=['video/VideoKeepAliveFrameTest.kt','video/VideoPassthroughQueueTest.kt','video/PassthroughFrameQueueTest.kt',
       'video/VideoFrameTimestampTest.kt','video/ScreenOutputGateTest.kt','video/VideoCanvasStateTest.kt',
       'video/OverflowKeyFrameRecoveryTest.kt','video/VideoOutputHealthTest.kt',
       'input/TouchReportsTest.kt','input/ConsumerKeysTest.kt','input/HidNavigationTest.kt','input/MediaKeyEdgeTest.kt','input/SiriButtonEdgeTest.kt',
       'audio/UdpSendGateTest.kt','airplay/TimingServerTest.kt','airplay/ClockOffsetTrackerTest.kt']
for name in tests: import_file(Path('app/src/test/java')/base/name,vendor/'test'/base/name)
for name in ('audio/ExternalAudioPacerTest.kt','video/VideoEndNotificationTest.kt'):
    src=vendor/'test'/base/name; dst=vendor/'pending-test'/base/name
    if src.is_file():
        dst.parent.mkdir(parents=True,exist_ok=True);shutil.move(src,dst)
    else: import_file(Path('app/src/test/java')/base/name,dst)
manifest_file.write_text(json.dumps(manifest,indent=2)+'\n')
print('Promoted upstream video sender, media clock, touch parser and audio protocol helpers')
