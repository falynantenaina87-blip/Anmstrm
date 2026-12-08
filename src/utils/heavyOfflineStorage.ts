import { DownloadQuality } from '../types';

const DB_NAME = 'animstream_heavy_offline_db';
const DB_VERSION = 1;
const CHUNKS_STORE = 'chunks';
const MANIFESTS_STORE = 'manifests';
const LEGACY_CACHE_NAME = 'cineflow-offline-media';

interface ChunkRecord {
  id: string;
  episodeKey: string;
  index: number;
  data: ArrayBuffer;
}

interface ManifestRecord {
  episodeKey: string;
  type: 'mp4' | 'hls';
  mimeType: string;
  totalBytes: number;
  chunkCount: number;
  playlistTemplate?: string;
  hasKey?: boolean;
  savedAt: number;
}

const activeBlobUrls = new Set<string>();

function openOfflineDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('IndexedDB indisponible'));
      return;
    }
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(CHUNKS_STORE)) {
        const chunksStore = db.createObjectStore(CHUNKS_STORE, { keyPath: 'id' });
        chunksStore.createIndex('byEpisode', 'episodeKey', { unique: false });
      }
      if (!db.objectStoreNames.contains(MANIFESTS_STORE)) {
        db.createObjectStore(MANIFESTS_STORE, { keyPath: 'episodeKey' });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error || new Error('Erreur ouverture IndexedDB'));
  });
}

export async function requestPersistentHeavyStorage(): Promise<boolean> {
  try {
    if (typeof navigator !== 'undefined' && navigator.storage?.persist) {
      return await navigator.storage.persist();
    }
  } catch {
    // Ignorer si refusé
  }
  return false;
}

export function computeWifiRetryDelayMs(attempt: number): number {
  const safe = Math.max(0, attempt);
  const base = Math.min(8000, 450 * Math.pow(2, safe));
  return Math.round(base);
}

export async function waitForOnlineOrAbort(signal?: AbortSignal, maxWaitMs = 45_000): Promise<void> {
  if (signal?.aborted) {
    throw new DOMException('Aborted', 'AbortError');
  }
  if (typeof navigator === 'undefined' || navigator.onLine !== false) {
    return;
  }
  await new Promise<void>((resolve, reject) => {
    const timer = window.setTimeout(() => {
      cleanup();
      resolve();
    }, maxWaitMs);

    const onOnline = () => {
      cleanup();
      resolve();
    };
    const onAbort = () => {
      cleanup();
      reject(new DOMException('Aborted', 'AbortError'));
    };
    const cleanup = () => {
      window.clearTimeout(timer);
      window.removeEventListener('online', onOnline);
      signal?.removeEventListener('abort', onAbort);
    };

    window.addEventListener('online', onOnline, { once: true });
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

function buildProxiedUrl(targetUrl: string, referer?: string): string {
  return `/api/proxy-download?url=${encodeURIComponent(targetUrl)}${
    referer ? `&referer=${encodeURIComponent(referer)}` : ''
  }`;
}

export async function fetchWithWifiRetry(
  url: string,
  options: {
    referer?: string;
    range?: string;
    signal?: AbortSignal;
    timeoutMs?: number;
    maxRetries?: number;
    allowDirectFirst?: boolean;
  } = {}
): Promise<Response> {
  const {
    referer = '',
    range,
    signal,
    timeoutMs = 25_000,
    maxRetries = 4,
    allowDirectFirst = true
  } = options;

  let lastError: Error = new Error('Impossible de joindre le serveur');

  for (let attempt = 0; attempt <= maxRetries; attempt++) {
    if (signal?.aborted) {
      throw new DOMException('Aborted', 'AbortError');
    }
    await waitForOnlineOrAbort(signal);

    const localAbort = new AbortController();
    let timedOut = false;
    const timer = window.setTimeout(() => {
      timedOut = true;
      localAbort.abort();
    }, timeoutMs);

    const onOuterAbort = () => localAbort.abort();
    signal?.addEventListener('abort', onOuterAbort, { once: true });

    try {
      const headers: Record<string, string> = {};
      if (range) headers.Range = range;

      const tryProxy = async () =>
        fetch(buildProxiedUrl(url, referer), {
          headers,
          signal: localAbort.signal
        });

      let response: Response;
      if (allowDirectFirst && attempt === 0) {
        try {
          response = await fetch(url, { headers, signal: localAbort.signal });
          if (!response.ok && response.status !== 206) {
            await response.body?.cancel().catch(() => undefined);
            response = await tryProxy();
          }
        } catch (directErr) {
          if (signal?.aborted || timedOut) throw directErr;
          response = await tryProxy();
        }
      } else {
        response = await tryProxy();
      }

      window.clearTimeout(timer);
      signal?.removeEventListener('abort', onOuterAbort);

      if (response.ok || response.status === 206) {
        return response;
      }

      await response.body?.cancel().catch(() => undefined);
      lastError = new Error(`Erreur serveur (${response.status})`);
      // Ne pas réessayer indéfiniment les 404/410
      if (response.status === 404 || response.status === 410 || response.status === 413) {
        throw lastError;
      }
    } catch (err) {
      window.clearTimeout(timer);
      signal?.removeEventListener('abort', onOuterAbort);
      if (signal?.aborted) {
        throw new DOMException('Aborted', 'AbortError');
      }
      lastError = timedOut
        ? new Error('Connexion Wi-Fi lente ou interrompue (délai dépassé)')
        : err instanceof Error
        ? err
        : new Error('Erreur réseau');
    }

    if (attempt < maxRetries) {
      await new Promise<void>((resolve, reject) => {
        const delayMs = computeWifiRetryDelayMs(attempt);
        const t = window.setTimeout(() => {
          signal?.removeEventListener('abort', abortWait);
          resolve();
        }, delayMs);
        const abortWait = () => {
          window.clearTimeout(t);
          reject(new DOMException('Aborted', 'AbortError'));
        };
        signal?.addEventListener('abort', abortWait, { once: true });
      });
    }
  }

  throw lastError;
}

export async function storeOfflineChunk(
  episodeKey: string,
  index: number,
  bytes: Uint8Array
): Promise<void> {
  const db = await openOfflineDb();
  const copy = new ArrayBuffer(bytes.byteLength);
  new Uint8Array(copy).set(bytes);
  const record: ChunkRecord = {
    id: `${episodeKey}:${index}`,
    episodeKey,
    index,
    data: copy
  };
  await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(CHUNKS_STORE, 'readwrite');
    tx.objectStore(CHUNKS_STORE).put(record);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error || new Error('Erreur écriture cache'));
  });
}

