import 'dotenv/config';
import express from 'express';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { Readable } from 'node:stream';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const MOBILE_USER_AGENT =
  'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36';

const DECOY_KEYWORDS = [
  'vast',
  'vmap',
  'preroll',
  'postroll',
  'midroll',
  'doubleclick',
  'googlesyndication',
  'googleadservices',
  'imasdk',
  'blank.mp4',
  'empty.mp4',
  '1x1.',
  '/ads/',
  '/ad/',
  'ad_video',
  'adserver',
  'adservice',
  'popads',
  'popcash',
  'popunder',
  'adsterra',
  'exoclick',
  'juicyads',
  'propellerads',
  'hilltopads',
  'admaven',
  'ad-maven',
  'monetag',
  'clickadu',
  'highperformanceformat',
  'pubfuture',
  'vidazoo',
  'favicon',
  'trailer',
  'teaser',
  'sample.mp4'
];

const MIN_REAL_VIDEO_BYTES = 150_000;

type CanonicalQuality = '1080p' | '720p' | '480p' | '360p' | '240p';

interface RobotCandidateInput {
  id: string;
  nom_serveur: string;
  url_iframe: string;
  langue: string;
  qualite?: string;
}

interface DiscoveredMedia {
  url: string;
  qualities: CanonicalQuality[];
  isDirectFile: boolean;
  isAdaptive: boolean;
  contentLength?: number;
  referer?: string;
}

interface RobotResult {
  lecteurId: string;
  serverName: string;
  language: string;
  iframeUrl: string;
  streamUrl: string;
  qualities: CanonicalQuality[];
  isDirectFile: boolean;
  isAdaptive: boolean;
  contentLength?: number;
  reachable: boolean;
}

interface CookieEntry {
  cookies: Map<string, string>;
  updatedAt: number;
}

// Per-root-domain cookie jar to preserve Cloudflare cf_clearance & CDN session tokens across hops
const domainCookieJar = new Map<string, CookieEntry>();
const COOKIE_TTL_MS = 30 * 60 * 1000;

function extractRootDomain(host: string): string {
  const parts = host.toLowerCase().trim().split('.').filter(Boolean);
  if (parts.length >= 2) {
    return `${parts[parts.length - 2]}.${parts[parts.length - 1]}`;
  }
  return host.toLowerCase();
}

function storeResponseCookies(targetUrl: string, headers: Headers): void {
  try {
    const host = new URL(targetUrl).hostname;
    const root = extractRootDomain(host);
    if (!root) return;

    const getSetCookie = (headers as unknown as { getSetCookie?: () => string[] }).getSetCookie;
    const rawList =
      typeof getSetCookie === 'function'
        ? getSetCookie.call(headers)
        : headers.get('set-cookie')
        ? [headers.get('set-cookie') as string]
        : [];

    if (rawList.length === 0) return;

    const existing = domainCookieJar.get(root) || {
      cookies: new Map<string, string>(),
      updatedAt: Date.now()
    };
    existing.updatedAt = Date.now();

    for (const raw of rawList) {
      const firstPart = raw.split(';')[0]?.trim();
      if (!firstPart) continue;
      const eqIdx = firstPart.indexOf('=');
      if (eqIdx <= 0) continue;
      const name = firstPart.slice(0, eqIdx).trim();
      const val = firstPart.slice(eqIdx + 1).trim();
      if (name) {
        existing.cookies.set(name, val);
      }
    }
    domainCookieJar.set(root, existing);
  } catch {
    // Ignore cookie parse failure
  }
}

function getCookieHeaderForUrl(targetUrl: string): string {
  try {
    const host = new URL(targetUrl).hostname;
    const root = extractRootDomain(host);
    const entry = domainCookieJar.get(root);
    if (!entry) return '';
    if (Date.now() - entry.updatedAt > COOKIE_TTL_MS) {
      domainCookieJar.delete(root);
      return '';
    }
    const pairs: string[] = [];
    for (const [k, v] of entry.cookies.entries()) {
      pairs.push(`${k}=${v}`);
    }
    return pairs.join('; ');
  } catch {
    return '';
  }
}

export function isAllowedRemoteUrl(rawUrl: string): boolean {
  try {
    const parsed = new URL(rawUrl.trim());
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return false;
    }
    const host = parsed.hostname.toLowerCase();
    if (!host) return false;
    if (
      host === 'localhost' ||
      host === '0.0.0.0' ||
      host === '::1' ||
      host === '[::1]' ||
      host.endsWith('.local') ||
      host.endsWith('.internal')
    ) {
      return false;
    }
    // Block IPv4 private / loopback / link-local ranges
    const ipv4Match = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
    if (ipv4Match) {
      const a = Number(ipv4Match[1]);
      const b = Number(ipv4Match[2]);
      if (
        a === 127 ||
        a === 10 ||
        a === 0 ||
        (a === 169 && b === 254) ||
        (a === 172 && b >= 16 && b <= 31) ||
        (a === 192 && b === 168)
      ) {
        return false;
      }
    }
    if (host.startsWith('fc') || host.startsWith('fd') || host.startsWith('fe80')) {
      return false;
    }
    return true;
  } catch {
    return false;
  }
}

