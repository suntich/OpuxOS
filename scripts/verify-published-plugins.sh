#!/usr/bin/env bash
# Verify the exact public assets that an official host will download.
# No credentials are sent to the asset servers; this never publishes anything.
set -euo pipefail
cd "$(dirname "$0")/.."
CHANNEL=stable
if [[ "${1:-}" == "--channel" ]]; then
  CHANNEL="${2:?Specify stable or beta}"
  shift 2
fi
IDS=(moonlight ipv6)
ARGS=()
if [[ "${1:-}" == "--only" ]]; then
  IDS=("${2:?Specify the target plugin}")
  ARGS=(--only "$2")
  shift 2
fi
ROOT_URL=$(python3 -B -c '
import runpy, sys
channels = runpy.run_path("scripts/plugin-channels.py")["CHANNELS"]
if sys.argv[1] not in channels: sys.exit("Unknown plugin channel")
repo, branch, path = channels[sys.argv[1]][:3]
print(f"https://raw.githubusercontent.com/{repo}/{branch}/{path}")
' "$CHANNEL")
PINNED_KEY="$(cat plugins/official-public-key.txt)"
export ORG_GRADLE_PROJECT_officialPluginPublicKey="${ORG_GRADLE_PROJECT_officialPluginPublicKey:-$PINNED_KEY}"
if [[ "$ORG_GRADLE_PROJECT_officialPluginPublicKey" != "$PINNED_KEY" ]]; then
  echo "Official plugin public key differs from the repository trust anchor" >&2
  exit 1
fi
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
umask 077
printf '%s' "$ORG_GRADLE_PROJECT_officialPluginPublicKey" | openssl base64 -d -A > "$TMP/public.der"
openssl pkey -pubin -inform DER -in "$TMP/public.der" -out "$TMP/public.pem"
openssl ec -pubin -in "$TMP/public.pem" -noout

download() {
  curl --fail --silent --show-error --location --max-redirs 5 \
    --proto '=https' --proto-redir '=https' --connect-timeout 15 --max-time 120 \
    --max-filesize "$3" --output "$2" "$1"
}
for id in "${IDS[@]}"; do
  limit=$(python3 -B -c '
import runpy, sys
policy = runpy.run_path("scripts/plugin-policy.py")["POLICY"]
if sys.argv[1] not in policy: sys.exit("Unknown official plugin")
print(policy[sys.argv[1]]["maxDownloadBytes"])
' "$id")
  name="opaldesk-$id.oplugin"
  url="$ROOT_URL/$id/$name"
  ARGS+=("--$id" "$TMP/$name")
  echo "Verifying publicly downloadable $CHANNEL $id package and signed manifest"
  download "$url" "$TMP/$name" "$limit"
  download "$url.manifest" "$TMP/$name.manifest" 2048
done
python3 scripts/verify-official-plugin-artifacts.py --channel "$CHANNEL" --verify-trust-key --core bridge/build/libs/opaldesk.jar \
  "${ARGS[@]}" \
  --key "$TMP/public.pem" "$@"