export async function getCompletedBlockIndices(
  episodeKey: string
): Promise<{ done: Set<number>; bytesSaved: number }> {
  const done = new Set<number>();
  let bytesSaved = 0;
  try {
    const db = await openOfflineDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(CHUNKS_STORE, 'readonly');
      const idx = tx.objectStore(CHUNKS_STORE).index('byEpisode');
      const req = idx.getAll(IDBKeyRange.only(episodeKey));
      req.onsuccess = () => {
        const rows = (req.result as ChunkRecord[]) || [];
        for (const r of rows) {
          if (r.index >= 0) {
            done.add(r.index);
            bytesSaved += r.data.byteLength;
          }
        }
        resolve({ done, bytesSaved });
      };
      req.onerror = () => reject(req.error);
    });
  } catch {
    return { done, bytesSaved: 0 };
  }
}

export async function getOfflineResumeInfo(
  episodeKey: string
): Promise<{ bytesSaved: number; nextChunkIndex: number }> {
  try {
    const db = await openOfflineDb();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(CHUNKS_STORE, 'readonly');
      const idx = tx.objectStore(CHUNKS_STORE).index('byEpisode');
      const req = idx.getAll(IDBKeyRange.only(episodeKey));
      req.onsuccess = () => {
        const rows = (req.result as ChunkRecord[]) || [];
        rows.sort((a, b) => a.index - b.index);
        let bytesSaved = 0;
        let expected = 0;
        for (const r of rows) {
          if (r.index !== expected) break;
          bytesSaved += r.data.byteLength;
          expected++;
        }
        resolve({ bytesSaved, nextChunkIndex: expected });
      };
      req.onerror = () => reject(req.error);
    });
  } catch {
    return { bytesSaved: 0, nextChunkIndex: 0 };
  }
}

export async function finalizeOfflineMp4(
  episodeKey: string,
  mimeType: string,
  totalBytes: number,
  chunkCount: number
): Promise<void> {
  const db = await openOfflineDb();
  const manifest: ManifestRecord = {
    episodeKey,
    type: 'mp4',
    mimeType: mimeType || 'video/mp4',
    totalBytes,
    chunkCount,
    savedAt: Date.now()
  };
  await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(MANIFESTS_STORE, 'readwrite');
    tx.objectStore(MANIFESTS_STORE).put(manifest);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error || new Error('Erreur sauvegarde manifest'));
  });
}

