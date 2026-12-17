/**
 * Zero-dependency ES Module i18n engine for OpalDesk Web Cast & Windows Tauri clients.
 * Follows `docs/I18N_SPEC.md`:
 *  - Built-in fallback: English and Simplified Chinese.
 *  - Optional verified packs supply approved descriptive keys only.
 *  - Saved preferences try up to three ordered language tags before built-in fallback.
 */

import {
  PRIORITY_KEY, compatibleLanguageKeys, compatibleMessage, messageArguments, normalizeLanguagePriority, textDirection,
} from './language_priority.js';
import { buildLanguageKeySchema } from './language_key_policy.js';
import { getInstalledLanguagePacks, LANGUAGE_PACKS_KEY, onLanguagePacksChange, reloadLanguagePacks } from './language_pack_store.js';
import { frameRateLocales } from './locales/frame_rate.js';
import { workspaceQuickLocales } from './locales/workspace_quick.js';
import enDict from './locales/en.js';
import zhCnDict from './locales/zh-CN.js';

export const LANG_SYSTEM = 'system';
export const LANG_EN = 'en';
export const LANG_ZH_CN = 'zh-CN';
export const STORAGE_LANGUAGE_PREF = 'opaldesk-cast-lang-v1';

const nativeTray = {
  en: {
    'nativeTray.showMain': 'Show OpalCast Console',
    'nativeTray.showToolbar': 'Show cast toolbar',
    'nativeTray.openFiles': 'Phone Files',
    'nativeTray.openStorage': 'Storage Analyzer',
  },
  'zh-CN': {
    'nativeTray.showMain': '显示 OpalCast 控制台',
    'nativeTray.showToolbar': '显示投屏工具栏',
    'nativeTray.openFiles': '手机文件管理',
    'nativeTray.openStorage': '存储空间分析',
  },
};

export const LOCALE_DICTS = Object.freeze({
  [LANG_EN]: Object.freeze({ ...enDict, ...workspaceQuickLocales.en, ...frameRateLocales.en, ...nativeTray.en }),
  [LANG_ZH_CN]: Object.freeze({ ...zhCnDict, ...workspaceQuickLocales['zh-CN'], ...frameRateLocales['zh-CN'], ...nativeTray['zh-CN'] }),
});

export const COMMUNITY_LANGUAGE_SCHEMA = buildLanguageKeySchema(LOCALE_DICTS[LANG_EN]);

const SMS_REJECT_TEMPLATES = Object.freeze({
  [LANG_EN]: Object.freeze([
    "I'm in a meeting right now. I'll call you back shortly.",
    "Can't talk right now. I'll get back to you soon.",
    'Please send me a message instead. Thanks!',
  ]),
  [LANG_ZH_CN]: Object.freeze([
    '我现在正在开会，稍后给您回电。',
    '正在忙，暂时不方便接听，稍后联系您。',
    '请发消息联系，谢谢。',
  ]),
});

const listeners = new Set();
let cachedPref = null;
let cachedLocale = null;
let cachedPriority;
let watchingResources = false;

export function watchLanguageResources() {
  if (watchingResources) return;
  watchingResources = true;
  void reloadLanguagePacks();
  globalThis.addEventListener?.('languagechange', () => {
    cachedLocale = null;
    notifyLocaleChange();
  });
  globalThis.addEventListener?.('storage', (event) => {
    if (event.key === LANGUAGE_PACKS_KEY) void reloadLanguagePacks();
    if (event.key === PRIORITY_KEY) {
      try { setLanguagePriority(JSON.parse(event.newValue || '[]'), { persist: false }); }
      catch { setLanguagePriority([], { persist: false }); }
    }
  });
}

export function getLanguagePriority() {
  if (cachedPriority === undefined) {
    cachedPriority = null;
    try {
      const raw = globalThis.localStorage?.getItem(PRIORITY_KEY);
      if (raw !== null && raw !== undefined && raw.length < 512) {
        cachedPriority = normalizeLanguagePriority(JSON.parse(raw));
      }
    } catch {
      // An invalid preference must never prevent loading built-in messages.
    }
  }
  if (cachedPriority !== null) return [...cachedPriority];
  const previous = getLanguagePref();
  return previous === LANG_SYSTEM ? [] : [previous];
}

export function setLanguagePriority(values, { persist = true } = {}) {
  const next = normalizeLanguagePriority(values);
  if (persist) globalThis.localStorage?.setItem(PRIORITY_KEY, JSON.stringify(next));
  cachedPriority = next;
  notifyLocaleChange();
  return [...cachedPriority];
}

function notifyLocaleChange() {
  for (const callback of listeners) {
    try { callback(getActiveLocale(), getLanguagePref()); }
    catch { /* Keep independent views responsive if a view fails to rerender. */ }
  }
}

onLanguagePacksChange(notifyLocaleChange);