function normalizeUrl(raw: string): string {
  const clean = raw.trim();
  if (clean.startsWith('//')) return `https:${clean}`;
  return clean;
}

function isDirectDownloadableFile(url: string): boolean {
  const lower = url.toLowerCase().split('?')[0].split('#')[0];
  return (
    lower.endsWith('.mp4') ||
    lower.endsWith('.webm') ||
    lower.endsWith('.m4v') ||
    lower.endsWith('.mkv') ||
    lower.endsWith('.mov') ||
    url.toLowerCase().includes('mime=video') ||
    url.toLowerCase().includes('type=mp4') ||
    url.toLowerCase().includes('format=mp4') ||
    url.toLowerCase().includes('videoplayback')
  );
}

function isAdaptiveStream(url: string): boolean {
  const lower = url.toLowerCase();
  return (
    lower.includes('.m3u8') ||
    lower.includes('.mpd') ||
    lower.includes('master.txt') ||
    lower.includes('playlist.txt')
  );
}

function isLikelyStreamUrl(rawUrl: string): boolean {
  const lower = rawUrl.trim().toLowerCase();
  if (!lower.startsWith('http://') && !lower.startsWith('https://')) return false;
  if (DECOY_KEYWORDS.some(k => lower.includes(k))) return false;
  const pathPart = lower.split('?')[0].split('#')[0];
  if (
    /\.(js|css|png|jpg|jpeg|webp|woff2?|svg|vtt|srt|ico|gif|ts|m4s)$/i.test(pathPart)
  ) {
    return false;
  }
  return (
    isDirectDownloadableFile(lower) ||
    isAdaptiveStream(lower) ||
    lower.includes('/get_video')
  );
}

function mapHeightToBucket(height: number): CanonicalQuality {
  if (height >= 900) return '1080p';
  if (height >= 600) return '720p';
  if (height >= 420) return '480p';
  if (height >= 300) return '360p';
  return '240p';
}

function extractQualitiesFromText(text: string): CanonicalQuality[] {
  const found = new Set<CanonicalQuality>();
  const matches = text.matchAll(/(2160|1440|1080|720|480|360|240)p?\b/gi);
  for (const m of matches) {
    const h = Number(m[1]);
    if (Number.isFinite(h) && h > 0) {
      found.add(mapHeightToBucket(h));
    }
  }

  // VOE / Voembed quality suffixes in URL (e.g. jbcd9nkbexbz_n = 1080p, _l = 480p, _h = 720p)
  const voeMatch = text.match(/_(n|h|l|m|s)(?:\/index|-v\d|\.m3u8)/i);
  if (voeMatch) {
    const code = voeMatch[1].toLowerCase();
    if (code === 'n') {
      found.add('1080p');
      found.add('480p');
    } else if (code === 'h') {
      found.add('720p');
      found.add('480p');
    } else if (code === 'l') {
      found.add('480p');
      found.add('1080p');
    } else if (code === 'm' || code === 's') {
      found.add('360p');
    }
  }

  return sortQualitiesDesc(Array.from(found));
}

function sortQualitiesDesc(list: CanonicalQuality[]): CanonicalQuality[] {
  const order: Record<CanonicalQuality, number> = {
    '1080p': 0,
    '720p': 1,
    '480p': 2,
    '360p': 3,
    '240p': 4
  };
  return Array.from(new Set(list)).sort((a, b) => order[a] - order[b]);
}

function readJsQuotedString(text: string, openQuoteIdx: number): [string, number] | null {
  if (openQuoteIdx >= text.length) return null;
  const quote = text[openQuoteIdx];
  if (quote !== "'" && quote !== '"') return null;
  let out = '';
  let i = openQuoteIdx + 1;
  while (i < text.length) {
    const ch = text[i];
    if (ch === '\\' && i + 1 < text.length) {
      const next = text[i + 1];
      if (next === '\\' || next === "'" || next === '"' || next === '/') {
        out += next;
      } else if (next === 'n') {
        out += '\n';
      } else if (next === 'r') {
        out += '\r';
      } else if (next === 't') {
        out += '\t';
      } else {
        out += next;
      }
      i += 2;
    } else if (ch === quote) {
      return [out, i + 1];
    } else {
      out += ch;
      i += 1;
    }
  }
  return null;
}

function decodeRadixToken(token: string, radix: number): number | null {
  if (!token || radix < 2 || radix > 62) return null;
  let acc = 0;
  for (let i = 0; i < token.length; i++) {
    const code = token.charCodeAt(i);
    let digit = -1;
    if (code >= 48 && code <= 57) digit = code - 48;
    else if (code >= 97 && code <= 122) digit = 10 + (code - 97);
    else if (code >= 65 && code <= 90) digit = 36 + (code - 65);
    if (digit < 0 || digit >= radix) return null;
    acc = acc * radix + digit;
    if (acc > 100000) return null;
  }
  return acc;
}