function qualityToHeight(quality: DownloadQuality): number {
  switch (quality) {
    case '1080p':
      return 1080;
    case '720p':
      return 720;
    case '480p':
      return 480;
    case '360p':
      return 360;
    case '240p':
      return 240;
    default:
      return 1080;
  }
}

export function parseHlsMasterBestVariant(
  m3u8Text: string,
  masterUrl: string,
  targetQuality: DownloadQuality
): string {
  const lines = m3u8Text.split(/\r?\n/);
  const variants: Array<{ uri: string; height: number; bandwidth: number }> = [];

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (!line.startsWith('#EXT-X-STREAM-INF:')) continue;

    let nextUri = '';
    for (let j = i + 1; j < lines.length; j++) {
      const candidate = lines[j].trim();
      if (candidate && !candidate.startsWith('#')) {
        nextUri = candidate;
        break;
      }
    }
    if (!nextUri) continue;

    const resMatch = line.match(/RESOLUTION=\d+x(\d+)/i);
    const bwMatch = line.match(/BANDWIDTH=(\d+)/i);
    const height = resMatch ? Number(resMatch[1]) : 0;
    const bandwidth = bwMatch ? Number(bwMatch[1]) : 0;
    try {
      const resolved = new URL(nextUri, masterUrl).toString();
      variants.push({ uri: resolved, height, bandwidth });
    } catch {
      // Ignorer URI invalide
    }
  }

  if (variants.length === 0) return masterUrl;

  if (targetQuality === 'Auto') {
    return variants.sort((a, b) => b.height - a.height || b.bandwidth - a.bandwidth)[0].uri;
  }

  const maxH = qualityToHeight(targetQuality);
  const fitting = variants
    .filter(v => v.height > 0 && v.height <= maxH)
    .sort((a, b) => b.height - a.height || b.bandwidth - a.bandwidth);
  if (fitting.length > 0) return fitting[0].uri;

  const smallest = variants
    .filter(v => v.height > 0)
    .sort((a, b) => a.height - b.height || a.bandwidth - b.bandwidth);
  return (smallest[0] || variants[0]).uri;
}

export function parseHlsMediaPlaylist(
  m3u8Text: string,
  mediaUrl: string
): { template: string; segmentUrls: string[]; keyUrl?: string } {
  const lines = m3u8Text.split(/\r?\n/);
  const segmentUrls: string[] = [];
  let keyUrl: string | undefined;
  const outLines: string[] = [];

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line) {
      outLines.push(rawLine);
      continue;
    }

    if (line.startsWith('#EXT-X-KEY:')) {
      const uriMatch = line.match(/URI="([^"]+)"/i);
      if (uriMatch?.[1]) {
        try {
          keyUrl = new URL(uriMatch[1], mediaUrl).toString();
          outLines.push(line.replace(uriMatch[1], '__ANIMSTREAM_KEY_0__'));
          continue;
        } catch {
          // Garder ligne d'origine
        }
      }
      outLines.push(rawLine);
      continue;
    }

    if (line.startsWith('#EXT-X-MAP:')) {
      const uriMatch = line.match(/URI="([^"]+)"/i);
      if (uriMatch?.[1]) {
        try {
          const mapAbs = new URL(uriMatch[1], mediaUrl).toString();
          const idx = segmentUrls.length;
          segmentUrls.push(mapAbs);
          outLines.push(line.replace(uriMatch[1], `__ANIMSTREAM_SEG_${idx}__`));
          continue;
        } catch {
          // Ignorer
        }
      }
      outLines.push(rawLine);
      continue;
    }

    if (line.startsWith('#')) {
      outLines.push(rawLine);
      continue;
    }

    try {
      const segAbs = new URL(line, mediaUrl).toString();
      const idx = segmentUrls.length;
      segmentUrls.push(segAbs);
      outLines.push(`__ANIMSTREAM_SEG_${idx}__`);
    } catch {
      outLines.push(rawLine);
    }
  }

  return {
    template: outLines.join('\n'),
    segmentUrls,
    keyUrl
  };
}

