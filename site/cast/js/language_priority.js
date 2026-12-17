export const PRIORITY_KEY = 'opalcast-language-priority-v1';
export const MAX_LANGUAGE_PRIORITY = 3;

export function canonicalLanguage(tag) {
  if (typeof tag !== 'string' || !/^[A-Za-z0-9-]{2,35}$/.test(tag)) return null;
  try {
    const locale = new Intl.Locale(tag);
    return locale.baseName === locale.toString() ? locale.baseName : null;
  } catch {
    return null;
  }
}

export function normalizeLanguagePriority(values) {
  if (!Array.isArray(values)) return [];
  return [...new Set(values.slice(0, 24).map(canonicalLanguage).filter(Boolean))].slice(0, MAX_LANGUAGE_PRIORITY);
}

export function compatibleLanguageKeys(tag) {
  const canonical = canonicalLanguage(tag);
  if (!canonical) return [];
  const locale = new Intl.Locale(canonical);
  const script = locale.maximize().script;
  const scriptSpecific = script ? `${locale.language}-${script}` : locale.language;
  const bareIsCompatible = new Intl.Locale(locale.language).maximize().script === script;
  return [...new Set([canonical, scriptSpecific, ...(bareIsCompatible ? [locale.language] : [])])];
}

export function textDirection(tag) {
  const locale = new Intl.Locale(canonicalLanguage(tag) || 'en');
  return locale.getTextInfo?.().direction ?? locale.textInfo?.direction ??
    (['Arab', 'Hebr', 'Syrc', 'Thaa', 'Nkoo', 'Adlm', 'Rohg'].includes(locale.maximize().script) ? 'rtl' : 'ltr');
}

const PLACEHOLDER = /\{([a-zA-Z][a-zA-Z0-9_]{0,47})\}/g;

export function messageArguments(value) {
  if (typeof value !== 'string' || !value.trim() || value.length > 2048) return null;
  const found = [...value.matchAll(PLACEHOLDER)].map((match) => match[1]);
  if (found.length > 16 || /[{}]/.test(value.replace(PLACEHOLDER, ''))) return null;
  return [...new Set(found)].sort();
}

export function compatibleMessage(value, original, params, locale, argumentTypes = null) {
  const expected = messageArguments(original);
  if (!expected) return null;
  let template = value;
  let pluralArgument;
  if (value && typeof value === 'object') {
    const number = params?.[value.arg];
    if (!expected.includes(value.arg) || typeof number !== 'number' || !Number.isFinite(number)) return null;
    template = value.forms[new Intl.PluralRules(locale).select(number)] || value.forms.other;
    if (argumentTypes && argumentTypes[value.arg] !== 'number') return null;
    pluralArgument = value.arg;
  }
  const actual = messageArguments(template);
  if (!actual || JSON.stringify(actual) !== JSON.stringify(expected)) return null;
  if (actual.some((key) => {
    const parameter = Object.hasOwn(params || {}, key) ? params[key] : undefined;
    const kind = argumentTypes?.[key];
    if (kind === 'number' || key === pluralArgument) return typeof parameter !== 'number' || !Number.isFinite(parameter);
    if (kind === 'string') return typeof parameter !== 'string';
    return typeof parameter !== 'string' && (typeof parameter !== 'number' || !Number.isFinite(parameter));
  })) return null;
  return template;
}
