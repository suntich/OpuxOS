import assert from 'node:assert/strict';
import test from 'node:test';
import { FeedbackReplyInbox, hasPendingFeedback } from '../js/feedback_reply_inbox.js';

const report = { eventId: 'a'.repeat(32), shortCode: 'AAAAAAAA', status: 'open', summary: 'Private logs' };

test('only owned pending records and a bounded grace period can schedule a check', () => {
  assert.equal(hasPendingFeedback([], 1000), false);
  assert.equal(hasPendingFeedback([report], 1000), true);
  assert.equal(hasPendingFeedback([{ ...report, fromCodeLookup: true }], 1000), false);
  assert.equal(hasPendingFeedback([{ ...report, eventId: 'AAAAAAAA' }], 1000), false);
  const closed = { ...report, closedAtMs: 900, status: 'resolved' };
  assert.equal(hasPendingFeedback([closed], 1000), true);
  assert.equal(hasPendingFeedback([closed], 901 + 7 * 86400000), false);
});

test('inbox only renders a generic badge, opens the exact reply as text and acknowledges it once', async () => {
  const elements = Object.fromEntries([
    'feedbackUnreadBtn', 'feedbackReplyDialog', 'feedbackReplyTitle', 'feedbackReplySummary', 'feedbackReplyNote',
  ].map(id => [id, {}]));
  const previous = globalThis.document;
  globalThis.document = { getElementById: id => elements[id] };
  try {
    const item = { ...report, replyId: '66', replyUnread: true, replyNote: '<b>Hello</b>' };
    const calls = [];
    const controller = {
      feedbackState: { records: [{ ...item, fromCodeLookup: true }, item] },
      desktop: { async markFeedbackReplyRead(record) {
        calls.push(record);
        return [{ ...record, replyUnread: false }];
      } },
      renderFeedbackRecords() { inbox.update(); },
    };
    const inbox = new FeedbackReplyInbox(controller);
    elements.feedbackReplyDialog.showModal = function () { this.open = true; };
    inbox.update();
    inbox.update();
    assert.equal(elements.feedbackUnreadBtn.hidden, false);
    assert.equal(calls.length, 0);
    assert.doesNotMatch(elements.feedbackUnreadBtn.textContent, /Private|Hello|AAAAAAAA/);
    await elements.feedbackUnreadBtn.onclick();
    assert.deepEqual(calls, [item]);
    assert.equal(elements.feedbackReplyTitle.textContent, '#AAAAAAAA');
    assert.equal(elements.feedbackReplySummary.textContent, report.summary);
    assert.match(elements.feedbackReplyNote.textContent, /<b>Hello<\/b>/);
    assert.equal(elements.feedbackUnreadBtn.hidden, true);
  } finally {
    if (previous === undefined) delete globalThis.document;
    else globalThis.document = previous;
  }
});
