import 'dotenv/config';
import express from 'express';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Readable } from 'node:stream';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const MOBILE_USER_AGENT =
  'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36';

const DECOY_KEYWORDS = [
  'vast',
  'preroll',
  'doubleclick',
  'googlesyndication',
  'blank.mp4',
  'empty.mp4',
  '/ads/',
  'adserver',
  'adservice',
  'popads',
  'favicon',
  'trailer',
  'teaser',
  'sample.mp4'
];

type CanonicalQuality = '1080p' | '720p' | '480p' | '360p' | '240p';

const QUALITY_BUCKETS: Array<{ label: CanonicalQuality; height: number }> = [
  { label: '1080p', height: 1080 },
  { label: '720p', height: 720 },
  { label: '480p', height: 480 },
  { label: '360p', height: 360 },
  { label: '240p', height: 240 }
];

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

function isAllowedRemoteUrl(rawUrl: string): boolean {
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
  for (let iter = 0; iter < 6; iter++) {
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
    searchFrom = afterDict;
  }
  return unpacked;
}

function extractCandidatesAndIframesFromHtml(html: string, pageOrigin: string): {
  streamUrls: string[];
  nestedIframes: string[];
  labels: CanonicalQuality[];
} {
  const normalized = html
    .replace(/\\\//g, '/')
    .replace(/\\u002F/gi, '/')
    .replace(/\\x2F/gi, '/')
    .replace(/&amp;/g, '&');

  const streamUrls = new Set<string>();
  const nestedIframes = new Set<string>();
  const labels = new Set<CanonicalQuality>();

  const scanChunk = (chunk: string) => {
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
    if (atobCount++ >= 8) break;
    try {
      const decoded = Buffer.from(m[1], 'base64').toString('utf-8');
      if (decoded) scanChunk(decoded);
    } catch {
      // Ignore invalid base64
    }
  }

  return {
    streamUrls: Array.from(streamUrls).slice(0, 10),
    nestedIframes: Array.from(nestedIframes).slice(0, 3),
    labels: sortQualitiesDesc(Array.from(labels))
  };
}

async function fetchWithTimeout(
  url: string,
  headers: Record<string, string>,
  timeoutMs = 3200
): Promise<Response | null> {
  if (!isAllowedRemoteUrl(url)) return null;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, {
      headers,
      redirect: 'follow',
      signal: controller.signal
    });
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

async function parseHlsMasterQualities(
  m3u8Url: string,
  referer: string
): Promise<CanonicalQuality[]> {
  const res = await fetchWithTimeout(
    m3u8Url,
    {
      'User-Agent': MOBILE_USER_AGENT,
      Referer: referer || m3u8Url,
      Accept: 'application/vnd.apple.mpegurl, application/x-mpegURL, text/plain, */*'
    },
    2600
  );
  if (!res || !res.ok) return [];
  const text = (await res.text()).slice(0, 120_000);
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
  const res = await fetchWithTimeout(
    streamUrl,
    {
      'User-Agent': MOBILE_USER_AGENT,
      Referer: referer || streamUrl,
      Range: 'bytes=0-1023'
    },
    2600
  );
  if (!res) return { reachable: false };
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
  return {
    reachable: ok && !ct.includes('text/html'),
    contentLength: totalLen
  };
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
        isAdaptive: true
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
        contentLength: probe.contentLength
      };
    }
    return null;
  }

  // 2. HTML iframe / embed sniffing robot
  const res = await fetchWithTimeout(
    cleanUrl,
    {
      'User-Agent': MOBILE_USER_AGENT,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      Referer: origin
    },
    3200
  );
  if (!res || !res.ok) return null;

  const finalUrl = res.url || cleanUrl;
  const finalOrigin = new URL(finalUrl).origin;
  const ct = (res.headers.get('content-type') || '').toLowerCase();

  if (
    ct.startsWith('video/') ||
    ct.includes('mpegurl') ||
    ct.includes('dash+xml') ||
    ct.includes('octet-stream')
  ) {
    const isHls = ct.includes('mpegurl') || finalUrl.toLowerCase().includes('.m3u8');
    const qualities = isHls
      ? await parseHlsMasterQualities(finalUrl, finalOrigin)
      : extractQualitiesFromText(finalUrl);
    return {
      url: finalUrl,
      qualities: qualities.length > 0 ? qualities : fallbackQualities,
      isDirectFile: !isHls,
      isAdaptive: isHls
    };
  }

  if (!ct.includes('html') && !ct.includes('text/') && !ct.includes('json') && !ct.includes('javascript')) {
    return null;
  }

  const html = (await res.text()).slice(0, 350_000);
  const extracted = extractCandidatesAndIframesFromHtml(html, finalOrigin);
  const mergedQualities = sortQualitiesDesc([...extracted.labels, ...fallbackQualities]);

  for (const candidateStream of extracted.streamUrls) {
    if (isAdaptiveStream(candidateStream)) {
      const hlsQ = await parseHlsMasterQualities(candidateStream, finalUrl);
      const finalQ = hlsQ.length > 0 ? hlsQ : mergedQualities;
      return {
        url: candidateStream,
        qualities: finalQ.length > 0 ? finalQ : ['1080p', '720p', '480p'],
        isDirectFile: false,
        isAdaptive: true
      };
    }
    const probe = await probeDirectStream(candidateStream, finalUrl);
    if (probe.reachable) {
      const urlQ = extractQualitiesFromText(candidateStream);
      const finalQ = sortQualitiesDesc([...urlQ, ...mergedQualities]);
      return {
        url: candidateStream,
        qualities: finalQ.length > 0 ? finalQ : ['720p', '480p'],
        isDirectFile: true,
        isAdaptive: false,
        contentLength: probe.contentLength
      };
    }
  }

  // Recursive 1-hop nested iframe robot
  if (depth < 1 && extracted.nestedIframes.length > 0) {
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

async function startServer() {
  const app = express();
  app.use(express.json({ limit: '512kb' }));

  // Multi-Robot Concurrent Iframe & Stream Detector
  app.post('/api/detect-streams', async (req, res) => {
    const body = req.body as {
      candidates?: RobotCandidateInput[];
      targetQuality?: string;
      maxRobots?: number;
      preferDirectFile?: boolean;
    };

    const candidates = Array.isArray(body?.candidates) ? body.candidates.slice(0, 12) : [];
    const maxRobots = Math.max(1, Math.min(10, Number(body?.maxRobots || 8)));
    const preferDirectFile = Boolean(body?.preferDirectFile);

    if (candidates.length === 0) {
      return res.json({
        bestStream: null,
        availableQualities: [],
        results: [],
        robotsUsed: 0
      });
    }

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
          iframeUrl: cleanIframe,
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

  // Safe CORS-bypass proxy for direct video downloads
  app.get('/api/proxy-download', async (req, res) => {
    const rawUrl = typeof req.query.url === 'string' ? req.query.url : '';
    const referer = typeof req.query.referer === 'string' ? req.query.referer : '';
    const targetUrl = normalizeUrl(rawUrl);

    if (!targetUrl || !isAllowedRemoteUrl(targetUrl)) {
      return res.status(400).json({ error: 'URL invalide ou non autorisée' });
    }

    try {
      const controller = new AbortController();
      req.on('close', () => controller.abort());

      const upstream = await fetch(targetUrl, {
        headers: {
          'User-Agent': MOBILE_USER_AGENT,
          ...(referer && isAllowedRemoteUrl(referer) ? { Referer: referer } : {})
        },
        redirect: 'follow',
        signal: controller.signal
      });

      if (!upstream.ok) {
        return res.status(upstream.status).json({ error: `Erreur source (${upstream.status})` });
      }

      const ct = upstream.headers.get('content-type') || 'application/octet-stream';
      if (ct.toLowerCase().includes('text/html')) {
        return res.status(422).json({ error: 'La source a renvoyé une page HTML au lieu d’un flux vidéo' });
      }

      const contentLength = upstream.headers.get('content-length');
      const MAX_BYTES = 200 * 1024 * 1024;
      if (contentLength && Number(contentLength) > MAX_BYTES) {
        return res.status(413).json({ error: 'Fichier supérieur à 200 Mo' });
      }

      res.setHeader('Content-Type', ct);
      if (contentLength) res.setHeader('Content-Length', contentLength);

      if (!upstream.body) {
        return res.status(502).end();
      }
      const nodeStream = Readable.fromWeb(upstream.body as unknown as import('node:stream/web').ReadableStream);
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
