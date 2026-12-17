# OpalDesk data-only resource packs · v1

Resource packs add declarative desktop/Dock components, themes or translation data.
They are not official protocol plugins, APKs, APK resource overlays or archives.
No resource pack is handed to the bridge, application class loader or daemon.
These files must not contain scripts, HTML, native code, custom network routes,
filesystem paths, raw Intent values, or executable extensions.

## Signed envelope and catalog

Envelope JSON fields (no extra keys): `schemaVersion: 1`, `keyId`, `payload`, `signature`.
Payload and signature are canonical padded standard Base64. The signed message is
the ASCII domain line (including the newline), then the exact UTF-8 payload bytes:

- `OpalDeskResourcePack/1\n` for a pack.
- `OpalDeskResourceCatalog/1\n` for a catalog.

Signature is ECDSA P-256/SHA-256 encoded as two 32-byte big-endian integers, r then s.
The host supplies trusted SPKI public keys independently of the catalog. Format
limits are 512 KiB envelope, 360 KiB payload, 12 levels of JSON nesting and
40,000 tokens. Integers are exact and extra/duplicate structure keys fail closed.

Pack payload fields: `schemaVersion`, `id` (namespaced lowercase ID), `type`,
`versionCode` (monotonic integer 1–999,999,999), `channel` (stable or beta),
`targets` (android-host, android-cast, mac, windows, web), `title`,
`description`, `publisher`, `content`. Schema/version/target changes are explicit;
only schema 1 is accepted. Use a stable ID per resource and never reuse a version
with different package bytes.

Catalog payload fields: `schemaVersion`, `sequence`, `entries`, `revoked`.
An entry repeats pack metadata (except `content` and `schemaVersion`), plus
`size` and `sha256` of the exact envelope and canonical
`path: packs/<id>/<versionCode>.opalpack`. Revocations are `{id, versionCode}`
and cumulative. Refresh from a build-configured HTTPS directory; the client
does not follow redirects. A 304 uses the previous verified bytes. Network and
validation errors do not discard a valid offline catalog. Current build does not
configure a production origin/key.

### Supported content

- `component`: `components` with 1–24 declarations. Every item declares
  `id,title,template,placements,bindings,action,accent`. Templates `metric`
  and `paired_metrics` use one or two distinct bindings from `clock,date,battery`
  and action `none`. `shortcut` is desktop-only, has no bindings and requests
  `launch_app`, `launch_group` or `open_settings`. The user selects a target
  at placement time; the pack cannot name apps, task groups or URLs.
- `theme`: `accent,glass,icons`. Accents are one of
  default/violet/teal/rose/amber/graphite; glass minimal/balanced/frosted;
  icons classic/round/solid/duo. Host applies only after a user action.
- `language`: `locale,nativeName,messages`. Locale is a valid BCP 47 tag
  without extensions. Messages are nonblank plain text with optional named
  `{argument}` placeholders, or `{"arg":"count","forms":{"other":"{count} items"}}`.
  Supported forms are the CLDR cardinal categories; `other` is required. Each
  client enforces its built-in argument spec and does not allow packs to replace
  privileged prompts, nor interpret text as markup or native format strings.

## Author and review flow

For a community submission, maintain an independent repository of plain JSON
payloads, previews/screenshots, license and changelog. Submit its immutable commit
and proposed ID/version to the catalog maintainers. The catalog builder checks IDs,
target and capability scope, size, schema and translations before human review.
Use an independent resource signer; do not give authors the directory signing
key or reuse the official projection plugin key. Pin the production public keys
and source in the app only after review. The bundled fixture private key is
ephemeral and never committed.

`python3 scripts/resource-packs-samples.py` prepares four isolated example packs
and a signed fixture catalog for tests or authoring exercises. Its random
ephemeral key means this is **not** a byte-for-byte regeneration of shipped files;
keep the committed sample envelope/pin bytes stable across upgrades or retain
older authorized exact digests for installed samples. Bundled fixture trust is
restricted to exact SHA-256 hashes from the app's asset pins, never broad trust
in the test signer. To inspect a sample payload decode the base64 `payload`
field; it is readable JSON. Installing and activating samples require explicit
user choice and no projection engine.

App-private storage verifies the envelope again after restart. Install stages the
new verified state before replacing the old pointer; previous accepted pack bytes
are retained for a local rollback, without lowering the installed version floor.
Revoked versions never activate; their removal from a future index is rejected.
Disabling or uninstalling does not rewrite workspaces; the layout layer owns
missing-resource placeholders and preserves user placement/configuration.

For an integrated Android build, supply both Gradle properties
`-PopalResourcePackOrigin=https://<approved-origin>/<directory>/`
and `-PopalResourcePackPublicAnchor=<key-id>=<padded-base64-SPKI-DER>`.
These are public configuration inputs only. Do not supply a private key.
Wire `AndroidResourcePacks.configure` before opening installed resources.
The two empty default values disable remote downloads. The network verifier
only has the separately configured public key; fixture keys are bundled-only.

The namespace `opaldesk.sample.*` belongs to the built-in fixture catalog.
Remote catalogs cannot publish entries or revocations in that namespace.
