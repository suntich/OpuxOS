#!/usr/bin/env bash
# Verify official mode with an ephemeral key. Never publish these test artifacts.
set -euo pipefail
cd "$(dirname "$0")/.."
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
umask 077
openssl ecparam -name prime256v1 -genkey -noout -out "$TMP/test-key.pem"
export ORG_GRADLE_PROJECT_officialPluginPublicKey
ORG_GRADLE_PROJECT_officialPluginPublicKey="$(openssl pkey -in "$TMP/test-key.pem" -pubout -outform DER | openssl base64 -A)"
TASKS=(:bridge:test :bridge:testGameStreamEnetNative :bridge:dexBridgeJar :bridge:stageMoonlightPluginPayload :bridge:stageIpv6PluginPayload -PcarplayLab=true :carplay-lab:dexCarPlayLab -PiccoaLab=true :iccoa-lab:test :iccoa-lab:dexIccoaLab -PairplayLab=true :airplay-lab:test :airplay-lab:dexAirPlayLab)
HELPER_ARGS=()
VERIFY_ROOT=build/official-verification
DEVICE_SMOKE=0
KEEP_LAB=0
if [[ "${1:-}" == --keep-lab ]]; then
  KEEP_LAB=1
  shift
  if [[ $# -gt 0 && "$1" != --device ]]; then echo "Lab export requires a Debug build" >&2; exit 2; fi
fi
if [[ $# -gt 1 ]]; then echo "Unexpected arguments" >&2; exit 2; fi
case "${1:-}" in
  "") TASKS+=(:helper:testDebugUnitTest :helper:assembleDebug)
      HELPER_ARGS=(--helper "$VERIFY_ROOT/helper/outputs/apk/debug/helper-debug.apk") ;;
  --release) TASKS+=(:helper:testDebugUnitTest :helper:assembleRelease -PallowUnsignedRelease=true -PopalBuildBatch=official-verification)
      # The key in this build is temporary; never install or distribute this APK.
      ;;
  --bridge-only) echo "Verifying plugin payloads and daemon only (Helper excluded)" ;;
  --device) DEVICE_SMOKE=1
      TASKS+=(:bridge:dexPluginArtSmoke :helper:testDebugUnitTest :helper:assembleDebug)
      HELPER_ARGS=(--helper "$VERIFY_ROOT/helper/outputs/apk/debug/helper-debug.apk") ;;
  *) echo "Usage: $0 [--bridge-only|--release|[--keep-lab] [--device]]" >&2; exit 2 ;;
esac
bash scripts/verify-android.sh -PofficialPluginMode=official -PopalPluginVerification=true "${TASKS[@]}"
if [[ "${1:-}" == --release ]]; then
  # Gradle reports the exact output name in output-metadata.json, avoiding stale APKs.
  RELEASE_APK=$(python3 -c 'import json,pathlib; d=pathlib.Path("build/official-verification/helper/outputs/apk/release"); m=json.loads((d/"output-metadata.json").read_text()); assert len(m["elements"])==1; p=d/m["elements"][0]["outputFile"]; assert p.name.endswith("-unsigned.apk"), "Verification release must be unsigned"; print(p)')
  HELPER_ARGS=(--helper "$RELEASE_APK")
fi
python3 scripts/package-official-plugin.py --id moonlight --version-name 1.0.0 --abi arm64-v8a \
  --dex "$VERIFY_ROOT/bridge/plugins/moonlight/plugin.dex" --native "$VERIFY_ROOT/bridge/plugins/moonlight/libopal_enet.so" \
  --key "$TMP/test-key.pem" --output "$TMP/moonlight.oplugin"
python3 scripts/package-official-plugin.py --id ipv6 --version-name 1.0.0 --abi any \
  --dex "$VERIFY_ROOT/bridge/plugins/ipv6/plugin.dex" --key "$TMP/test-key.pem" --output "$TMP/ipv6.oplugin"
