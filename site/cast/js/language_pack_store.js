import { verifyLanguageEnvelope, MAX_PACK_BYTES } from './language_pack_verification.js';
import { RESOURCE_LANGUAGE_PUBLIC_KEYS } from './resource_language_trust.js';
import { LANGUAGE_SAMPLES } from './locales/resource_samples/language_samples.js';

export const LANGUAGE_PACKS_KEY = 'opalcast-verified-language-packs-v1';
const MAX_PACKS = 5;
const MAX_FLOORS = 64;
const STORAGE_LIMIT = 3 * 1024 * 1024;
const encoder = new TextEncoder();
const sampleAnchors = Object.freeze({ [LANGUAGE_SAMPLES.keyId]: LANGUAGE_SAMPLES.publicKey });
const sampleDigests = Object.freeze({ [LANGUAGE_SAMPLES.keyId]: LANGUAGE_SAMPLES.fixtures.map(({digest}) => digest) });
const isWindows = () => Boolean(globalThis.__TAURI__ || globalThis.__TAURI_INTERNALS__);
const listeners = new Set();
const empty = () => ({ rows: [], floors: [] });
let active = [];
let errorMessage = '';
let queue = Promise.resolve();

const target = () => isWindows() ? 'windows' : 'web';
export const availableLanguageSamples = LANGUAGE_SAMPLES.fixtures.map(({id, label}) => ({id, label}));
export const approvedLanguageImportConfigured = () => Object.keys(RESOURCE_LANGUAGE_PUBLIC_KEYS).length > 0;

export function getInstalledLanguagePacks() { return [...active]; }
export function getLanguagePackStorageError() { return errorMessage; }
export function onLanguagePacksChange(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

function publish(rows, error = '') {
  active = rows;
  errorMessage = error;
  for (const listener of listeners) listener();
}

function serialize(work) {
  const task = queue.then(() => globalThis.navigator?.locks?.request ?
    globalThis.navigator.locks.request(LANGUAGE_PACKS_KEY, work) : work());
  queue = task.catch(() => {});
  return task;
}

function read() {
  const raw = localStorage.getItem(LANGUAGE_PACKS_KEY);
  if (raw === null) return empty();
  if (raw.length > STORAGE_LIMIT) throw new Error('Language pack storage limit exceeded');
  const state = JSON.parse(raw);
  if (!Array.isArray(state.rows) || state.rows.length > MAX_PACKS ||
      !Array.isArray(state.floors) || state.floors.length > MAX_FLOORS) throw new Error('Invalid language pack storage');
  return state;
}

async function checked(row) {
  if (typeof row?.envelope !== 'string' || row.envelope.length > MAX_PACK_BYTES || typeof row.enabled !== 'boolean') {
    throw new Error('Invalid stored language pack');
  }
  const bytes = encoder.encode(row.envelope);
  const config = row.source === 'sample'
    ? { anchors: sampleAnchors, pinned: sampleDigests }
    : { anchors: RESOURCE_LANGUAGE_PUBLIC_KEYS };
  const packet = await verifyLanguageEnvelope(bytes, { ...config, target: target() });
  if (packet.pack.channel !== 'stable') throw new Error('This client only accepts stable language packs');
  return { ...packet, enabled: row.enabled, source: row.source };
}

async function loadVerified(state) {
  const results = await Promise.allSettled(state.rows.map(checked));
  const rows = results.flatMap((result) => result.status === 'fulfilled' ? [result.value] : []);
  const unique = new Set(rows.map((row) => row.pack.id));
  if (unique.size !== rows.length) throw new Error('Duplicate stored language pack');
  publish(rows, rows.length === results.length ? '' : 'A stored language pack failed verification');
  return rows;
}

export function reloadLanguagePacks() {
  return serialize(async () => {
    try { await loadVerified(read()); }
    catch { publish([], 'Language storage could not be read'); }
  });
}

async function update(mutator) {
  return serialize(async () => {
    const state = read();
    await mutator(state);
    const raw = JSON.stringify(state);
    if (raw.length > STORAGE_LIMIT) throw new Error('Language pack storage limit exceeded');
    localStorage.setItem(LANGUAGE_PACKS_KEY, raw);
    await loadVerified(state);
  });
}

async function install(envelope, source) {
  const row = { envelope, source, enabled: true };
  const {pack, digest} = await checked(row);
  await update(async (state) => {
    const floorIndex = state.floors.findIndex(({id}) => id === pack.id);
    const floor = state.floors[floorIndex];
    if (floor && (pack.versionCode < floor.version || (pack.versionCode === floor.version && digest !== floor.digest))) {
      throw new Error('An older or altered language pack cannot replace a verified version');
    }
    const rows = await Promise.allSettled(state.rows.map(checked));
    const sameIndex = rows.findIndex((result) => result.status === 'fulfilled' && result.value.pack.id === pack.id);
    if (sameIndex >= 0) {
      const previous = rows[sameIndex].value;
      if (previous.pack.content.locale !== pack.content.locale) throw new Error('A language pack ID cannot change locale');
      row.enabled = state.rows[sameIndex].enabled;
      state.rows[sameIndex] = row;
    } else {
      if (state.rows.length >= MAX_PACKS) throw new Error('Language pack count limit reached');
      state.rows.push(row);
    }
    const newFloor = { id: pack.id, version: pack.versionCode, digest };
    if (floorIndex >= 0) state.floors[floorIndex] = newFloor;
    else {
      if (state.floors.length >= MAX_FLOORS) throw new Error('Language history limit reached');
      state.floors.push(newFloor);
    }
  });
}

export function installSampleLanguage(id) {
  const sample = LANGUAGE_SAMPLES.fixtures.find((entry) => entry.id === id);
  if (!sample) return Promise.reject(new Error('Unrecognized sample'));
  return install(sample.envelope, 'sample');
}

export async function importLanguagePack(file) {
  if (!approvedLanguageImportConfigured() || !file || file.size < 1 || file.size > MAX_PACK_BYTES) {
    throw new Error('Invalid signed language package or import disabled');
  }
  await install(new TextDecoder('utf-8', {fatal: true}).decode(await file.arrayBuffer()), 'import');
}

export function manageInstalledLanguage(id, operation) {
  return update(async (state) => {
    const matching = await Promise.allSettled(state.rows.map(checked));
    const index = matching.findIndex((result) => result.status === 'fulfilled' && result.value.pack.id === id);
    if (index < 0) return;
    if (operation === 'remove') state.rows.splice(index, 1);
    else if (operation === 'enable' || operation === 'disable') state.rows[index].enabled = operation === 'enable';
    else throw new Error('Unsupported language action');
  });
}

export function discardInvalidLanguagePacks() {
  return update(async (state) => {
    const verified = await Promise.allSettled(state.rows.map(checked));
    state.rows = state.rows.filter((_, index) => verified[index].status === 'fulfilled');
  });
}
