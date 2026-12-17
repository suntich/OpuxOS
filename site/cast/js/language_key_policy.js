import { messageArguments } from './language_priority.js';

// All current, known ordinary keys are eligible. Keep security decisions and
// action confirmations in compiled dictionaries, including newly added keys.
const TRUSTED_NAMESPACE = /^(tofu|activate|auth|permissions?|credential|security|install|language|call)\./i;
const TRUSTED_ACTION = /(?:confirm|permission|credential|password|passphrase|token|fingerprint|cert(?:ificate)?|trust|auth|pair|install|uninstall|apk|delete|erase|deny|denied|reset|revoke|command|(?:^|\.)adb|usbForward|usbHandshake|privac|sensitivity|consent|quit|shutdown|danger|otp|dial|sms|sendText|reboot|approve|blackout|camera|microphone|clipboard|wakePhone|closeAll|disconnect|removeDevice)/i;
// Both toolbar variants share these labels. Keep remote actions and the local exit path native.
const TRUSTED_CONTROLS = /^(?:stage\.(?:exitAppFs|hiddenExit|fsExit|fsEntered|closeWindow|mic|cam|screenshot|record)|cast\.(?:toolbarVisibleHint|localMic|localRecording|record|screenshot)|standalone\.reload|companion\.(?:share(?:Incoming|Accept|Reject)|openLink)|common\.(?:close|cancel|clear|send)$)/;
const TRUSTED_EXACT = new Set(['quick.restore', 'quick.restoreHint', 'quick.cancel', 'fm.renamePrompt', 'fm.mkdirPrompt']);
const TRUSTED_COPY = /(?:SHA-256|fingerprint|password|pairing (?:code|request)|this cannot be undone|private key|credential|command above|adb forward|give .* permission|grant .* permission|trusted device)/i;
const NUMERIC_ARGUMENTS = new Set(['count', 'max', 'remaining', 'min', 'mbps', 'w', 'h', 'dpi', 'userId']);
const NUMBER_BY_KEY = new Set(['companion.bleBattery:pct', 'fm.openingProgress:pct', 'fm.uploadingProgress:pct',
  'fm.apkUploadingProgress:pct', 'fm.downloadingProgress:pct']);

function argumentType(key, argument) {
  return NUMERIC_ARGUMENTS.has(argument) || NUMBER_BY_KEY.has(`${key}:${argument}`) ? 'number' : 'string';
}

export function buildLanguageKeySchema(dictionary) {
  const keys = Object.create(null);
  for (const [key, english] of Object.entries(dictionary)) {
    if (TRUSTED_EXACT.has(key) || TRUSTED_NAMESPACE.test(key) || TRUSTED_ACTION.test(key) ||
        TRUSTED_CONTROLS.test(key) || TRUSTED_COPY.test(english)) continue;
    const names = messageArguments(english);
    if (names === null) continue;
    const argumentsByName = Object.fromEntries(names.map((name) => [name, argumentType(key, name)]));
    keys[key] = Object.freeze({ english, arguments: Object.freeze(argumentsByName) });
  }
  return Object.freeze(keys);
}
