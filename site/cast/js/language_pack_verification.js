import { canonicalLanguage, messageArguments } from './language_priority.js';

export const MAX_PACK_BYTES = 512 * 1024;
const MAX_PAYLOAD_BYTES = 360 * 1024;
const ALL_TARGETS = ['android-host', 'android-cast', 'mac', 'windows', 'web'];
const PLURALS = ['zero', 'one', 'two', 'few', 'many', 'other'];
const NAME = /^[a-zA-Z][a-zA-Z0-9_]{0,47}$/;
const PACK_ID = /^[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+$/;
const TERM = /^[a-zA-Z][a-zA-Z0-9_.-]{1,159}$/;
const CONTROL = /[\u0000-\u0009\u000b-\u001f\u007f-\u009f\u202a-\u202e\u2066-\u2069]/;
const UTF8 = new TextDecoder('utf-8', { fatal: true });
const ENCODER = new TextEncoder();
const DOMAIN = ENCODER.encode('OpalDeskResourcePack/1\n');
const isObject = (value) => value && Object.getPrototypeOf(value) === Object.prototype;

function assert(condition, reason = 'Invalid language resource') {
  if (!condition) throw new Error(reason);
}

function fields(object, names) {
  assert(isObject(object) && Object.keys(object).length === names.length &&
    names.every((name) => Object.hasOwn(object, name)));
}

function plain(value, max, optional = false) {
  assert(typeof value === 'string' && value.length <= max && (optional || value.trim()) && !CONTROL.test(value));
  return value;
}

function bytes(encoded, max) {
  assert(typeof encoded === 'string' && encoded.length <= Math.ceil(max / 3) * 4);
  const raw = atob(encoded);
  assert(raw.length <= max && btoa(raw) === encoded);
  return Uint8Array.from(raw, (char) => char.charCodeAt(0));
}

function json(data, max) {
  assert(data.byteLength > 0 && data.byteLength <= max);
  const source = UTF8.decode(data);
  // Walk structure before materializing the object: JSON.parse silently loses duplicate keys.
  const token = /"(?:[^"\\\u0000-\u001f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"|[{}\[\],:]|-?(?:0|[1-9]\d*)|true|false|null|[\x20\t\r\n]+/gy;
  let cursor = 0;
  let lookahead;
  let count = 0;
  function take() {
    while (cursor < source.length) {
      token.lastIndex = cursor;
      const match = token.exec(source);
      assert(match && ++count <= 80_000);
      cursor = token.lastIndex;
      if (match[0].trim()) return match[0];
    }
    return undefined;
  }
  function next() { lookahead = take(); }
  function expect(value) { assert(lookahead === value); next(); }
  function visit(depth) {
    assert(depth < 12 && lookahead);
    if (lookahead === '{') {
      next();
      const keys = new Set();
      if (lookahead !== '}') {
        while (true) {
          assert(lookahead?.startsWith('"'));
          const key = JSON.parse(lookahead);
          assert(!keys.has(key));
          keys.add(key);
          next();
          expect(':');
          visit(depth + 1);
          if (lookahead !== ',') break;
          next();
        }
      }
      expect('}');
    } else if (lookahead === '[') {
      next();
      if (lookahead !== ']') {
        while (true) {
          visit(depth + 1);
          if (lookahead !== ',') break;
          next();
        }
      }
      expect(']');
    } else {
      assert(!/^[\]}:,]$/.test(lookahead));
      next();
    }
  }
  next();
  assert(lookahead === '{');
  visit(0);
  assert(lookahead === undefined);
  return JSON.parse(source);
}

function validateMessage(value) {
  if (typeof value === 'string') {
    assert(messageArguments(plain(value, 2048)) !== null && !/[<>]/.test(value));
    return;
  }
  fields(value, ['arg', 'forms']);
  assert(NAME.test(plain(value.arg, 48)) && isObject(value.forms) && Object.hasOwn(value.forms, 'other'));
  for (const [category, form] of Object.entries(value.forms)) {
    assert(PLURALS.includes(category) && messageArguments(plain(form, 2048)) !== null && !/[<>]/.test(form));
  }
  Object.freeze(value.forms);
  Object.freeze(value);
}

function parsePayload(payload, target) {
  const pack = json(payload, MAX_PAYLOAD_BYTES);
  fields(pack, ['schemaVersion', 'id', 'type', 'versionCode', 'channel', 'targets', 'title', 'description', 'publisher', 'content']);
  assert(pack.schemaVersion === 1 && PACK_ID.test(plain(pack.id, 80)) && pack.type === 'language');
  assert(Number.isSafeInteger(pack.versionCode) && pack.versionCode >= 1 && pack.versionCode <= 999_999_999);
  assert(pack.channel === 'stable' || pack.channel === 'beta');
  assert(Array.isArray(pack.targets) && new Set(pack.targets).size === pack.targets.length &&
    pack.targets.every((item) => ALL_TARGETS.includes(item)) && pack.targets.includes(target));
  plain(pack.title, 80);
  plain(pack.description, 320, true);
  plain(pack.publisher, 80);
  fields(pack.content, ['locale', 'nativeName', 'messages']);
  const locale = canonicalLanguage(pack.content.locale);
  assert(locale && isObject(pack.content.messages));
  plain(pack.content.nativeName, 56);
  const entries = Object.entries(pack.content.messages);
  assert(entries.length > 0 && entries.length <= 8000);
  for (const [key, value] of entries) {
    assert(TERM.test(key));
    validateMessage(value);
  }
  Object.freeze(pack.targets);
  Object.freeze(pack.content.messages);
  return Object.freeze({ ...pack, content: Object.freeze({ ...pack.content, locale }) });
}

export async function verifyLanguageEnvelope(raw, { anchors, pinned = {}, target, subtle = globalThis.crypto?.subtle }) {
  assert(subtle, 'Verified resources require a secure context');
  const frame = json(raw, MAX_PACK_BYTES);
  fields(frame, ['schemaVersion', 'keyId', 'payload', 'signature']);
  assert(frame.schemaVersion === 1 && typeof frame.keyId === 'string' && Object.hasOwn(anchors, frame.keyId),
    'Untrusted language resource key');
  const digest = Array.from(new Uint8Array(await subtle.digest('SHA-256', raw)), (byte) => byte.toString(16).padStart(2, '0')).join('');
  if (Object.hasOwn(pinned, frame.keyId)) assert(pinned[frame.keyId].includes(digest), 'Not a bundled sample');
  const payload = bytes(frame.payload, MAX_PAYLOAD_BYTES);
  const signature = bytes(frame.signature, 64);
  assert(signature.length === 64);
  const anchor = await subtle.importKey('spki', bytes(anchors[frame.keyId], 180),
    { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  const signed = new Uint8Array(DOMAIN.length + payload.length);
  signed.set(DOMAIN);
  signed.set(payload, DOMAIN.length);
  assert(await subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, anchor, signature, signed), 'Invalid language resource signature');
  return { pack: parsePayload(payload, target), digest };
}