export async function downloadHlsToIndexedDb(params: {
  episodeKey: string;
  m3u8Url: string;
  referer?: string;
  targetQuality: DownloadQuality;
  signal: AbortSignal;
  onProgress: (pct: number, speedMeta: string, totalBytes: number) => void;
}): Promise<{ totalBytes: number; segmentCount: number }> {
  const { episodeKey, m3u8Url, referer = '', targetQuality, signal, onProgress } = params;

  await requestPersistentHeavyStorage();

  const masterRes = await fetchWithWifiRetry(m3u8Url, {
    referer: referer || m3u8Url,
    signal,
    timeoutMs: 12_000,
    maxRetries: 3
  });
  const masterText = await masterRes.text();
  if (!masterText.includes('#EXTM3U')) {
    throw new Error('Flux HLS invalide ou expiré');
  }

  let mediaUrl = m3u8Url;
  let mediaText = masterText;
  if (masterText.includes('#EXT-X-STREAM-INF:')) {
    mediaUrl = parseHlsMasterBestVariant(masterText, m3u8Url, targetQuality);
    if (mediaUrl !== m3u8Url) {
      const mediaRes = await fetchWithWifiRetry(mediaUrl, {
        referer: referer || m3u8Url,
        signal,
        timeoutMs: 12_000,
        maxRetries: 3
      });
      mediaText = await mediaRes.text();
    }
  }

  const parsed = parseHlsMediaPlaylist(mediaText, mediaUrl);
  if (parsed.segmentUrls.length === 0) {
    throw new Error('Aucun segment vidéo détecté dans le flux HLS');
  }

  let hasKey = false;
  if (parsed.keyUrl) {
    const keyRes = await fetchWithWifiRetry(parsed.keyUrl, {
      referer: mediaUrl,
      signal,
      timeoutMs: 12_000,
      maxRetries: 3
    });
    const keyBuf = new Uint8Array(await keyRes.arrayBuffer());
    await storeOfflineChunk(episodeKey, -1, keyBuf);
    hasKey = true;
  }

  const totalSegments = parsed.segmentUrls.length;
  const { done } = await getCompletedBlockIndices(episodeKey);
  const queue: number[] = [];
  for (let i = 0; i < totalSegments; i++) {
    if (!done.has(i)) queue.push(i);
  }
  let completedCount = done.size;
  let totalBytes = 0;
  const startedAt = Date.now();

  const formatMeta = () => {
    const elapsedSec = Math.max(0.5, (Date.now() - startedAt) / 1000);
    const bytesPerSec = totalBytes / elapsedSec;
    const mbPerSec = bytesPerSec / (1024 * 1024);
    const speed =
      bytesPerSec > 0
        ? mbPerSec >= 1
          ? `${mbPerSec.toFixed(1)} Mo/s`
          : `${Math.max(1, Math.round(bytesPerSec / 1024))} Ko/s`
        : '';
    const sizeMb = totalBytes / (1024 * 1024);
    const sizeLabel = sizeMb >= 1024 ? `${(sizeMb / 1024).toFixed(1)} Go` : `${Math.max(1, Math.round(sizeMb))} Mo`;
    return [speed, sizeLabel].filter(Boolean).join(' · ');
  };

  // 8 workers parallèles avec file partagée et ré-injection des segments bloqués
  const workerCount = Math.min(8, Math.max(1, queue.length));
  const workerLimit = { value: workerCount };
  const retriesBySeg = new Map<number, number>();
  const workers = Array.from({ length: workerCount }, async (_unused, workerIdx) => {
    while (true) {
      if (signal.aborted) {
        throw new DOMException('Aborted', 'AbortError');
      }
      while (workerIdx >= workerLimit.value && queue.length > 0) {
        await new Promise(r => setTimeout(r, 250));
      }
      const idx = queue.shift();
      if (idx === undefined) break;

      const segUrl = parsed.segmentUrls[idx];
      try {
        const segRes = await fetchWithWifiRetry(segUrl, {
          referer: mediaUrl,
          signal,
          timeoutMs: 15_000,
          maxRetries: 2
        });
        const buf = new Uint8Array(await segRes.arrayBuffer());
        await storeOfflineChunk(episodeKey, idx, buf);
        done.add(idx);
        totalBytes += buf.byteLength;
        completedCount++;
        const pct = Math.min(99, Math.round((completedCount / totalSegments) * 100));
        onProgress(pct, formatMeta(), totalBytes);
      } catch (err) {
        if (signal.aborted) throw err;
        const attempts = (retriesBySeg.get(idx) ?? 0) + 1;
        retriesBySeg.set(idx, attempts);
        if (attempts <= 3) {
          queue.push(idx);
          await new Promise(r => setTimeout(r, 180));
        } else {
          throw err;
        }
      }
    }
  });

  await Promise.all(workers);

  const db = await openOfflineDb();
  const manifest: ManifestRecord = {
    episodeKey,
    type: 'hls',
    mimeType: 'application/vnd.apple.mpegurl',
    totalBytes,
    chunkCount: totalSegments,
    playlistTemplate: parsed.template,
    hasKey,
    savedAt: Date.now()
  };
  await new Promise<void>((resolve, reject) => {
    const tx = db.transaction(MANIFESTS_STORE, 'readwrite');
    tx.objectStore(MANIFESTS_STORE).put(manifest);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error || new Error('Erreur sauvegarde HLS'));
  });

  return { totalBytes, segmentCount: totalSegments };
}