for id in carplay iccoa airplay; do
  version=$(python3 -c '
import json, pathlib, sys
plugin = json.loads((pathlib.Path("plugins") / sys.argv[1] / "plugin.json").read_text())
if plugin["id"] != sys.argv[1] or plugin["localOnly"] is not True:
    sys.exit("Invalid projection lab descriptor")
print(plugin["version"])' "$id")
  python3 scripts/package-official-plugin.py --id "$id" "--experimental-$id" --version-name "$version" --abi any \
    --dex "$VERIFY_ROOT/$id-lab/lab/dex/classes.dex" --key "$TMP/test-key.pem" --output "$TMP/$id.oplugin"
done
openssl pkey -in "$TMP/test-key.pem" -pubout -out "$TMP/test-public.pem"
python3 scripts/verify-official-plugin-artifacts.py --verify-trust-key --core "$VERIFY_ROOT/bridge/libs/opaldesk.jar" \
  --moonlight "$TMP/moonlight.oplugin" --ipv6 "$TMP/ipv6.oplugin" --carplay "$TMP/carplay.oplugin" --iccoa "$TMP/iccoa.oplugin" --airplay "$TMP/airplay.oplugin" --key "$TMP/test-public.pem" ${HELPER_ARGS[@]+"${HELPER_ARGS[@]}"}
if [[ "$DEVICE_SMOKE" == 1 ]]; then
  # adb requires a single explicitly connected device (or ANDROID_SERIAL). Only
  # temporary public artifacts are transferred; never install an APK or modify the real plugin store.
  adb get-state | grep -qx device
  REMOTE="$(adb shell mktemp -d /data/local/tmp/opaldesk-plugin-test.XXXXXX | tr -d '\r')"
  [[ "$REMOTE" =~ ^/data/local/tmp/opaldesk-plugin-test\.[A-Za-z0-9]+$ ]]
  trap 'adb shell rm -rf "$REMOTE" >/dev/null 2>&1 || true; rm -rf "$TMP"' EXIT
  adb push "$VERIFY_ROOT/bridge/libs/opaldesk.jar" "$REMOTE/core.jar"
  adb push "$VERIFY_ROOT/bridge/plugins/art-smoke/runner-dex.jar" "$REMOTE/runner.jar"
  for id in moonlight ipv6 carplay iccoa airplay; do adb push "$TMP/$id.oplugin" "$REMOTE/$id.oplugin"; done
  adb shell chmod 400 "$REMOTE/core.jar" "$REMOTE/runner.jar"
  adb shell "CLASSPATH=$REMOTE/core.jar:$REMOTE/runner.jar app_process /system/bin io.github.lengsukq.opaldesk.daemon.plugin.PluginArtSmoke $REMOTE" | tee "$TMP/art-smoke.log"
  grep -q "^ART_STORE_PASS " "$TMP/art-smoke.log"
  grep -q "^ART_MEDIA_PASS carplay " "$TMP/art-smoke.log"
  grep -q "^ART_MEDIA_PASS iccoa " "$TMP/art-smoke.log"
  grep -q "^ART_MEDIA_PASS airplay " "$TMP/art-smoke.log"
  for id in moonlight ipv6 carplay iccoa airplay; do grep -q "^ART_SMOKE_PASS $id " "$TMP/art-smoke.log"; done
fi
if [[ "$KEEP_LAB" == 1 ]]; then
  # Keep only the matched Debug client and projection packages. The signing key dies with TMP.
  LAB="$(mktemp -d build/projection-lab.XXXXXX)"
  cp "$VERIFY_ROOT/helper/outputs/apk/debug/helper-debug.apk" "$LAB/"
  for id in iccoa carplay; do
    cp "$TMP/$id.oplugin" "$TMP/$id.oplugin.manifest" "$LAB/"
    mkdir -p "$LAB/$id/vendor"
    cp "plugins/$id/vendor/"{LICENSE,NOTICE} "$LAB/$id/vendor/"
    cp "plugins/$id/THIRD-PARTY-NOTICES.md" "$LAB/$id/"
  done
  cp plugins/carplay/vendor/THIRD_PARTY_NOTICES.md "$LAB/carplay/vendor/"
  cp plugins/iccoa/README.md "$LAB/"
  cp plugins/carplay/{README,MIGRATION}.md "$LAB/carplay/"
  printf 'Local test only. Use this Debug APK with packages from this directory only. Never publish.\n' > "$LAB/LOCAL-ONLY.txt"
  (cd "$LAB" && shasum -a 256 *.apk *.oplugin *.manifest > SHA256SUMS)
  echo "Local projection lab: $LAB"
fi
