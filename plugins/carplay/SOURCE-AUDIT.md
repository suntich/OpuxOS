# Source and host boundary audit

## Dependency findings (2026-12-12)

All references use the pinned commits listed in README.md. No third-party code or binary is imported.

- CarDeck's recursive tree contains `app/src/main/jniLibs/arm64-v8a/libcardeck_protocol.so` but no Rust protocol source tree or Cargo manifest. `protocol/NativeBridge.kt` (blob `847db27bdec3f8496bb683882c78edaf80e0f4bc`) delegates session handling to that library and describes firmware-derived primitives. Root MIT alone does not establish binary provenance. Reject this binary as a dependency pending corresponding source and rights review.
- `transport/DuplexStream.kt` (blob `7506bb03034fd724e98e9e63f54a1e022c9390e3`) and `audio/ResendCache.kt` (blob `b9b1fe4fbd5a8ac8e5ec1d2be538c357bdb983f3`) are narrow candidates for review, not approved imports. `video/VideoSender.kt` and `net/EndpointHosts.kt` depend on NativeBridge. `input/TouchRouter.kt` depends on its own launcher, Shizuku and rendering. Do not import these host-side stacks.
- Slipstream's `iap2-proto` and `libslipstream` inherit the workspace MIT OR Apache-2.0 license. The latter directly depends on `catplay_carplay`, `catplay_hap`, `catplay_util` from `cfraz89/catplay`. The checked Cargo.lock pins `6285571254f32f59732ff0992c4a18a0a73575dd`. Its recursive tree has no root LICENSE; assembly notices alone do not grant permission for the entire repository. Do not integrate CatPlay or libslipstream until the dependency licenses and provenance are resolved. Review standalone iap2-proto separately.

## Host integration design (not registered)

The current MoonlightExtension and MoonlightSession contracts deliberately put display ownership in the host. GameStreamDesktopResources is Moonlight-specific; do not make CarPlay depend directly on GameStream negotiation or its client fingerprint. Audit existing desktop lease ownership and encoder APIs before selecting an adapter. PerDisplayInputRouter owns input routing; preserve original touch identity and cancel outstanding contacts on lease loss. Bluetooth permissions, system Wi-Fi consent and user confirmation belong in the Android helper, not a shell permission shortcut. Bind transport to the selected network rather than changing the host's default routing.

Proposed narrow boundary: authenticated peer/session identity, host-granted display/encoder lease, negotiated media profile, bounded video/audio consumers, and input callbacks tied to the active session generation. The future plugin owns only protocol and transport. Host must reject stale input, revoke leases on disconnect and retain the final safety policy. Reuse existing lifecycle machinery rather than creating a second desktop session manager.

Offline geometry fixture in `poc/InputGeometryProbe.java` tests a validated viewport's coordinate mapping; no protocol parser, authentication, driving-state detector or input injection. The host router remains the authoritative production implementation. Run fixtures with a normal JDK 17+ on an authorized developer machine. They do not qualify the real vehicle gate.

## Gate status

Authentication/provenance: OPEN. Original vehicle test: OPEN. Source import: NONE. Production plugin registration: NOT STARTED. No claims of vehicle compatibility, audio success or end-to-end latency.

Offline fixture verification: PASS (2026-12-12). Compiled exact copies of both Mac mini source files with JDK 21 `javac --release 17` in a separate development container and ran both main methods: capability 10/10, geometry 11/11. Git blob hashes matched the Mac mini working files: `9603483ea0766ad7f4aff1e6f827f689dd8528b2` and `441e8b8c3ee8b1fa68276fb8c456c7625f87f4ae`. This is JVM-only verification, not a host APK build; the Mac mini external JDK execution restriction and offline ADB device remain unresolved.
