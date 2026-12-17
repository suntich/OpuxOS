# AGENTS.md — OpalDesk Universal Compositor Architecture & Collaboration Guide

## 1. Architectural Philosophy (v1.0.0 Universal Compositor Rewrite)

OpalDesk (`io.github.lengsukq.opaldesk`) is a **100% OEM-agnostic, Rootless-First Wayland-Style Multi-Window Compositor** for Android 11–17 (`minSdk = 30`, `targetSdk = 37`).

### Core Invariants (Non-Negotiable)
1. **Zero OEM / Freeform Hacks**:
   - Never invoke `WINDOWING_MODE_FREEFORM (5)`, `WINDOWING_MODE_MULTI_WINDOW (6)`, `ITaskOrganizer`, MIUI/HyperOS hidden APIs (`com.miui.*`, AppOps `10021`), or `SYSTEM_ALERT_WINDOW` split-brain floating headers.
   - Every managed app runs in standard AOSP **`WINDOWING_MODE_FULLSCREEN (1)`** inside its own dedicated, pooled `VirtualDisplay` (`OpalWin-<id>`).
2. **Unified 120fps Client GPU Composition ("皮肉合一")**:
   - Each window's title bar chrome, rounded squircle corners, shadow, 8-way resize handles, and live `TextureView` (`GL_TEXTURE_EXTERNAL_OES`) live inside a **single Compose `RenderNode`**.
   - Translating (dragging) a window mutates only client GPU matrix offsets (**zero Binder calls and zero `VirtualDisplay.resize()` calls** during pure movement).
3. **Rootless-First (`uid=2000` `u:r:shell:s0`) + Strictly Optional (~5%) Root Enhancements**:
   - 95%+ of functionality runs rootlessly via Built-in Wireless Debugging (`libadb.so`), Shizuku, or PC ADB.
   - Even when launched via Root (`su` / Sui), `OpalDeskDaemon` must irreversibly drop to UID/GID 2000, verify all Linux ID slots, permitted supplementary groups, zero inheritable/permitted/effective/ambient capabilities and `NoNewPrivs`, then re-exec and verify again before opening sockets or registering Binder IPC. The standard `u:r:shell:s0` domain remains preferred; an OS-denied domain transition is diagnosed separately rather than treating a retained domain as equivalent to shell. No SELinux policy changes or device-specific exceptions.
   - Optional `--root-enhance` only sets standard AOSP `force_resizable_activities=1` and `enable_non_resizable_multi_window=1` prior to dropping privileges.
4. **LRU `TaskSnapshot` Hibernation (`VirtualDisplayPool`)**:
   - Bypasses Android 14+ `VirtualDisplayAdapter` per-UID display quotas: foreground windows hold live `VirtualDisplay`s, while older background windows automatically capture a `HardwareBuffer` JPEG `TaskSnapshot` and release their `VirtualDisplay` slot, waking seamlessly when clicked.
5. **Dual Input Routing (`PerDisplayInputRouter`)**:
   - Primary: `IInputManager.injectInputEvent` targeted to each window's `displayId` (`MotionEvent` up to 10 pointers, stylus tilt/pressure, hover, scroll wheel, and `KeyEvent`).
   - Automatic Linux Kernel Fallback: Per-display `/dev/uhid` virtual absolute pointer + keyboard (`UhidInputDevice` + `IInputManager.addUniqueIdAssociation`) whenever an OEM ROM blocks cross-display injection.

---

## 2. Module Structure & Boundaries

