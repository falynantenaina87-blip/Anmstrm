export type TransferRole = 'SENDER' | 'RECEIVER';
export type TransferConnectionMode = 'HOTSPOT' | 'WIFI';

export interface TransferQrPayload {
  v: 1;
  role: TransferRole;
  mode: TransferConnectionMode;
  ip: string;
  port: number;
  token: string;
  ssid?: string;
  password?: string;
  deviceName?: string;
}

export const TRANSFER_QR_PREFIX = 'ASTF1|';
export const TRANSFER_DEFAULT_PORT = 45880;
export const TRANSFER_SOCKET_BUFFER_BYTES = 1024 * 1024;
export const TRANSFER_STREAM_CHUNK_BYTES = 256 * 1024;

const SAFE_NAME_RE = /[^a-zA-Z0-9._-]/g;
const IPV4_RE = /^((25[0-5]|2[0-4]\d|[01]?\d\d?)\.){3}(25[0-5]|2[0-4]\d|[01]?\d\d?)$/;

export function sanitizeTransferEpisodeKey(raw: string): string {
  return raw.trim().replace(SAFE_NAME_RE, '_').replace(/\.{2,}/g, '__').slice(0, 120) || 'episode';
}

export function sanitizeTransferExtension(raw: string): string {
  const clean = raw.trim().toLowerCase().replace(/^\./, '');
  if (clean === 'mp4' || clean === 'ts' || clean === 'mkv' || clean === 'webm' || clean === 'm4v') {
    return clean;
  }
  return 'mp4';
}

export function buildSafeTransferFileName(episodeKey: string, ext: string): string {
  return `${sanitizeTransferEpisodeKey(episodeKey)}.${sanitizeTransferExtension(ext)}`;
}

export function isValidIpv4(ip: string): boolean {
  return IPV4_RE.test(ip.trim());
}

export function generateSessionToken(bytes: number = 18): string {
  const arr = new Uint8Array(bytes);
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(arr);
  } else {
    for (let i = 0; i < bytes; i++) {
      arr[i] = Math.floor(Math.random() * 256);
    }
  }
  let binary = '';
  for (let i = 0; i < arr.length; i++) binary += String.fromCharCode(arr[i]);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function toBase64Url(input: string): string {
  const utf8 = new TextEncoder().encode(input);
  let binary = '';
  for (let i = 0; i < utf8.length; i++) binary += String.fromCharCode(utf8[i]);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function fromBase64Url(encoded: string): string {
  const pad = encoded.length % 4 === 0 ? '' : '='.repeat(4 - (encoded.length % 4));
  const b64 = encoded.replace(/-/g, '+').replace(/_/g, '/') + pad;
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

export function encodeTransferQrPayload(payload: TransferQrPayload): string {
  return `${TRANSFER_QR_PREFIX}${toBase64Url(JSON.stringify(payload))}`;
}

export function decodeTransferQrPayload(raw: string): TransferQrPayload | null {
  const trimmed = raw.trim();
  if (!trimmed.startsWith(TRANSFER_QR_PREFIX)) return null;
  const encoded = trimmed.slice(TRANSFER_QR_PREFIX.length);
  if (!encoded || encoded.length > 4096) return null;
  try {
    const parsed = JSON.parse(fromBase64Url(encoded)) as Partial<TransferQrPayload>;
    const validRole = parsed.role === 'SENDER' || parsed.role === 'RECEIVER';
    const validMode = parsed.mode === 'HOTSPOT' || parsed.mode === 'WIFI';
    const validPort =
      typeof parsed.port === 'number' &&
      Number.isInteger(parsed.port) &&
      parsed.port >= 1024 &&
      parsed.port <= 65535;
    const validToken = typeof parsed.token === 'string' && parsed.token.length >= 16 && parsed.token.length <= 128;
    const validIp = typeof parsed.ip === 'string' && isValidIpv4(parsed.ip);
    if (!validRole || !validMode || !validPort || !validToken || !validIp) {
      return null;
    }
    return {
      v: 1,
      role: parsed.role as TransferRole,
      mode: parsed.mode as TransferConnectionMode,
      ip: parsed.ip as string,
      port: parsed.port as number,
      token: parsed.token as string,
      ssid: typeof parsed.ssid === 'string' ? parsed.ssid : '',
      password: typeof parsed.password === 'string' ? parsed.password : '',
      deviceName: typeof parsed.deviceName === 'string' ? parsed.deviceName : ''
    };
  } catch {
    return null;
  }
}

export function formatTransferBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 o';
  const kb = 1024;
  const mb = kb * 1024;
  const gb = mb * 1024;
  if (bytes >= gb) return `${(bytes / gb).toFixed(2)} Go`;
  if (bytes >= mb) return `${(bytes / mb).toFixed(1)} Mo`;
  if (bytes >= kb) return `${Math.round(bytes / kb)} Ko`;
  return `${Math.round(bytes)} o`;
}

export function formatTransferSpeed(bytesPerSec: number): string {
  if (!Number.isFinite(bytesPerSec) || bytesPerSec <= 0) return '—';
  const mbps = bytesPerSec / (1024 * 1024);
  if (mbps >= 1) return `${mbps.toFixed(1)} Mo/s`;
  return `${Math.round(bytesPerSec / 1024)} Ko/s`;
}

export function formatTransferEta(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) return '—';
  if (seconds < 60) return `${Math.round(seconds)}s`;
  const min = Math.floor(seconds / 60);
  const sec = Math.round(seconds % 60);
  if (min < 60) return `${min}m ${String(sec).padStart(2, '0')}s`;
  return `${Math.floor(min / 60)}h ${String(min % 60).padStart(2, '0')}m`;
}
