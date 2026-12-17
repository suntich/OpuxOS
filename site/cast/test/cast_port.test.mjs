import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { castInputPort, parseCastPort, formatEndpointAuthority } from '../js/endpoint.js';
import { buildStandaloneWindowQuery } from '../js/desktop_bridge_policy.js';

test('shared TCP destination cases and IPv6 authorities', () => {
  const path = new URL('../../../shared/opalcast/test-vectors/cast-ports.tsv', import.meta.url);
  for (const row of readFileSync(path, 'utf8').split(/\r?\n/)) {
    if (!row || row.startsWith('#')) continue;
    const [value, expected] = row.split('\t');
    const port = expected === 'invalid' ? null : Number(expected);
    assert.equal(parseCastPort(value === 'absent' ? undefined : value), port, row);
    assert.equal(castInputPort(value === 'absent' ? undefined : { value }), port, row);
  }
  for (const host of ['2001:db8::1', '[2001:db8::1]']) {
    assert.equal(formatEndpointAuthority(host, 65535), '[2001:db8::1]:65535');
  }
});

test('standalone USB query marks only a resolved ADB forward', () => {
  const query = usbLocalPort => new URLSearchParams(buildStandaloneWindowQuery({ transport: 'usb', port: 32100, usbLocalPort }));
  assert.equal(query(19878).get('portSource'), 'adb-forward');
  assert.equal(query(19878).get('port'), '19878');
  assert.equal(query().get('portSource'), null);
  assert.equal(query().get('port'), '32100');
  assert.throws(() => query(0), RangeError);
});
