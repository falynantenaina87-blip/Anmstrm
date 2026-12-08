import {
  fetchWithWifiRetry,
  finalizeOfflineMp4,
  getCompletedBlockIndices,
  requestPersistentHeavyStorage,
  storeOfflineChunk
} from './heavyOfflineStorage';

export class RequeueBlockException extends Error {
  constructor(message = 'Block stalled or throttled, requeuing') {
    super(message);
    this.name = 'RequeueBlockException';
  }
}

export interface WorkerState {
  lastProgressAt: number;
  windowStartMs: number;
  windowBytes: number;
  currentSpeedBps: number;
}

export function createWorkerState(now: number = Date.now()): WorkerState {
  return {
    lastProgressAt: now,
    windowStartMs: now,
    windowBytes: 0,
    currentSpeedBps: 0
  };
}

export function delayWithAbort(ms: number, signal?: AbortSignal): Promise<void> {
  if (signal?.aborted) {
    return Promise.reject(new DOMException('Aborted', 'AbortError'));
  }
  return new Promise<void>((resolve, reject) => {
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      reject(new DOMException('Aborted', 'AbortError'));
    };
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

export function shouldRequeueWorker(
  ws: WorkerState,
  globalSpeedBps: number,
  now: number,
  stallIdleMs: number,
  stallSlowWindowMs: number,
  minGlobalSpeedForSlowCheck: number,
  slowWorkerThresholdBps: number
): boolean {
  if (now - ws.lastProgressAt >= stallIdleMs) {
    return true;
  }
  if (
    globalSpeedBps >= minGlobalSpeedForSlowCheck &&
    now - ws.windowStartMs >= stallSlowWindowMs &&
    ws.currentSpeedBps < slowWorkerThresholdBps
  ) {
    return true;
  }
  return false;
}

export const DirectDownloaderConfig = {
  BLOCK: 3 * 1024 * 1024, // 3 Mo
  WORKERS: 8,
  BUF: 128 * 1024, // 128 Ko
  STALL_IDLE_MS: 15_000,
  STALL_SLOW_WINDOW_MS: 8_000,
  MIN_GLOBAL_SPEED_FOR_SLOW_CHECK: 300_000, // 300 Ko/s
  SLOW_WORKER_THRESHOLD_BPS: 20_000 // 20 Ko/s
} as const;

function formatTransferMeta(bytesPerSec: number, totalOrReceivedBytes: number): string {
  const mbPerSec = bytesPerSec / (1024 * 1024);
  const speedLabel =
    bytesPerSec > 0
      ? mbPerSec >= 1
        ? `${mbPerSec.toFixed(1)} Mo/s`
        : `${Math.max(1, Math.round(bytesPerSec / 1024))} Ko/s`
      : '';
  const mbTotal = totalOrReceivedBytes / (1024 * 1024);
  const sizeLabel =
    totalOrReceivedBytes > 0
      ? mbTotal >= 1024
        ? `${(mbTotal / 1024).toFixed(1)} Go`
        : `${Math.max(1, Math.round(mbTotal))} Mo`
      : '';
  return [speedLabel, sizeLabel].filter(Boolean).join(' · ');
}

function blockByteLength(idx: number, total: number, blockSize: number): number {
  const start = idx * blockSize;
  const end = Math.min(total - 1, (idx + 1) * blockSize - 1);
  return Math.max(0, end - start + 1);
}

async function probeDirectSource(
  url: string,
  referer: string,
  signal: AbortSignal
): Promise<{ total: number; supportsRange: boolean; mimeType: string }> {
  const res = await fetchWithWifiRetry(url, {
    referer,
    range: 'bytes=0-0',
    signal,
    timeoutMs: 18_000,
    maxRetries: 3
  });

  const ct = (res.headers.get('content-type') || 'video/mp4').toLowerCase();
  if (ct.includes('text/html')) {
    await res.body?.cancel().catch(() => undefined);
    throw new Error('Lien protégé ou expiré (HTML reçu)');
  }

  const contentRange = res.headers.get('content-range') || '';
  const acceptRanges = (res.headers.get('accept-ranges') || '').toLowerCase();
  const contentLength = Number(res.headers.get('content-length') || 0);
  await res.body?.cancel().catch(() => undefined);

  const rangeMatch = contentRange.match(/\/(\d+)\s*$/);
  const totalFromRange = rangeMatch ? Number(rangeMatch[1]) : 0;
  const total = totalFromRange > 0 ? totalFromRange : contentLength;
  const supportsRange =
    (res.status === 206 || acceptRanges.includes('bytes')) && totalFromRange > 0;

  return {
    total: Number.isFinite(total) && total > 0 ? total : 0,
    supportsRange,
    mimeType: ct || 'video/mp4'
  };
}

async function fetchBlock(params: {
  episodeKey: string;
  url: string;
  referer: string;
  idx: number;
  total: number;
  downloadedRef: { value: number };
  globalSpeedRef: { value: number };
  ws: WorkerState;
  workerLimitRef: { value: number };
  maxWorkers: number;
  outerSignal: AbortSignal;
  onReportProgress: () => void;
}): Promise<void> {
  const {
    episodeKey,
    url,
    referer,
    idx,
    total,
    downloadedRef,
    globalSpeedRef,
    ws,
    workerLimitRef,
    maxWorkers,
    outerSignal,
    onReportProgress
  } = params;

  const {
    BLOCK,
    BUF,
    STALL_IDLE_MS,
    STALL_SLOW_WINDOW_MS,
    MIN_GLOBAL_SPEED_FOR_SLOW_CHECK,
    SLOW_WORKER_THRESHOLD_BPS
  } = DirectDownloaderConfig;

  const start = idx * BLOCK;
  const end = Math.min(total - 1, (idx + 1) * BLOCK - 1);
  const expectedLen = end - start + 1;

  const blockAbort = new AbortController();
  let stallTriggered = false;

  const now0 = Date.now();
  ws.lastProgressAt = now0;
  ws.windowStartMs = now0;
  ws.windowBytes = 0;
  ws.currentSpeedBps = 0;

  const onOuterAbort = () => blockAbort.abort();
  outerSignal.addEventListener('abort', onOuterAbort, { once: true });

  const watchdog = setInterval(() => {
    const now = Date.now();
    if (
      shouldRequeueWorker(
        ws,
        globalSpeedRef.value,
        now,
        STALL_IDLE_MS,
        STALL_SLOW_WINDOW_MS,
        MIN_GLOBAL_SPEED_FOR_SLOW_CHECK,
        SLOW_WORKER_THRESHOLD_BPS
      )
    ) {
      stallTriggered = true;
      const curLimit = workerLimitRef.value;
      if (curLimit > 2) {
        workerLimitRef.value = Math.max(2, curLimit - 1);
      }
      blockAbort.abort();
    }
  }, 1000);

  let blockReceived = 0;
  try {
    let response: Response;
    try {
      response = await fetchWithWifiRetry(url, {
        referer,
        range: `bytes=${start}-${end}`,
        signal: blockAbort.signal,
        timeoutMs: STALL_IDLE_MS,
        maxRetries: 1
      });
    } catch (err) {
      if (outerSignal.aborted) throw err;
      if (stallTriggered) throw new RequeueBlockException(`Worker stalled on block ${idx}`);
      const msg = err instanceof Error ? err.message : '';
      if (/429|503/.test(msg)) {
        workerLimitRef.value = Math.max(1, Math.floor(workerLimitRef.value / 2));
        throw new RequeueBlockException(`Server throttled block ${idx}`);
      }
      if (/délai|réseau|wi-fi/i.test(msg)) {
        throw new RequeueBlockException(`Transient timeout on block ${idx}`);
      }
      throw err;
    }

    const ct = (response.headers.get('content-type') || '').toLowerCase();
    if (ct.includes('text/html')) {
      await response.body?.cancel().catch(() => undefined);
      throw new Error('Lien protégé ou expiré (HTML reçu)');
    }

    const blockBuf = new Uint8Array(expectedLen);
    const reader = response.body?.getReader();

    if (!reader) {
      const arr = new Uint8Array(await response.arrayBuffer());
      const copyLen = Math.min(expectedLen, arr.byteLength);
      blockBuf.set(arr.subarray(0, copyLen), 0);
      blockReceived = copyLen;
      downloadedRef.value += copyLen;
      ws.lastProgressAt = Date.now();
      onReportProgress();
    } else {
      while (true) {
        if (outerSignal.aborted) {
          await reader.cancel().catch(() => undefined);
          throw new DOMException('Aborted', 'AbortError');
        }
        if (stallTriggered) {
          await reader.cancel().catch(() => undefined);
          throw new RequeueBlockException(`Worker stalled on block ${idx}`);
        }

        const { done, value } = await reader.read();
        if (done) break;
        if (!value || value.byteLength === 0) continue;

        let offsetInChunk = 0;
        while (offsetInChunk < value.byteLength && blockReceived < expectedLen) {
          const sliceLen = Math.min(
            BUF,
            value.byteLength - offsetInChunk,
            expectedLen - blockReceived
          );
          blockBuf.set(value.subarray(offsetInChunk, offsetInChunk + sliceLen), blockReceived);
          blockReceived += sliceLen;
          offsetInChunk += sliceLen;
          downloadedRef.value += sliceLen;

          const now = Date.now();
          ws.lastProgressAt = now;
          ws.windowBytes += sliceLen;
          const winElapsed = now - ws.windowStartMs;
          if (winElapsed >= 1000) {
            ws.currentSpeedBps = Math.round((ws.windowBytes * 1000) / Math.max(1, winElapsed));
            if (winElapsed >= 4000) {
              ws.windowStartMs = now;
              ws.windowBytes = 0;
            }
          }
        }

        onReportProgress();
      }
    }

    if (blockReceived < expectedLen) {
      throw new RequeueBlockException(`Incomplete block ${idx} (${blockReceived}/${expectedLen})`);
    }

    await storeOfflineChunk(episodeKey, idx, blockBuf);

    if (workerLimitRef.value < maxWorkers && ws.currentSpeedBps >= SLOW_WORKER_THRESHOLD_BPS * 2) {
      workerLimitRef.value = Math.min(maxWorkers, workerLimitRef.value + 1);
    }
  } catch (err) {
    if (blockReceived > 0 && !(err instanceof DOMException && err.name === 'AbortError')) {
      downloadedRef.value = Math.max(0, downloadedRef.value - blockReceived);
    }
    if (outerSignal.aborted) {
      throw new DOMException('Aborted', 'AbortError');
    }
    if (stallTriggered && !(err instanceof RequeueBlockException)) {
      if (blockReceived > 0) {
        downloadedRef.value = Math.max(0, downloadedRef.value - blockReceived);
      }
      throw new RequeueBlockException(`Stall on block ${idx}`);
    }
    throw err;
  } finally {
    clearInterval(watchdog);
    outerSignal.removeEventListener('abort', onOuterAbort);
  }
}

async function downloadSingleStreamFallback(params: {
  episodeKey: string;
  url: string;
  referer: string;
  maxBytes: number;
  signal: AbortSignal;
  onProgress: (pct: number, speedMeta: string) => void;
}): Promise<{ totalBytes: number; mimeType: string }> {
  const { episodeKey, url, referer, maxBytes, signal, onProgress } = params;
  const { BLOCK } = DirectDownloaderConfig;

  const response = await fetchWithWifiRetry(url, {
    referer,
    signal,
    timeoutMs: 28_000,
    maxRetries: 4
  });

  const ct = (response.headers.get('content-type') || 'video/mp4').toLowerCase();
  if (ct.includes('text/html')) {
    await response.body?.cancel().catch(() => undefined);
    throw new Error('Lien protégé ou expiré (HTML reçu)');
  }

  const totalExpected = Number(response.headers.get('content-length') || 0);
  if (totalExpected > maxBytes) {
    await response.body?.cancel().catch(() => undefined);
    throw new Error('Fichier supérieur à 500 Mo');
  }

  let chunkIdx = 0;
  let received = 0;
  let pendingParts: Uint8Array[] = [];
  let pendingLen = 0;
  let lastReportAt = Date.now();
  let lastReportBytes = 0;

  const flush = async () => {
    if (pendingLen === 0) return;
    const merged = new Uint8Array(pendingLen);
    let offset = 0;
    for (const part of pendingParts) {
      merged.set(part, offset);
      offset += part.byteLength;
    }
    await storeOfflineChunk(episodeKey, chunkIdx++, merged);
    pendingParts = [];
    pendingLen = 0;
  };

  const reader = response.body?.getReader();
  if (!reader) {
    const arr = new Uint8Array(await response.arrayBuffer());
    if (arr.byteLength > maxBytes) throw new Error('Fichier supérieur à 500 Mo');
    await storeOfflineChunk(episodeKey, 0, arr);
    await finalizeOfflineMp4(episodeKey, ct, arr.byteLength, 1);
    return { totalBytes: arr.byteLength, mimeType: ct };
  }

  while (true) {
    if (signal.aborted) {
      await reader.cancel().catch(() => undefined);
      throw new DOMException('Aborted', 'AbortError');
    }
    const { done, value } = await reader.read();
    if (done) {
      await flush();
      break;
    }
    if (!value || value.byteLength === 0) continue;

    received += value.byteLength;
    if (received > maxBytes) {
      await reader.cancel().catch(() => undefined);
      throw new Error('Fichier supérieur à 500 Mo');
    }

    pendingParts.push(value);
    pendingLen += value.byteLength;
    if (pendingLen >= BLOCK) {
      await flush();
    }

    const now = Date.now();
    const elapsed = now - lastReportAt;
    if (elapsed >= 450) {
      const bps = ((received - lastReportBytes) * 1000) / Math.max(1, elapsed);
      const pct = totalExpected > 0 ? Math.min(99, Math.round((received / totalExpected) * 100)) : 0;
      onProgress(pct, formatTransferMeta(bps, totalExpected || received));
      lastReportAt = now;
      lastReportBytes = received;
    }
  }

  const finalSize = totalExpected || received;
  await finalizeOfflineMp4(episodeKey, ct, finalSize, chunkIdx);
  return { totalBytes: finalSize, mimeType: ct };
}

export const DirectDownloader = {
  ...DirectDownloaderConfig,

  async parallel(params: {
    episodeKey: string;
    url: string;
    referer?: string;
    maxBytes?: number;
    signal: AbortSignal;
    onProgress: (pct: number, speedMeta: string) => void;
  }): Promise<{ totalBytes: number; mimeType: string }> {
    const {
      episodeKey,
      url,
      referer = '',
      maxBytes = 500 * 1024 * 1024,
      signal,
      onProgress
    } = params;

    await requestPersistentHeavyStorage();

    const probe = await probeDirectSource(url, referer, signal);
    if (probe.total > maxBytes) {
      throw new Error('Fichier supérieur à 500 Mo');
    }

    if (!probe.supportsRange || probe.total <= 0) {
      return downloadSingleStreamFallback({
        episodeKey,
        url,
        referer,
        maxBytes,
        signal,
        onProgress
      });
    }

    const total = probe.total;
    const { BLOCK, WORKERS } = DirectDownloaderConfig;
    const blocks = Math.max(1, Math.ceil(total / BLOCK));
    const { done } = await getCompletedBlockIndices(episodeKey);

    // Filter out any invalid indices if total changed
    for (const d of Array.from(done)) {
      if (d < 0 || d >= blocks) done.delete(d);
    }

    const queue: number[] = [];
    for (let i = 0; i < blocks; i++) {
      if (!done.has(i)) queue.push(i);
    }

    let initialDownloaded = 0;
    for (const idx of done) {
      initialDownloaded += blockByteLength(idx, total, BLOCK);
    }

    const downloadedRef = { value: initialDownloaded };
    const globalSpeedRef = { value: 0 };
    const n = Math.min(WORKERS, Math.max(1, queue.length));
    const workers: WorkerState[] = Array.from({ length: n }, () => createWorkerState());
    const workerLimitRef = { value: n };

    let lastReportAt = Date.now();
    let lastReportBytes = initialDownloaded;

    const reportProgress = () => {
      const now = Date.now();
      const elapsed = now - lastReportAt;
      if (elapsed >= 400) {
        const delta = Math.max(0, downloadedRef.value - lastReportBytes);
        const bps = Math.round((delta * 1000) / Math.max(1, elapsed));
        globalSpeedRef.value = bps;
        const pct = Math.min(99, Math.round((downloadedRef.value / total) * 100));
        onProgress(pct, formatTransferMeta(bps, total));
        lastReportAt = now;
        lastReportBytes = downloadedRef.value;
      }
    };

    if (queue.length > 0) {
      let consecutiveRequeues = 0;
      await Promise.all(
        Array.from({ length: n }, async (_unused, workerIdx) => {
          const ws = workers[workerIdx];
          while (true) {
            if (signal.aborted) {
              throw new DOMException('Aborted', 'AbortError');
            }
            while (workerIdx >= workerLimitRef.value && queue.length > 0) {
              await delayWithAbort(250, signal);
            }
            const idx = queue.shift();
            if (idx === undefined) break;

            try {
              await fetchBlock({
                episodeKey,
                url,
                referer,
                idx,
                total,
                downloadedRef,
                globalSpeedRef,
                ws,
                workerLimitRef,
                maxWorkers: n,
                outerSignal: signal,
                onReportProgress: reportProgress
              });
              done.add(idx);
              consecutiveRequeues = 0;
            } catch (err) {
              if (err instanceof RequeueBlockException) {
                consecutiveRequeues++;
                if (consecutiveRequeues > Math.max(24, blocks * 3)) {
                  throw new Error('Connexion Wi-Fi trop instable pendant le téléchargement');
                }
                queue.push(idx);
                await delayWithAbort(180, signal);
              } else {
                throw err;
              }
            }
          }
        })
      );
    }

    await finalizeOfflineMp4(episodeKey, probe.mimeType, total, blocks);
    return { totalBytes: total, mimeType: probe.mimeType };
  }
};