function unpackDeanEdwardsBlocks(html: string): string[] {
  const unpacked: string[] = [];
  let searchFrom = 0;
  for (let iter = 0; iter < 10; iter++) {
    const evalIdx = html.indexOf('eval(function(p,a,c,k,e,', searchFrom);
    if (evalIdx < 0) break;
    const argsIdx = html.indexOf('}(', evalIdx);
    if (argsIdx < 0) {
      searchFrom = evalIdx + 20;
      continue;
    }
    let cursor = argsIdx + 2;
    while (cursor < html.length && /\s/.test(html[cursor])) cursor++;
    const payloadPair = readJsQuotedString(html, cursor);
    if (!payloadPair) {
      searchFrom = argsIdx + 2;
      continue;
    }
    const [payload, afterPayload] = payloadPair;
    cursor = afterPayload;
    while (cursor < html.length && (html[cursor] === ',' || /\s/.test(html[cursor]))) cursor++;
    const radixStart = cursor;
    while (cursor < html.length && /\d/.test(html[cursor])) cursor++;
    const radix = Number(html.slice(radixStart, cursor)) || 36;
    while (cursor < html.length && (html[cursor] === ',' || /\s/.test(html[cursor]))) cursor++;
    while (cursor < html.length && /\d/.test(html[cursor])) cursor++;
    while (cursor < html.length && (html[cursor] === ',' || /\s/.test(html[cursor]))) cursor++;
    const dictPair = readJsQuotedString(html, cursor);
    if (!dictPair) {
      searchFrom = afterPayload;
      continue;
    }
    const [dictRaw, afterDict] = dictPair;
    const dict = dictRaw.split('|');
    const decoded = payload.replace(/\b[0-9a-zA-Z]+\b/g, token => {
      const idx = decodeRadixToken(token, radix);
      if (idx !== null && idx >= 0 && idx < dict.length && dict[idx]) {
        return dict[idx];
      }
      return token;
    });
    unpacked.push(decoded);
    // Recursively unpack nested eval blocks if present
    if (decoded.includes('eval(function(p,a,c,k,e,')) {
      unpacked.push(...unpackDeanEdwardsBlocks(decoded));
    }
    searchFrom = afterDict;
  }
  return unpacked;
}

function stripAdvertisingBlocks(html: string): string {
  return html
    .replace(/"advertising"\s*:\s*\{[\s\S]*?\}/gi, '"advertising":{}')
    .replace(/'advertising'\s*:\s*\{[\s\S]*?\}/gi, "'advertising':{}")
    .replace(/vastUrl\s*[:=]\s*["'][^"']+["']/gi, '')
    .replace(/preroll\s*[:=]\s*["'][^"']+["']/gi, '');
}

function isCloudflareChallengePage(status: number, headers: Headers, bodySnippet: string): boolean {
  if (headers.get('cf-mitigated')?.toLowerCase() === 'challenge') return true;
  if (status === 403 || status === 503) {
    const lower = bodySnippet.toLowerCase();
    return (
      lower.includes('just a moment...') ||
      lower.includes('/cdn-cgi/challenge-platform') ||
      lower.includes('__cf_chl') ||
      lower.includes('checking your browser before accessing')
    );
  }
  return false;
}

