# P0 acceptance checkpoint — 2026-12-12

> Historical checkpoint only. See [current integration](README.md) and [the projection SDK](../PROJECTION-SDK.md) for the API 3 connector.

**NO-GO for a working/releasable CarPlay plugin.** Android network lab foundation compiles and passes its JVM checks, but the required authenticated CarPlay sender, actual media path and head-unit validation are not implemented. No official plugin ID/catalog entry or shipping artifact was added.

## Work completed

- The test-only `CarPlayConnectionExperiment` coordinates the existing Bluetooth, user-selected Wi-Fi and network-scoped NSD adapters on the Android main Handler. It rejects out-of-order/late stage transitions and cancels the adapters when the connection ends or the selected network addresses change. It stops at an unverified candidate list: no automatic connection or media admission. User-entered Wi-Fi is a laboratory substitute, not a CarPlay network handoff. No actual runtime Activity is connected to the experiment.
- Alternate source audit: [mCarPlay](https://github.com/wangxso/mcarplay/tree/a9faadf9c3f0745e0c98c271006878ad3456df0d), MIT, includes Kotlin sender source and upstream CarDeck notices, Bouncy Castle and other declared dependencies, and no `.so` files in the inspected recursive tree. `Iap2SenderSession.kt` explicitly skips certificate/signature verification; reject wholesale import. Other non-authentication components remain candidates for separate provenance and dependency review. [zz85/cardeck](https://github.com/zz85/cardeck/tree/a03afded0ae73cd556e63cfd3c827e5161128f90) is an older MIT fork with a visible sender session source; its authentication and file-level provenance are not approved. No reference implementation was imported. Apple's public developer page directs vehicle system integrators to MFi; this does not itself establish the licensing requirements of this Android experiment.

## Verification

`bash scripts/verify-android.sh :bridge:test :helper:testDebugUnitTest :helper:assembleDebug` exited 0 (BUILD SUCCESSFUL, 53 tasks; APK assembly UP-TO-DATE). `ConnectionStagesTest` 3/3 and `ExternalProjectionAdmissionTest` 4/4 passed per JUnit XML; previous 40 fixture checks and 6 additional Helper JUnit tests are in the same suite. `git diff --check` exited 0 for tracked changes. Existing plugin framework edits by other work are preserved. No performance or physical device claim; tablet remains offline in ADB. The built host APK does not provide CarPlay.

## Remaining P0 blockers / acceptance criteria

| Requirement | Actual state |
| --- | --- |
| File-level source/provenance and authentication review | Partial; choose a fully auditable protocol implementation and validate an authorized trust path |
| Bluetooth/Wi-Fi/discovery | SDK-compiled test adapters and state tests; no device UI, live discovery or automatic authenticated handoff |
| iAP2 and AirPlay control and authenticated transport | Not implemented; verify with authorized peer, reject invalid certificates/proofs and replay |
| Plugin SDK, signing and host registration | Design only; register once a usable verified protocol adapter exists |
| H.264 and native input | Offline profile/geometry checks and existing host lease tests; no actual CarPlay media or input path |
| Audio, reconnect and cleanup | Not implemented end to end |
| Original vehicle, latency, stability, driving safety | Not verified; parked authorized head unit and online phone required |
| Release | Blocked; do not advertise a working CarPlay plugin |

Do not treat additional synthetic tests as progress on the actual protocol gate. Next work must establish the authorized sender protocol and physical test setup, then implement and validate the real path using existing host resources. No commit, push or release is part of this checkpoint.

## Protocol implementation checkpoint (later 2026-12-12)

The following protocol source now exists under `plugins/carplay/src`, compiled only by the Helper test source set. This supersedes the earlier statement that no protocol implementation had been imported. The release verdict remains NO-GO.

| Module | Implemented and verified scope |
| --- | --- |
| Iap2Frames | Link packet and CSM/TLV encoding, strict bounded parsing, checksums, header-only ACK and fragmented/coalesced stream handling |
| Iap2LinkEngine | Pinned MIT mCarPlay candidate, namespace adapted; synchronization, sequence/acknowledgement, window and retransmission logic; 40 imported upstream JVM tests pass |
| RtspMessageReader | Bounded RTSP header/body reader, strict length and duplicate handling |
| AirPlayPairVerify | JCA X25519, Ed25519 mandatory proof verification, pinned identity, HKDF-SHA512 and ChaCha20-Poly1305; existing trusted peer only, no trust on first use |
| AirPlayControlRecords | Directional AEAD records, bounded frame size, counter and tamper/replay checks; independent read/write objects |

The independently written Java wire modules passed 7 JUnit tests and the pair-verify/control-record implementation passed 5 additional JUnit tests using fresh generated test keys and an in-memory peer. The upstream link engine passed 40 tests. These establish JVM behavior, not actual head-unit interoperability. `bash scripts/verify-android.sh :bridge:test :helper:testDebugUnitTest :helper:assembleDebug` returned 0 (BUILD SUCCESSFUL); host assemble and Bridge tests were up-to-date in the final run. The APK still excludes CarPlay code. `git diff --check` exited 0 for tracked changes. ADB still reports the tablet offline.

Remaining blockers: no approved first-time accessory authentication and trust provisioning, no actual RFCOMM control session or automatic network handoff, no encrypted RTSP session negotiation/transport integration, no video/audio/HID data path, no official plugin registration, no parked vehicle testing. In particular, pair-verify requires a previously verified peer identity and key; a discovered public key is not trusted automatically. The imported link engine needs full provenance, bounded-memory, lifecycle and Android performance review before release. The Java cryptographic implementation uses JVM providers; actual Android provider support must be checked on-device. The application must close the socket to unblock in-flight control I/O before disposing the reader/writer. Apple's public security documentation describes accessory certificate and signed challenge verification: https://support.apple.com/guide/security/sec70a4f377d/web . It does not supply the complete interoperability specification or an approved initial trust path for this Android sender.

No changes to existing production input, encoder or audio pipelines, and no commit, push or release. Other pre-existing workspace changes remain untouched.

## Stream and first-pairing checkpoint (2026-12-12)

- `Iap2StreamTransport` drives the existing link engine with bounded queues, one serialized engine worker, a separate blocking reader, and handshake deadline. The Android test adapter `CarPlayRfcommTransport` adopts an already connected, explicitly selected bonded Bluetooth socket; it does not establish the initial RFCOMM connection or perform the accessory control session.
- `AirPlayRtspSession` sends actual RTSP pairing requests over a connected socket, then switches to encrypted records after mandatory pair-verify. It correlates CSeq and closes on rejected responses or transport errors. `CarPlayNetworkTransport` opens a socket on the selected Android Wi-Fi Network, checks the discovery network handle and on-link address again, and sets connect/read timeouts. It has not been exercised on Android hardware.
- `AirPlayPairSetup` / `AirPlaySrpClient` implement explicit user-code SRP-6a, mutual server proof, and signed encrypted identity exchange. No fixed PIN, optional signature or automatic fallback is used. This is AirPlay first pairing, NOT iAP2 MFi authentication. Only compatible PIN-pairing receivers can use this path. Whether stock head units support this path is unknown. The caller must arrange user authorization, secure identity storage, and any required reconnection before pair-verify.
- The final Mac mini command `bash scripts/verify-android.sh :bridge:test :helper:testDebugUnitTest :helper:assembleDebug` exited 0. JUnit XML: first pairing 3/3, encrypted RTSP over actual loopback TCP 2/2, iAP2 duplex stream over loopback TCP 1/1. The new pairing tests reject wrong code, invalid server proof, invalid signature and invalid public key. Initial Java test import ambiguity was corrected. Existing bridge and host APK tasks were up-to-date; CarPlay remains test-source-only. `git diff --check` returned 0. ADB tablet remains offline.

Outstanding release gate: MFi certificate/challenge interoperability, actual RFCOMM connection and authenticated iAP2 identification/network handoff, secure on-device identity provisioning and storage, media SETUP/RECORD/event negotiation, actual H.264/audio/HID transport and host leases, official registration and real vehicle validation. Loopback tests do not replace the hardware gate. Transport lifecycle and provider compatibility still require on-device review; blocking writes require a production watchdog/connection close policy. No commits, pushes or releases.