export function getDisplayLanguage() {
  return getLanguagePriority()[0] || readSystemLanguages().map((tag) => compatibleLanguageKeys(tag)[0]).find(Boolean) ||
    getActiveLocale();
}

function languageCandidates() {
  const priority = getLanguagePriority();
  return priority.length ? priority : normalizeLanguagePriority(readSystemLanguages());
}

export function getTrustedNativeLanguage() {
  const priority = getLanguagePriority();
  return priority.length ? priority.map(builtinFor).find(Boolean) || getLanguagePref() : LANG_SYSTEM;
}

function builtinFor(tag) {
  const probes = compatibleLanguageKeys(tag);
  if (probes.includes(LANG_EN)) return LANG_EN;
  if (probes.includes(LANG_ZH_CN) || probes.includes('zh-Hans')) return LANG_ZH_CN;
  return null;
}

function communityNamespace() {
  return globalThis.__TAURI__ || globalThis.__TAURI_INTERNALS__ ? 'windows' : 'web';
}
export function communityLanguageCoverage(pack) {
  const english = LOCALE_DICTS[LANG_EN];
  const keys = Object.keys(COMMUNITY_LANGUAGE_SCHEMA);
  const dictionary = pack.content.messages;
  const available = keys.filter((key) => {
    const term = `${communityNamespace()}.${key}`;
    if (!Object.hasOwn(dictionary, term)) return false;
    const entry = dictionary[term];
    const expected = JSON.stringify(messageArguments(english[key]));
    const templates = typeof entry === 'string' ? [entry] : Object.values(entry.forms);
    return templates.every((template) => JSON.stringify(messageArguments(template)) === expected);
  }).length;
  return { available, total: keys.length };
}
function translateCommunity(tag, key, params, original) {
  if (!Object.hasOwn(COMMUNITY_LANGUAGE_SCHEMA, key)) return null;
  const target = communityNamespace();
  const rows = getInstalledLanguagePacks().filter((row) => row.enabled);
  for (const compatible of compatibleLanguageKeys(tag)) {
    for (const { pack } of rows.filter((row) => row.pack.content.locale === compatible)
      .sort((a, b) => b.pack.versionCode - a.pack.versionCode || a.pack.id.localeCompare(b.pack.id))) {
      const dictionary = pack.content.messages;
      const term = `${target}.${key}`;
      if (!Object.hasOwn(dictionary, term)) continue;
      const translation = compatibleMessage(dictionary[term], original, params, compatible,
        COMMUNITY_LANGUAGE_SCHEMA[key].arguments);
      if (translation !== null) {
        const safeParams = Object.fromEntries(Object.entries(params || {}).map(([name, value]) =>
          [name, typeof value === 'string' ? '\u2068' + value + '\u2069' : value]));
        return { text: formatMessage(translation, safeParams), locale: compatible };
      }
    }
  }
  return null;
}

function readSystemLanguages() {
  const nav = globalThis.navigator;
  if (!nav) return [];
  if (Array.isArray(nav.languages) && nav.languages.length > 0) {
    return nav.languages.filter((item) => typeof item === 'string' && item.trim().length > 0);
  }
  if (typeof nav.language === 'string' && nav.language.trim().length > 0) {
    return [nav.language];
  }
  return [];
}

function readStoredPref() {
  try {
    return globalThis.localStorage?.getItem(STORAGE_LANGUAGE_PREF) || '';
  } catch {
    return '';
  }
}

function writeStoredPref(pref) {
  try {
    globalThis.localStorage?.setItem(STORAGE_LANGUAGE_PREF, pref);
  } catch {
    // Ignore storage quota or private-mode restrictions
  }
}

/**
 * Normalizes a user or persisted language preference into `'system' | 'zh-CN' | 'en'`.
 */
export function normalizeLanguagePref(raw) {
  const cleaned = String(raw ?? '').trim();
  if (!cleaned) return LANG_SYSTEM;
  const lower = cleaned.toLowerCase().replace(/_/g, '-');
  if (lower === LANG_SYSTEM) return LANG_SYSTEM;
  if (lower === 'zh' || lower === 'zh-cn' || lower === 'zh-hans' || lower.startsWith('zh-hans-')) {
    return LANG_ZH_CN;
  }
  if (lower === 'en' || lower.startsWith('en-')) {
    return LANG_EN;
  }
  return LANG_SYSTEM;
}

/**
 * Resolves the effective locale (`'zh-CN'` or `'en'`) from a preference and system language tags.
 */
export function resolveLocale(pref = LANG_SYSTEM, systemLanguages = readSystemLanguages()) {
  const normalized = normalizeLanguagePref(pref);
  if (normalized === LANG_ZH_CN) return LANG_ZH_CN;
  if (normalized === LANG_EN) return LANG_EN;

  const tags = Array.isArray(systemLanguages)
    ? systemLanguages
    : typeof systemLanguages === 'string' && systemLanguages.trim()
      ? [systemLanguages]
      : [];

  const hasChinese = tags.some((tag) => {
    const normTag = String(tag ?? '').trim().toLowerCase().replace(/_/g, '-');
    return normTag === 'zh' || normTag.startsWith('zh-');
  });
  return hasChinese ? LANG_ZH_CN : LANG_EN;
}