export async function assembleOfflineMedia(
  episodeKey: string,
  legacyStreamUrl?: string
): Promise<{ url: string; isHls: boolean } | null> {
  try {
    const db = await openOfflineDb();
    const manifest = await new Promise<ManifestRecord | undefined>((resolve, reject) => {
      const tx = db.transaction(MANIFESTS_STORE, 'readonly');
      const req = tx.objectStore(MANIFESTS_STORE).get(episodeKey);
      req.onsuccess = () => resolve(req.result as ManifestRecord | undefined);
      req.onerror = () => reject(req.error);
    });

    if (manifest) {
      const chunks = await new Promise<ChunkRecord[]>((resolve, reject) => {
        const tx = db.transaction(CHUNKS_STORE, 'readonly');
        const idx = tx.objectStore(CHUNKS_STORE).index('byEpisode');
        const req = idx.getAll(IDBKeyRange.only(episodeKey));
        req.onsuccess = () => resolve((req.result as ChunkRecord[]) || []);
        req.onerror = () => reject(req.error);
      });
      chunks.sort((a, b) => a.index - b.index);

      if (manifest.type === 'mp4') {
        const parts = chunks.map(c => c.data);
        const blob = new Blob(parts, { type: manifest.mimeType || 'video/mp4' });
        const blobUrl = URL.createObjectURL(blob);
        activeBlobUrls.add(blobUrl);
        return { url: blobUrl, isHls: false };
      }

      if (manifest.type === 'hls' && manifest.playlistTemplate) {
        let playlist = manifest.playlistTemplate;
        for (const chunk of chunks) {
          if (chunk.index === -1) {
            const keyUrl = URL.createObjectURL(new Blob([chunk.data]));
            activeBlobUrls.add(keyUrl);
            playlist = playlist.replace('__ANIMSTREAM_KEY_0__', keyUrl);
          } else {
            const segUrl = URL.createObjectURL(new Blob([chunk.data], { type: 'video/mp2t' }));
            activeBlobUrls.add(segUrl);
            playlist = playlist.replace(`__ANIMSTREAM_SEG_${chunk.index}__`, segUrl);
          }
        }
        const m3u8Blob = new Blob([playlist], { type: 'application/vnd.apple.mpegurl' });
        const m3u8BlobUrl = URL.createObjectURL(m3u8Blob);
        activeBlobUrls.add(m3u8BlobUrl);
        return { url: m3u8BlobUrl, isHls: true };
      }
    }
  } catch {
    // Fallback sur Cache API héritée
  }

  if (legacyStreamUrl && typeof caches !== 'undefined') {
    try {
      const cache = await caches.open(LEGACY_CACHE_NAME);
      const cached = await cache.match(legacyStreamUrl);
      if (cached) {
        const blob = await cached.blob();
        const url = URL.createObjectURL(blob);
        activeBlobUrls.add(url);
        return { url, isHls: false };
      }
    } catch {
      // Ignorer
    }
  }

  return null;
}

export function revokeAllActiveOfflineUrls(): void {
  for (const url of activeBlobUrls) {
    try {
      URL.revokeObjectURL(url);
    } catch {
      // Ignorer
    }
  }
  activeBlobUrls.clear();
}

export async function deleteOfflineMedia(
  episodeKey: string,
  legacyStreamUrl?: string
): Promise<void> {
  try {
    const db = await openOfflineDb();
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction([CHUNKS_STORE, MANIFESTS_STORE], 'readwrite');
      tx.objectStore(MANIFESTS_STORE).delete(episodeKey);
      const idx = tx.objectStore(CHUNKS_STORE).index('byEpisode');
      const cursorReq = idx.openKeyCursor(IDBKeyRange.only(episodeKey));
      cursorReq.onsuccess = () => {
        const cursor = cursorReq.result;
        if (cursor) {
          tx.objectStore(CHUNKS_STORE).delete(cursor.primaryKey);
          cursor.continue();
        }
      };
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } catch {
    // Ignorer
  }

  if (legacyStreamUrl && typeof caches !== 'undefined') {
    try {
      const cache = await caches.open(LEGACY_CACHE_NAME);
      await cache.delete(legacyStreamUrl);
    } catch {
      // Ignorer
    }
  }
}
