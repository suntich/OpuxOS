/** RFC 3986 authority: IPv6 literals require brackets; IPv4 and hostnames do not. */
export function formatEndpointAuthority(host, port) {
  const value = String(host ?? '').trim();
  const unwrapped = value.startsWith('[') && value.endsWith(']') ? value.slice(1, -1) : value;
  return `${unwrapped.includes(':') ? '[' + unwrapped + ']' : unwrapped}:${port}`;
}

export const DEFAULT_CAST_PORT = 19878;

export function parseCastPort(value = DEFAULT_CAST_PORT) {
  if (typeof value === 'string' && /^[0-9]+$/.test(value)) value = Number(value);
  return Number.isInteger(value) && value > 0 && value <= 65535 ? value : null;
}

export function castInputPort(input) {
  return parseCastPort(input?.value?.trim());
}

export function requireCastPort(value) {
  const port = parseCastPort(value);
  if (port === null) throw new RangeError('Invalid cast port (1–65535)');
  return port;
}

export function setStandalonePort(params, target, usbLocalPort) {
  const forwarded = target.transport === 'usb' && usbLocalPort != null;
  params.set('port', String(requireCastPort(forwarded ? usbLocalPort : target.port)));
  if (forwarded) params.set('portSource', 'adb-forward');
}