/**
 * Interpolates `{key}` placeholders in a message template.
 */
export function formatMessage(template, params = null) {
  const raw = String(template ?? '');
  if (!params || typeof params !== 'object') return raw;
  return raw.replace(/\{([a-zA-Z0-9_]+)\}/g, (match, key) => {
    if (Object.prototype.hasOwnProperty.call(params, key) && params[key] !== undefined && params[key] !== null) {
      return String(params[key]);
    }
    return match;
  });
}

export function getLanguagePref() {
  if (cachedPref === null) {
    cachedPref = normalizeLanguagePref(readStoredPref());
  }
  return cachedPref;
}

export function getActiveLocale() {
  if (cachedLocale === null) {
    cachedLocale = resolveLocale(getLanguagePref());
  }
  return cachedLocale;
}

export function setLanguagePref(pref, { persist = true, notify = true, systemLanguages } = {}) {
  const nextPref = normalizeLanguagePref(pref);
  const nextLocale = resolveLocale(nextPref, systemLanguages);
  const changed = nextPref !== cachedPref || nextLocale !== cachedLocale;
  cachedPref = nextPref;
  cachedLocale = nextLocale;
  if (persist) {
    writeStoredPref(nextPref);
  }
  if (notify && changed) {
    for (const cb of listeners) {
      try {
        cb(nextLocale, nextPref);
      } catch {
        // Isolate subscriber errors
      }
    }
  }
  return nextLocale;
}

export function onLocaleChange(cb) {
  if (typeof cb !== 'function') return () => {};
  listeners.add(cb);
  return () => listeners.delete(cb);
}

/**
 * Translates a dictionary key for the active locale (or an optional explicit locale),
 * falling back to English (`en`) and then the raw key itself.
 */
export function t(key, params = null, localeOverride = null) {
  return localizedText(key, params, localeOverride).text;
}

function localizedText(key, params, localeOverride) {
  const english = LOCALE_DICTS[LANG_EN];
  if (!Object.hasOwn(english, key)) return { text: key, locale: LANG_EN };
  const original = english[key];
  const primary = localeOverride ? [localeOverride] : languageCandidates();
  for (const tag of primary) {
    const overlay = translateCommunity(tag, key, params, original);
    if (overlay !== null) return overlay;
    const builtIn = builtinFor(tag);
    if (builtIn && Object.hasOwn(LOCALE_DICTS[builtIn], key)) {
      return { text: formatMessage(LOCALE_DICTS[builtIn][key], params), locale: builtIn };
    }
  }
  const fallback = localeOverride ? resolveLocale(localeOverride, []) : getActiveLocale();
  const builtIn = LOCALE_DICTS[fallback];
  return Object.hasOwn(builtIn, key) ?
    { text: formatMessage(builtIn[key], params), locale: fallback } :
    { text: formatMessage(original, params), locale: LANG_EN };
}

/**
 * Applies `data-i18n`, `data-i18n-placeholder`, `data-i18n-title`, `data-i18n-aria`,
 * and `data-i18n-content` attributes across `root` (defaults to `document`).
 */
export function applyDocumentI18n(root = globalThis.document) {
  if (!root || typeof root.querySelectorAll !== 'function') return;
  const locale = getDisplayLanguage();
  if (root.documentElement) {
    root.documentElement.lang = locale;
    root.documentElement.dir = textDirection(locale);
  }

  for (const el of root.querySelectorAll('[data-i18n]')) {
    const key = el.getAttribute('data-i18n');
    if (key) {
      const translated = localizedText(key, null, null);
      el.textContent = translated.text;
      el.setAttribute('lang', translated.locale);
      el.setAttribute('dir', 'auto');
    }
  }
  for (const el of root.querySelectorAll('[data-i18n-placeholder]')) {
    const key = el.getAttribute('data-i18n-placeholder');
    if (key) el.setAttribute('placeholder', t(key));
  }
  for (const el of root.querySelectorAll('[data-i18n-title]')) {
    const key = el.getAttribute('data-i18n-title');
    if (key) el.setAttribute('title', t(key));
  }
  for (const el of root.querySelectorAll('[data-i18n-aria]')) {
    const key = el.getAttribute('data-i18n-aria');
    if (key) el.setAttribute('aria-label', t(key));
  }
  for (const el of root.querySelectorAll('meta[name="description"][data-i18n-content]')) {
    const key = el.getAttribute('data-i18n-content');
    if (key) el.setAttribute('content', t(key));
  }
}

export function getSmsRejectTemplates(locale = getActiveLocale()) {
  const resolved = resolveLocale(locale, []);
  return SMS_REJECT_TEMPLATES[resolved] || SMS_REJECT_TEMPLATES[LANG_EN];
}
