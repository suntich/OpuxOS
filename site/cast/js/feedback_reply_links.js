import { validatedWebLink } from './host_file_invitation.js';
import { t } from './i18n.js';

const CANDIDATE = /(?<![A-Za-z0-9_./+@%:-])https?:\/\/(?:(?![,;]https?:\/\/|\]\()[^\s<>"“”‘’「」『』《》【】（），。！？；：、…])+/giu;

function withoutProseSuffix(raw) {
  let text = raw.replace(/[.,;!?']+$/, '');
  while (text.endsWith(')') || text.endsWith(']')) {
    const closing = text.at(-1);
    const opening = closing === ')' ? '(' : '[';
    if (text.split(opening).length >= text.split(closing).length) break;
    text = text.slice(0, -1);
  }
  return text;
}

export function feedbackReplyLinks(text) {
  const links = [];
  for (const match of text.matchAll(CANDIDATE)) {
    if (text[match.index + match[0].length] === '…') continue; // Truncated by the feedback worker.
    const label = withoutProseSuffix(match[0]);
    const authority = label.slice(label.indexOf('//') + 2).split(/[/?#]/, 1)[0];
    if (!authority || /@|:$/.test(authority) || /\p{Cf}|%(?![\da-f]{2})/iu.test(label)) continue;
    const url = validatedWebLink(label);
    if (url) links.push({ start: match.index, label, url });
  }
  return links;
}

// Keep Windows in the current WebView; the native command revalidates and opens the system browser.
function makeLink({ label, url }, controller) {
  const link = document.createElement('a');
  link.textContent = label;
  if (controller.desktop.enabled) {
    link.setAttribute('role', 'link');
    link.tabIndex = 0;
    link.onclick = async () => {
      try {
        await controller.desktop.invoke('open_shared_web_link', { url });
      } catch {
        controller.showToast(t('diag.replyLinkFail'));
      }
    };
    link.onkeydown = event => {
      if (event.key === 'Enter' && !event.repeat) {
        event.preventDefault();
        link.click();
      }
    };
  } else {
    link.href = url;
    link.target = '_blank';
    link.rel = 'noopener noreferrer';
  }
  return link;
}

export function renderFeedbackReply(target, note, controller) {
  const text = t('diag.devReplyPrefix', { note });
  const links = feedbackReplyLinks(text);
  target.textContent = links.length ? '' : text;
  if (!links.length) return;

  let cursor = 0;
  for (const link of links) {
    target.append(text.slice(cursor, link.start), makeLink(link, controller));
    cursor = link.start + link.label.length;
  }
  target.append(text.slice(cursor));
}
