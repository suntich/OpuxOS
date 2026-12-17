import { t } from './i18n.js';
import { renderFeedbackReply } from './feedback_reply_links.js';

const HALF_HOUR = 30 * 60 * 1000;
const CLOSED_WINDOW = 7 * 24 * 60 * 60 * 1000;
const TERMINAL = new Set(['resolved', 'ignored', 'fixed_in_version']);
const $ = (id) => document.getElementById(id);

function owned(record) {
  return !record.fromCodeLookup && !record.summary?.startsWith('通过反馈码 #') &&
    /^[0-9a-f]{32}$/i.test(record.eventId);
}

export function hasPendingFeedback(records, now) {
  return records.some((row) => owned(row) && (!TERMINAL.has(row.status) ||
    (row.closedAtMs > 0 && now >= row.closedAtMs && now - row.closedAtMs <= CLOSED_WINDOW)));
}

const unread = (row) => owned(row) && row.replyUnread && Boolean(row.replyNote);

// Main Tauri window only. Native storage owns read receipts and enforces the six-hour closed-ticket cadence.
export class FeedbackReplyInbox {
  constructor(controller) {
    this.controller = controller;
    this.timer = null;
    this.focus = () => this.check();
  }

  start() {
    window.addEventListener('focus', this.focus);
    window.addEventListener('pagehide', () => {
      window.removeEventListener('focus', this.focus);
      clearInterval(this.timer);
    }, { once: true });
    this.check();
  }

  check() {
    this.update();
    if (this.timer != null) void this.controller.refreshFeedbackStatuses(false);
  }

  update() {
    const { records = [], statusSyncConfigured } = this.controller.feedbackState;
    const pending = statusSyncConfigured && hasPendingFeedback(records, Date.now());
    if (pending && this.timer == null) this.timer = setInterval(() => this.check(), HALF_HOUR);
    if (!pending && this.timer != null) {
      clearInterval(this.timer);
      this.timer = null;
    }
    const banner = $('feedbackUnreadBtn');
    if (!banner) return;
    const replies = records.filter(unread);
    banner.hidden = !replies.length;
    banner.textContent = replies.length ? t('diag.unreadCount', { count: replies.length }) : '';
    banner.onclick = replies.length ? () => this.open(replies[0]) : null;
  }

  appendUnreadAction(card, record) {
    if (!unread(record)) return;
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'mini-btn';
    button.textContent = t('diag.unreadReply');
    button.onclick = () => this.open(record);
    card.appendChild(button);
  }

  async open(record) {
    const dialog = $('feedbackReplyDialog');
    if (!dialog || dialog.open || !unread(record)) return;
    $('feedbackReplyTitle').textContent = '#' + record.shortCode;
    $('feedbackReplySummary').textContent = record.summary;
    renderFeedbackReply($('feedbackReplyNote'), record.replyNote, this.controller);
    dialog.showModal();
    try {
      this.controller.feedbackState.records = await this.controller.desktop.markFeedbackReplyRead(record);
      this.controller.renderFeedbackRecords();
    } catch {
      this.controller.showToast(t('diag.syncFailToast'));
    }
  }
}