function extractProviderSpecificUrls(text: string, pageUrl: string): string[] {
  const found: string[] = [];
  const lowerPage = pageUrl.toLowerCase();

  // 1. Streamtape / Stape (`robotlink` / `norobotlink`)
  if (lowerPage.includes('streamtape') || lowerPage.includes('stape') || text.includes('robotlink')) {
    const tapeRegex =
      /getElementById\(['"](?:robot|norobot|ideo)link['"]\)\.innerHTML\s*=\s*["']([^"']+)["']\s*\+\s*\(?['"]([^"']+)['"]\)?\.substring\((\d+)\)(?:\.substring\((\d+)\))?/gi;
    for (const m of text.matchAll(tapeRegex)) {
      const prefix = m[1] || '';
      let suffix = (m[2] || '').slice(Number(m[3]) || 0);
      if (m[4]) suffix = suffix.slice(Number(m[4]) || 0);
      let combined = `${prefix}${suffix}`;
      if (combined.startsWith('//')) combined = `https:${combined}`;
      if (combined.startsWith('/get_video')) combined = `https://streamtape.com${combined}`;
      if (combined.includes('get_video')) {
        found.push(combined);
      }
    }
  }

  // 2. Mixdrop (`MDCore.wurl`)
  const mixMatch = text.match(/MDCore\.wurl\s*=\s*["']([^"']+)["']/i);
  if (mixMatch?.[1]) {
    found.push(normalizeUrl(mixMatch[1]));
  }

  // 3. VOE / Obfuscated base64 JSON / Rot13 / HLS sources
  const voeJsonRegex = /["'](?:file|source|hls|mp4|url)["']\s*:\s*["']((?:https?:|\/\/)[^"']+)["']/gi;
  for (const m of text.matchAll(voeJsonRegex)) {
    const candidate = normalizeUrl(m[1]);
    if (isLikelyStreamUrl(candidate)) {
      found.push(candidate);
      if (candidate.includes('_n/index-v1-a1.m3u8')) {
        found.push(candidate.replace('_n/index-v1-a1.m3u8', '_l/index-v1-a1.m3u8'));
      } else if (candidate.includes('_l/index-v1-a1.m3u8')) {
        found.push(candidate.replace('_l/index-v1-a1.m3u8', '_n/index-v1-a1.m3u8'));
      }
    }
  }

  // VOE script redirection pattern (e.g. window.location.href = 'https://voe.sx/e/...')
  const voeRedirectRegex = /window\.location\.href\s*=\s*['"]((?:https?:|\/\/)[^'"]*(?:voe|embed)[^'"]*)['"]/i;
  const redirectMatch = text.match(voeRedirectRegex);
  if (redirectMatch?.[1]) {
    const redirUrl = normalizeUrl(redirectMatch[1]);
    if (isAllowedRemoteUrl(redirUrl)) {
      found.push(redirUrl);
    }
  }

  return found;
}

function extractCandidatesAndIframesFromHtml(html: string, pageOrigin: string, pageUrl: string): {
  streamUrls: string[];
  nestedIframes: string[];
  labels: CanonicalQuality[];
  doodPassMd5Path?: { path: string; token: string };
} {
  const cleanedHtml = stripAdvertisingBlocks(html);
  const normalized = cleanedHtml
    .replace(/\\\//g, '/')
    .replace(/\\u002F/gi, '/')
    .replace(/\\x2F/gi, '/')
    .replace(/&amp;/g, '&');

  const streamUrls = new Set<string>();
  const nestedIframes = new Set<string>();
  const labels = new Set<CanonicalQuality>();
  let doodPassMd5Path: { path: string; token: string } | undefined;

  const scanChunk = (chunk: string) => {
    for (const special of extractProviderSpecificUrls(chunk, pageUrl)) {
      if (isLikelyStreamUrl(special)) streamUrls.add(special);
    }

    const absRegex = /(https?:\/\/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)/gi;
    for (const m of chunk.matchAll(absRegex)) {
      const u = normalizeUrl(m[1]);
      if (isLikelyStreamUrl(u)) streamUrls.add(u);
    }

    const protoRegex = /["'](\/\/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)["']/gi;
    for (const m of chunk.matchAll(protoRegex)) {
      const u = normalizeUrl(m[1]);
      if (isLikelyStreamUrl(u)) streamUrls.add(u);
    }

    if (pageOrigin) {
      const relRegex =
        /(?:file|src|source|hls|mp4|url)\s*[:=]\s*["'](\/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm|m4v)(?:[^"'\s<>\\]*)?)["']/gi;
      for (const m of chunk.matchAll(relRegex)) {
        const u = `${pageOrigin}${m[1]}`;
        if (isLikelyStreamUrl(u)) streamUrls.add(u);
      }
    }

    // Doodstream /pass_md5/ endpoint detection
    const doodMatch = chunk.match(/(\/pass_md5\/[^'"\s]+)/i);
    if (doodMatch?.[1] && !doodPassMd5Path) {
      const tokenMatch = chunk.match(/token=([a-zA-Z0-9_-]+)/);
      doodPassMd5Path = {
        path: doodMatch[1],
        token: tokenMatch?.[1] || ''
      };
    }

    const sourceLabelRegex = /(?:label|res|quality|size)\s*[:=]\s*["']([^"']+)["']/gi;
    for (const m of chunk.matchAll(sourceLabelRegex)) {
      for (const q of extractQualitiesFromText(m[1])) labels.add(q);
    }

    const iframeRegex = /<iframe[^>]+src=["']([^"']+)["']/gi;
    for (const m of chunk.matchAll(iframeRegex)) {
      let src = normalizeUrl(m[1]);
      if (src.startsWith('/') && pageOrigin) src = `${pageOrigin}${src}`;
      if (isAllowedRemoteUrl(src) && !DECOY_KEYWORDS.some(k => src.toLowerCase().includes(k))) {
        nestedIframes.add(src);
      }
    }
  };

  scanChunk(normalized);
  for (const block of unpackDeanEdwardsBlocks(normalized)) {
    scanChunk(block);
  }

  const atobRegex = /atob\(\s*['"]([A-Za-z0-9+/=]{16,})['"]\s*\)/g;
  let atobCount = 0;
  for (const m of normalized.matchAll(atobRegex)) {
    if (atobCount++ >= 10) break;
    try {
      const decoded = Buffer.from(m[1], 'base64').toString('utf-8');
      if (decoded) scanChunk(decoded);
    } catch {
      // Ignore invalid base64
    }
  }

  return {
    streamUrls: Array.from(streamUrls).slice(0, 12),
    nestedIframes: Array.from(nestedIframes).slice(0, 4),
    labels: sortQualitiesDesc(Array.from(labels)),
    doodPassMd5Path
  };
}

function buildBrowserHeaders(targetUrl: string, extraHeaders: Record<string, string> = {}): Record<string, string> {
  const cookieHeader = getCookieHeaderForUrl(targetUrl);
  return {
    'User-Agent': MOBILE_USER_AGENT,
    'Accept-Language': 'fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7',
    'Cache-Control': 'no-cache',
    'Sec-CH-UA': '"Not/A)Brand";v="8", "Chromium";v="126", "Google Chrome";v="126"',
    'Sec-CH-UA-Mobile': '?1',
    'Sec-CH-UA-Platform': '"Android"',
    ...(cookieHeader ? { Cookie: cookieHeader } : {}),
    ...extraHeaders
  };
}

async function fetchWithCookieJar(
  rawUrl: string,
  extraHeaders: Record<string, string>,
  timeoutMs = 3800,
  retries = 1
): Promise<{ response: Response; finalUrl: string } | null> {
  if (!isAllowedRemoteUrl(rawUrl)) return null;

  for (let attempt = 0; attempt <= retries; attempt++) {
    let currentUrl = rawUrl;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      for (let hop = 0; hop < 6; hop++) {
        if (!isAllowedRemoteUrl(currentUrl)) {
          clearTimeout(timer);
          return null;
        }
        const headers = buildBrowserHeaders(currentUrl, extraHeaders);
        const res = await fetch(currentUrl, {
          headers,
          redirect: 'manual',
          signal: controller.signal
        });
        storeResponseCookies(currentUrl, res.headers);

        if (res.status >= 300 && res.status < 400) {
          const location = res.headers.get('location');
          await res.body?.cancel().catch(() => undefined);
          if (!location) {
            return { response: res, finalUrl: currentUrl };
          }
          const nextUrl = new URL(location, currentUrl).toString();
          if (!isAllowedRemoteUrl(nextUrl)) return null;
          extraHeaders = { ...extraHeaders, Referer: currentUrl };
          currentUrl = nextUrl;
          continue;
        }
        return { response: res, finalUrl: currentUrl };
      }
      return null;
    } catch {
      if (attempt < retries) {
        await new Promise(r => setTimeout(r, 180 + attempt * 200));
        continue;
      }
      return null;
    } finally {
      clearTimeout(timer);
    }
  }
  return null;
}

async function parseHlsMasterQualities(
  m3u8Url: string,
  referer: string
): Promise<CanonicalQuality[]> {
  const fetched = await fetchWithCookieJar(
    m3u8Url,
    {
      Referer: referer || m3u8Url,
      Accept: 'application/vnd.apple.mpegurl, application/x-mpegURL, text/plain, */*'
    },
    3000,
    1
  );
  if (!fetched || !fetched.response.ok) return [];
  const text = (await fetched.response.text()).slice(0, 120_000);
  if (!text.includes('#EXTM3U')) return [];

  const found = new Set<CanonicalQuality>();
  const streamInfMatches = text.matchAll(/#EXT-X-STREAM-INF:([^\r\n]+)/gi);
  for (const match of streamInfMatches) {
    const attrs = match[1];
    const resMatch = attrs.match(/RESOLUTION=\d+x(\d+)/i);
    if (resMatch) {
      const h = Number(resMatch[1]);
      if (Number.isFinite(h) && h > 0) {
        found.add(mapHeightToBucket(h));
      }
    }
    const nameMatch = attrs.match(/NAME="([^"]+)"/i);
    if (nameMatch) {
      for (const q of extractQualitiesFromText(nameMatch[1])) found.add(q);
    }
  }
  return sortQualitiesDesc(Array.from(found));
}

async function probeDirectStream(
  streamUrl: string,
  referer: string
): Promise<{ reachable: boolean; contentLength?: number }> {
  const fetched = await fetchWithCookieJar(
    streamUrl,
    {
      Referer: referer || streamUrl,
      Range: 'bytes=0-1023'
    },
    3000,
    1
  );
  if (!fetched) return { reachable: false };
  const res = fetched.response;
  const ct = (res.headers.get('content-type') || '').toLowerCase();
  const contentRange = res.headers.get('content-range');
  let totalLen = Number(res.headers.get('content-length') || 0) || undefined;
  if (contentRange) {
    const slash = contentRange.lastIndexOf('/');
    if (slash >= 0) {
      const parsed = Number(contentRange.slice(slash + 1));
      if (Number.isFinite(parsed) && parsed > 0) totalLen = parsed;
    }
  }
  await res.body?.cancel().catch(() => undefined);

  const ok = (res.status >= 200 && res.status < 300) || res.status === 206;
  const isNotHtml = !ct.includes('text/html');
  // Filter tiny decoy/blank/ad mp4s (< 150 KB)
  const isTooSmallDecoy =
    !isAdaptiveStream(streamUrl) &&
    totalLen !== undefined &&
    totalLen > 0 &&
    totalLen < MIN_REAL_VIDEO_BYTES;

  return {
    reachable: ok && isNotHtml && !isTooSmallDecoy,
    contentLength: totalLen
  };
}

async function resolveDoodstreamPassMd5(
  origin: string,
  passPath: string,
  token: string,
  referer: string
): Promise<string | null> {
  const target = `${origin}${passPath}`;
  const fetched = await fetchWithCookieJar(target, { Referer: referer }, 2800, 1);
  if (!fetched || !fetched.response.ok) return null;
  const baseUrl = (await fetched.response.text()).trim();
  if (!baseUrl.startsWith('http') || !isAllowedRemoteUrl(baseUrl)) return null;
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
  let rand = '';
  for (let i = 0; i < 10; i++) {
    rand += chars[Math.floor(Math.random() * chars.length)];
  }
  return `${baseUrl}${rand}?token=${encodeURIComponent(token)}&expiry=${Date.now()}`;
}

async function inspectUrlWithRobot(
  targetUrl: string,
  fallbackQualities: CanonicalQuality[],
  depth = 0
): Promise<DiscoveredMedia | null> {
  const cleanUrl = normalizeUrl(targetUrl);
  if (!isAllowedRemoteUrl(cleanUrl)) return null;

  const uri = new URL(cleanUrl);
  const origin = `${uri.protocol}//${uri.host}`;

  // 1. Direct media URL (.mp4 / .m3u8 / .mpd)
  if (isLikelyStreamUrl(cleanUrl) && !cleanUrl.toLowerCase().includes('.html')) {
    if (isAdaptiveStream(cleanUrl)) {
      const hlsQualities = await parseHlsMasterQualities(cleanUrl, origin);
      const qualities = hlsQualities.length > 0 ? hlsQualities : fallbackQualities;
      return {
        url: cleanUrl,
        qualities: qualities.length > 0 ? qualities : ['1080p', '720p', '480p'],
        isDirectFile: false,
        isAdaptive: true,
        referer: origin
      };
    }

    const probe = await probeDirectStream(cleanUrl, origin);
    if (probe.reachable) {
      const fromUrl = extractQualitiesFromText(cleanUrl);
      const qualities = fromUrl.length > 0 ? fromUrl : fallbackQualities;
      return {
        url: cleanUrl,
        qualities: qualities.length > 0 ? qualities : ['720p', '480p'],
        isDirectFile: true,
        isAdaptive: false,
        contentLength: probe.contentLength,
        referer: origin
      };
    }
    return null;
  }

  // 2. HTML iframe / embed sniffing robot with Cloudflare & WiFi resilience
  const fetched = await fetchWithCookieJar(
    cleanUrl,
    {
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      Referer: origin,
      'Sec-Fetch-Dest': 'iframe',
      'Sec-Fetch-Mode': 'navigate',
      'Sec-Fetch-Site': 'cross-site'
    },
    3800,
    1
  );
  if (!fetched) return null;

  const { response: res, finalUrl } = fetched;
  const finalOrigin = new URL(finalUrl).origin;
  const ct = (res.headers.get('content-type') || '').toLowerCase();

  if (
    res.ok &&
    (ct.startsWith('video/') ||
      ct.includes('mpegurl') ||
      ct.includes('dash+xml') ||
      ct.includes('octet-stream'))
  ) {
    await res.body?.cancel().catch(() => undefined);
    const isHls = ct.includes('mpegurl') || finalUrl.toLowerCase().includes('.m3u8');
    const qualities = isHls
      ? await parseHlsMasterQualities(finalUrl, finalOrigin)
      : extractQualitiesFromText(finalUrl);
    return {
      url: finalUrl,
      qualities: qualities.length > 0 ? qualities : fallbackQualities,
      isDirectFile: !isHls,
      isAdaptive: isHls,
      referer: finalOrigin
    };
  }

  if (!ct.includes('html') && !ct.includes('text/') && !ct.includes('json') && !ct.includes('javascript')) {
    await res.body?.cancel().catch(() => undefined);
    return null;
  }

  const html = (await res.text()).slice(0, 400_000);
  if (!res.ok || isCloudflareChallengePage(res.status, res.headers, html.slice(0, 4096))) {
    return null;
  }

  const extracted = extractCandidatesAndIframesFromHtml(html, finalOrigin, finalUrl);
  const mergedQualities = sortQualitiesDesc([...extracted.labels, ...fallbackQualities]);

  if (extracted.doodPassMd5Path) {
    const doodDirect = await resolveDoodstreamPassMd5(
      finalOrigin,
      extracted.doodPassMd5Path.path,
      extracted.doodPassMd5Path.token,
      finalUrl
    );
    if (doodDirect) {
      const probe = await probeDirectStream(doodDirect, finalUrl);
      if (probe.reachable) {
        return {
          url: doodDirect,
          qualities: mergedQualities.length > 0 ? mergedQualities : ['720p', '480p'],
          isDirectFile: true,
          isAdaptive: false,
          contentLength: probe.contentLength,
          referer: finalUrl
        };
      }
    }
  }

  let primaryDiscovered: DiscoveredMedia | null = null;
  const collectedQualities: CanonicalQuality[] = [...mergedQualities];

  for (const candidateStream of extracted.streamUrls.slice(0, 3)) {
    if (isAdaptiveStream(candidateStream)) {
      const hlsQ = await parseHlsMasterQualities(candidateStream, finalUrl);
      const urlQ = extractQualitiesFromText(candidateStream);
      collectedQualities.push(...hlsQ, ...urlQ);
      if (!primaryDiscovered) {
        primaryDiscovered = {
          url: candidateStream,
          qualities: sortQualitiesDesc(collectedQualities),
          isDirectFile: false,
          isAdaptive: true,
          referer: finalUrl
        };
      }
      continue;
    }
    const probe = await probeDirectStream(candidateStream, finalUrl);
    if (probe.reachable) {
      const urlQ = extractQualitiesFromText(candidateStream);
      collectedQualities.push(...urlQ);
      if (!primaryDiscovered) {
        primaryDiscovered = {
          url: candidateStream,
          qualities: sortQualitiesDesc(collectedQualities),
          isDirectFile: true,
          isAdaptive: false,
          contentLength: probe.contentLength,
          referer: finalUrl
        };
      }
    }
  }

  if (primaryDiscovered) {
    const finalMerged = sortQualitiesDesc(collectedQualities);
    return {
      ...primaryDiscovered,
      qualities:
        finalMerged.length > 0
          ? finalMerged
          : primaryDiscovered.isAdaptive
          ? ['1080p', '720p', '480p']
          : ['720p', '480p']
    };
  }

  // Recursive 2-hop nested iframe robot
  if (depth < 2 && extracted.nestedIframes.length > 0) {
    const nestedResults = await Promise.all(
      extracted.nestedIframes.map(nested => inspectUrlWithRobot(nested, mergedQualities, depth + 1))
    );
    const validNested = nestedResults.find((r): r is DiscoveredMedia => r !== null);
    if (validNested) return validNested;
  }

  return null;
}

async function runRobotPool<T, R>(
  items: T[],
  concurrency: number,
  worker: (item: T) => Promise<R>
): Promise<R[]> {
  const results: R[] = new Array(items.length);
  let cursor = 0;
  const runners = Array.from({ length: Math.min(concurrency, items.length) }, async () => {
    while (cursor < items.length) {
      const idx = cursor++;
      results[idx] = await worker(items[idx]);
    }
  });
  await Promise.all(runners);
  return results;
}

// Simple in-memory rate limit for admin verification attempts
const adminVerifyAttempts = new Map<string, { count: number; resetAt: number }>();

function timingSafeMatch(input: string, expected: string): boolean {
  const a = Buffer.from(input, 'utf8');
  const b = Buffer.from(expected, 'utf8');
  if (a.length !== b.length) {
    // Perform dummy comparison to keep timing consistent
    crypto.timingSafeEqual(a, a);
    return false;
  }
  return crypto.timingSafeEqual(a, b);
}

async function startServer() {
  const app = express();
  app.use(express.json({ limit: '512kb' }));

  app.post('/api/admin/verify', (req, res) => {
    const clientIp = req.ip || 'unknown';
    const now = Date.now();
    const record = adminVerifyAttempts.get(clientIp);
    if (record && record.resetAt > now && record.count >= 10) {
      return res.status(429).json({
        ok: false,
        error: 'Trop de tentatives. Patientez quelques instants.'
      });
    }

    const rawCode = typeof req.body?.code === 'string' ? req.body.code.trim() : '';
    const expectedCode = (process.env.ADMIN_ACCESS_CODE || '').trim() || '0000';

    if (!rawCode || !timingSafeMatch(rawCode, expectedCode)) {
      const nextCount = record && record.resetAt > now ? record.count + 1 : 1;
      adminVerifyAttempts.set(clientIp, {
        count: nextCount,
        resetAt: record && record.resetAt > now ? record.resetAt : now + 60_000
      });
      return res.status(401).json({ ok: false, error: 'Code d’accès incorrect.' });
    }

    adminVerifyAttempts.delete(clientIp);
    return res.json({ ok: true });
  });

  // Multi-Robot Concurrent Iframe & Stream Detector (up to 12 robots, Cloudflare cookie jar + Ad filter)
  app.post('/api/detect-streams', async (req, res) => {
    const body = req.body as {
      candidates?: RobotCandidateInput[];
      targetQuality?: string;
      maxRobots?: number;
      preferDirectFile?: boolean;
    };

    const candidates = Array.isArray(body?.candidates) ? body.candidates.slice(0, 16) : [];
    const maxRobots = Math.max(1, Math.min(12, Number(body?.maxRobots || 12)));
    const preferDirectFile = Boolean(body?.preferDirectFile);

    if (candidates.length === 0) {
      return res.json({
        bestStream: null,
        availableQualities: [],
        results: [],
        robotsUsed: 0
      });
    }

    // Conserver strictement l'ordre reçu : le 1er lecteur reste toujours #1
    const robotResults = await runRobotPool<RobotCandidateInput, RobotResult | null>(
      candidates,
      maxRobots,
      async cand => {
        const cleanIframe = normalizeUrl(cand.url_iframe || '');
        const labelQualities = extractQualitiesFromText(
          `${cand.qualite || ''} ${cand.nom_serveur || ''}`
        );
        if (!cleanIframe || !isAllowedRemoteUrl(cleanIframe)) {
          return null;
        }
        const discovered = await inspectUrlWithRobot(cleanIframe, labelQualities);
        if (!discovered) {
          return null;
        }
        return {
          lecteurId: cand.id,
          serverName: cand.nom_serveur,
          language: cand.langue,
          iframeUrl: discovered.referer || cleanIframe,
          streamUrl: discovered.url,
          qualities: discovered.qualities,
          isDirectFile: discovered.isDirectFile,
          isAdaptive: discovered.isAdaptive,
          contentLength: discovered.contentLength,
          reachable: true
        };
      }
    );

    const validResults = robotResults.filter((r): r is RobotResult => r !== null);
    const allQualities = sortQualitiesDesc(validResults.flatMap(r => r.qualities));

    const bestStream =
      (preferDirectFile
        ? validResults.find(r => r.isDirectFile) || validResults[0]
        : validResults[0]) || null;

    return res.json({
      bestStream,
      availableQualities: allQualities,
      results: validResults,
      robotsUsed: Math.min(candidates.length, maxRobots)
    });
  });

  // Resilient CORS-bypass proxy supporting Range resume, HLS playlists/segments & stored cookies
  app.get('/api/proxy-download', async (req, res) => {
    const rawUrl = typeof req.query.url === 'string' ? req.query.url : '';
    const referer = typeof req.query.referer === 'string' ? req.query.referer : '';
    const targetUrl = normalizeUrl(rawUrl);

    if (!targetUrl || !isAllowedRemoteUrl(targetUrl)) {
      return res.status(400).json({ error: 'URL invalide ou non autorisée' });
    }

    const clientRange = typeof req.headers.range === 'string' ? req.headers.range : '';

    try {
      const controller = new AbortController();
      req.on('close', () => controller.abort());

      const headers = buildBrowserHeaders(targetUrl, {
        ...(referer && isAllowedRemoteUrl(referer) ? { Referer: referer } : {}),
        ...(clientRange ? { Range: clientRange } : {})
      });

      const fetched = await fetchWithCookieJar(targetUrl, headers, 15_000, 2);
      if (!fetched) {
        return res.status(502).json({ error: 'Impossible de joindre le serveur vidéo' });
      }

      const upstream = fetched.response;
      if (!upstream.ok && upstream.status !== 206) {
        await upstream.body?.cancel().catch(() => undefined);
        return res.status(upstream.status).json({ error: `Erreur source (${upstream.status})` });
      }

      const ct = upstream.headers.get('content-type') || 'application/octet-stream';
      if (ct.toLowerCase().includes('text/html')) {
        await upstream.body?.cancel().catch(() => undefined);
        return res.status(422).json({ error: 'Page HTML / protection Cloudflare détectée à la place du flux vidéo' });
      }

      const contentLength = upstream.headers.get('content-length');
      const contentRange = upstream.headers.get('content-range');
      const acceptRanges = upstream.headers.get('accept-ranges');
      const MAX_BYTES = 500 * 1024 * 1024;
      if (contentLength && Number(contentLength) > MAX_BYTES) {
        await upstream.body?.cancel().catch(() => undefined);
        return res.status(413).json({ error: 'Fichier supérieur à 500 Mo' });
      }

      res.status(upstream.status);
      res.setHeader('Content-Type', ct);
      if (contentLength) res.setHeader('Content-Length', contentLength);
      if (contentRange) res.setHeader('Content-Range', contentRange);
      if (acceptRanges) res.setHeader('Accept-Ranges', acceptRanges);

      if (!upstream.body) {
        return res.status(502).end();
      }
      const nodeStream = Readable.fromWeb(upstream.body as unknown as import('node:stream/web').ReadableStream);
      nodeStream.on('error', () => {
        if (!res.headersSent) res.status(502).end();
        else res.end();
      });
      nodeStream.pipe(res);
    } catch {
      if (!res.headersSent) {
        res.status(502).json({ error: 'Impossible de joindre le serveur vidéo' });
      }
    }
  });

  const isProd = process.env.NODE_ENV === 'production' && fs.existsSync(path.join(__dirname, 'dist'));

  if (isProd) {
    const distDir = path.join(__dirname, 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  } else {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa'
    });
    app.use(vite.middlewares);
  }

  const PORT = 3000;
  app.listen(PORT, '0.0.0.0', () => {
    console.log(`Animstream server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer().catch(err => {
  console.error('Failed to start Animstream server:', err);
  process.exit(1);
});
