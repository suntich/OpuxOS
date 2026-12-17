import assert from 'node:assert/strict';
import test from 'node:test';
import { feedbackReplyLinks, renderFeedbackReply } from '../js/feedback_reply_links.js';

const release = 'https://github.com/Su163/OpalDesk/releases/tag/beta-v1.0.43-r4';
const apk = 'https://github.com/Su163/OpalDesk/releases/download/beta-v1.0.43-r4/v1.0.43-r4-OpalDesk.apk';

test('preserves multiple visible URLs, brackets, query strings and original offsets', () => {
  assert.deepEqual(feedbackReplyLinks('[' + release + '](javascript:alert(1))').map(x => x.url), [release]);
  const other = 'http://[::1]:8080/path(a)?x=1&y=2#ok';
  const text = '✅ 请升级（' + apk + '）。另见 (' + other + '),' + release + '！';
  const links = feedbackReplyLinks(text);
  assert.deepEqual(links.map(link => link.url), [apk, other, release]);
  for (const { start, label } of links) assert.equal(text.slice(start, start + label.length), label);
});

test('non-web schemes, bad authorities, hidden formatting and truncated URLs stay literal', () => {
  for (const value of [
    'javascript:alert(1)', 'file:///tmp/test', 'intent://mail', 'custom:https://example.com',
    'mailto:test@example.com', 'https:///example.com', 'https://user:pass@example.com',
    'http://example.com:99999', 'http://example.com:/a', 'https://bad\\file',
    'https://example.com/%zz', 'https://example.com/a\u202Eevil', 'https://example.com/path…',
  ]) assert.deepEqual(feedbackReplyLinks(value), [], value);
});

test('only user activation opens a validated destination; markup is never interpreted', async t => {
  const original = globalThis.document;
  t.after(() => { if (original === undefined) delete globalThis.document; else globalThis.document = original; });
  const children = [], calls = [], messages = [];
  globalThis.document = {
    createElement(tag) {
      assert.equal(tag, 'a');
      return { setAttribute(name, value) { this[name] = value; }, click() { return this.onclick(); } };
    },
  };
  const desktop = { enabled: true, invoke(...args) { calls.push(args); } };
  const controller = { desktop, showToast: msg => messages.push(msg) };
  const target = { append(...args) { children.push(...args); } };
  const note = '<img onerror=oops> 请升级：' + apk + '，另见 ' + release + '。';
  renderFeedbackReply(target, note, controller);
  assert.ok(children.map(x => x.textContent ?? x).join('').endsWith(note));
  assert.deepEqual(calls, []);
  const links = children.filter(x => x.role === 'link');
  assert.equal(links.length, 2);
  await links[0].click();
  links[1].onkeydown({ key: 'Enter', preventDefault() {} });
  assert.deepEqual(calls, [
    ['open_shared_web_link', { url: apk }],
    ['open_shared_web_link', { url: release }],
  ]);
  desktop.invoke = () => { throw Error('No browser'); };
  await links[0].click();
  assert.equal(messages.length, 1);
});
