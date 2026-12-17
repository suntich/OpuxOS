import { communityLanguageCoverage, getActiveLocale, getLanguagePriority, getTrustedNativeLanguage, setLanguagePriority, onLocaleChange } from './i18n.js';
import { canonicalLanguage } from './language_priority.js';
import {
  availableLanguageSamples, reloadLanguagePacks, getInstalledLanguagePacks,
  installSampleLanguage, manageInstalledLanguage, getLanguagePackStorageError, discardInvalidLanguagePacks,
  importLanguagePack, approvedLanguageImportConfigured,
} from './language_pack_store.js';

const COPY = {
  en: {
    title: 'Languages & fallback', trigger: 'Languages…', priorities: ['First language', 'Second language', 'Third language'],
    none: 'Not set', system: 'Follow system languages', labels: 'Enter a language tag such as zh-Hant or ja',
    description: 'Missing translations use the next language in this order. Built-in wording is used for confirmations.',
    samples: 'Bundled sample translations', install: 'Install', installed: 'Installed language packs',
    enabled: 'Enabled', disabled: 'Disabled', remove: 'Remove', disable: 'Disable', enable: 'Enable',
    close: 'Done', save: 'Apply priority', custom: 'Add a language tag', import: 'Import signed pack',
    bad: 'Check the language tags. Enter each language only once.', failed: 'Could not complete that change.',
    partial: 'Partial translation', removeBad: 'Remove unreadable packs', busy: 'Verifying…',
  },
  zh: {
    title: '语言与回退顺序', trigger: '语言…', priorities: ['第一语言', '第二语言', '第三语言'],
    none: '未设置', system: '跟随系统语言', labels: '输入语言标签，例如 zh-Hant 或 ja',
    description: '缺少词条时按顺序尝试下一语言，重要确认始终显示内置文案。',
    samples: '内置翻译示例', install: '安装', installed: '已安装语言包',
    enabled: '已启用', disabled: '已禁用', remove: '卸载', disable: '禁用', enable: '启用',
    close: '完成', save: '应用顺序', custom: '添加语言标签', import: '导入签名包',
    bad: '请检查语言标签，且不要重复选择。', failed: '未能完成此操作。',
    partial: '部分翻译', removeBad: '清理不可读取的包', busy: '正在验证…',
  },
};
const copy = () => COPY[getActiveLocale() === 'zh-CN' ? 'zh' : 'en'];

function node(tag, text = '', className = '') {
  const element = document.createElement(tag);
  element.textContent = text;
  if (className) element.className = className;
  return element;
}

function button(text, action, className = 'pill-btn') {
  const element = node('button', text, className);
  element.type = 'button';
  element.addEventListener('click', action);
  return element;
}

export function mountLanguageCenter(legacySelect, applyNativeLanguage = () => {}) {
  if (!legacySelect || document.getElementById('languageCenter')) return;
  const dialog = node('dialog', '', 'language-center');
  dialog.id = 'languageCenter';
  dialog.setAttribute('aria-labelledby', 'language-center-title');
  const body = node('div', '', 'language-center-body');
  const status = node('p', '', 'language-center-status');
  status.setAttribute('role', 'status');
  status.setAttribute('aria-live', 'polite');
  let busy = false;
  let drafts = null;
  const trigger = button(copy().trigger, async () => {
    drafts = getLanguagePriority();
    render();
    dialog.showModal();
    await reloadLanguagePacks();
    if (dialog.open) render();
  });
  trigger.setAttribute('aria-haspopup', 'dialog');
  legacySelect.after(trigger);
  dialog.append(body, status);
  document.body.append(dialog);

  function render() {
    const labels = copy();
    const title = node('h2', labels.title);
    title.id = 'language-center-title';
    body.replaceChildren(title, node('p', labels.description));
    renderPriority(body, labels);
    renderPacks(body, labels);
    body.append(button(labels.close, () => dialog.close()));
  }

  function renderPriority(parent, labels) {
    const fields = node('div', '', 'language-priority-fields');
    const suggestions = node('datalist');
    suggestions.id = 'language-center-tags';
    const languages = new Map([['en', 'English'], ['zh-CN', '简体中文']]);
    for (const {pack} of getInstalledLanguagePacks()) languages.set(pack.content.locale, pack.content.nativeName);
    for (const [tag, label] of languages) {
      const entry = node('option');
      entry.value = tag;
      entry.label = label;
      suggestions.append(entry);
    }
    fields.append(suggestions);
    labels.priorities.forEach((name, index) => {
      const label = node('label', name);
      const field = node('input');
      field.value = drafts[index] || '';
      field.placeholder = labels.none;
      field.maxLength = 35;
      field.setAttribute('list', suggestions.id);
      field.autocapitalize = 'off';
      label.append(field);
      field.addEventListener('input', () => { drafts[index] = field.value; });
      fields.append(label);
    });
    parent.append(fields, button(labels.save, () => savePriority(labels)),
      button(labels.system, () => {
        drafts = [];
        savePriority(labels);
        render();
      }));
  }

  function savePriority(labels) {
    const raw = drafts.map((item) => item?.trim()).filter(Boolean);
    const tags = raw.map(canonicalLanguage);
    if (tags.includes(null) || new Set(tags).size !== tags.length) {
      status.textContent = labels.bad;
      return;
    }
    try { setLanguagePriority(tags); applyNativeLanguage(getTrustedNativeLanguage()); status.textContent = ''; }
    catch { status.textContent = labels.failed; }
  }

  function renderPacks(parent, labels) {
    const rows = getInstalledLanguagePacks();
    parent.append(node('h3', labels.samples));
    for (const sample of availableLanguageSamples.filter(({id}) => !rows.some(({pack}) => pack.id === id))) {
      const row = node('div', '', 'language-pack-row');
      row.append(node('span', sample.label), button(labels.install, () => perform(() => installSampleLanguage(sample.id))));
      parent.append(row);
    }
    parent.append(node('h3', labels.installed));
    for (const row of rows) {
      const pack = row.pack;
      const element = node('div', '', 'language-pack-row');
      const coverage = communityLanguageCoverage(pack);
      const summary = node('span', `${pack.content.nativeName} · ${coverage.available}/${coverage.total} · ${row.enabled ? labels.enabled : labels.disabled}`);
      summary.title = `${labels.partial} · ${pack.publisher}`;
      summary.dir = 'auto';
      element.append(summary, button(row.enabled ? labels.disable : labels.enable,
        () => perform(() => manageInstalledLanguage(pack.id, row.enabled ? 'disable' : 'enable'))),
        button(labels.remove, () => perform(() => manageInstalledLanguage(pack.id, 'remove'))));
      parent.append(element);
    }
    if (getLanguagePackStorageError()) parent.append(button(labels.removeBad, () => perform(discardInvalidLanguagePacks)));
    if (approvedLanguageImportConfigured()) {
      const label = node('label', labels.import);
      const field = node('input');
      field.type = 'file';
      field.accept = '.opalpack';
      field.addEventListener('change', () => perform(() => importLanguagePack(field.files?.[0])));
      label.append(field);
      parent.append(label);
    }
  }

  async function perform(action) {
    if (busy) return;
    busy = true;
    status.textContent = copy().busy;
    body.inert = true;
    try {
      await action();
      status.textContent = '';
      if (dialog.open) render();
    } catch {
      status.textContent = copy().failed;
    } finally {
      busy = false;
      body.inert = false;
    }
  }

  onLocaleChange(() => { trigger.textContent = copy().trigger; });

}