```text
├── bridge/                                  # Pure Java 11 Shell Daemon (:bridge -> assets/opaldesk.jar)
│   ├── src/io/github/lengsukq/opaldesk/daemon/
│   │   ├── OpalDeskDaemon.java              # Entry point, --verify-helper / --stop / --root-enhance, privilege drop
│   │   ├── config/DaemonConfig.java         # Vendor-neutral config; WindowProfileStore persists window profiles
│   │   ├── geometry/DisplayGeometryUtil.java # Even-aligned frames, snap zones, DPI & cascade math
│   │   ├── compositor/
│   │   │   ├── WindowSession.java           # State model; CompositorSceneSerializer writes scene JSON
│   │   │   ├── VirtualDisplayPool.java      # LRU lease pool, snapshot hibernation & dynamic OEM quota ceiling
│   │   │   └── CompositorEngine.java        # Window lifecycle, Z-order, snap/maximize & task reconciliation
│   │   ├── input/
│   │   │   └── PerDisplayInputRouter.java   # Per-display IInputManager + Linux /dev/uhid auto-fallback
│   │   ├── ipc/
│   │   │   ├── BridgeProtocol.java          # Binder v4; mirror helper/protocol/BridgeProtocol.kt
│   │   │   ├── BridgeBinderService.java     # Fail-closed caller UID + APK signing SHA-256 verified Binder
│   │   │   ├── HelperClientBridge.java      # Binder handshake & zero-roundtrip scene JSON push
│   │   │   └── DaemonControlSocket.java     # Single-instance @io.github.lengsukq.opaldesk.daemon.ctl socket
│   │   ├── platform/                        # Thin Android hidden-API reflection adapters (isolated from core logic)
│   │   ├── input/Uhid*.java, util/SimpleJson.java  # UHID reports and JSON support
│   │   ├── plugin/sdk/                      # Trusted extension contracts, versioned per plugin ID
│   │   └── stream/                          # OpalCast v2 sessions, projection leases & media transport
│   └── test/                                # JUnit 4 JVM unit tests (zero Android device required)
│
├── helper/                                  # Kotlin / JVM 21 + Jetpack Compose Foundation host APK (:helper)
│   ├── src/io/github/lengsukq/opaldesk/
│   │   ├── MainActivity.kt                  # Universal Compositor Console & pool/input tuning
│   │   ├── DesktopActivity.kt               # Fullscreen immersive workstation on Display 0 + keyboard shortcuts
│   │   ├── ExternalDesktopActivity.kt       # Automatic USB-C / HDMI external monitor workstation
│   │   ├── BridgeClient.kt / BridgeService.kt / BridgeProvider.kt
│   │   ├── compositor/
│   │   │   ├── OpalCompositorWorkspace.kt   # Shared 120fps multi-window canvas, integrated chrome, Dock & Exposé
│   │   │   ├── WindowSurfaceHost.kt         # TextureView SurfaceTexture lifecycle, input mapping & hibernate card
│   │   │   └── AppCatalogRepository.kt      # Async launcher catalog & LruCache icons
│   │   ├── protocol/                        # BridgeProtocol.kt & CompositorModels.kt
│   │   ├── ui/                              # Vendor-neutral OpalPrimitives.kt & 4-channel ActivationModal.kt
│   │   └── adb/                             # 3-tier Wireless ADB, mDNS, Shizuku & Root-to-Shell bootstrap
│   └── test/                                # JUnit 4 JVM unit tests
│
├── receiver/                                # Standalone Android OpalCast APK (:receiver; API 21+)
├── macos/OpalDeskMac/                       # SwiftPM: OpalDeskCore and native OpalDeskMac UI
├── site/cast/                               # Web receiver and shared Windows frontend
├── windows/                                 # Tauri shell and staging scripts; do not edit generated dist/
├── plugins/                                 # Official signed code plugins, not community resource packs
└── shared/                                  # Shared sources, wire fixtures and data-only resource packs
```

---

## 3. Coding, UI & Git Conventions

- **Zero Vendor Coupling in `:helper`**: Build UI components exclusively on `androidx.compose.foundation` + `OpalPrimitives.kt`. Do **not** introduce `com.miui.*` reflection, MIUI AppOps, or Material3 dependencies not declared in `helper/build.gradle.kts`.
- **Testable Core**: Keep `CompositorEngine`, `VirtualDisplayPool`, `DisplayGeometryUtil`, and `CompositorGeometry` free of hard Android Binder singletons so every new windowing feature ships with deterministic JUnit 4 tests.
- **Security**: Never bypass `BridgeBuildConfig.EXPECTED_HELPER_CERT_SHA256` verification, never weaken `AdbProcessRunner.isAllowedLocalHost()`, and never execute the daemon loop as `uid=0`.

---

## 4. Build, Test & Live Device Deployment Commands

**Local Clean Code Gate:** On each new clone, run `sh scripts/install-git-hooks.sh` (Python 3.9+ and Git Bash on Windows). The versioned pre-commit hook checks the exact staged tree (including the 799-line limit, warnings from 700 lines, architecture and staged diff whitespace); pre-push runs the full CI gate against the outgoing commit trees, not the dirty worktree. The GitHub workflow calls the same `python3 scripts/clean-code-gate.py full` entry point. Resolve failures before committing or pushing; never bypass the hooks with `--no-verify` or weaken the limits/baselines just to pass. Split oversized modules by responsibility. Run `python3 scripts/clean-code-gate.py quick` for an early working-tree check. Existing custom hooks must be integrated rather than overwritten. These checks do not build or publish a release.

**Preview release gate:** Revision builds (`r<N>`) are local-only by default. Building a Release APK does not authorize publishing it. Do not create/push release tags, GitHub releases (including prereleases), trigger release CI, or upload to Google Drive without explicit authorization for that channel. Do not automatically commit/push source code on a local-build-only request. Build only the requested product and report its verified local artifact path. See [build and channel boundaries](docs/DEVELOPMENT.md). Maintainer checkouts may additionally have the Git-ignored `.agents/skills/opaldesk-release-upload/SKILL.md`; it is not part of a fresh clone.

```bash
# 1. Run JVM tests. A release signing key is not required for ordinary Debug work.
./gradlew :bridge:test :helper:testDebugUnitTest :receiver:testDebugUnitTest

# 2. Assemble Debug APKs (auto-compiles :bridge:dexBridgeJar into helper assets/opaldesk.jar)
./gradlew :helper:assembleDebug :receiver:assembleDebug

# 3. Only on an authorized test device: install the host and start its daemon
./scripts/dev-deploy.sh --logs
```
