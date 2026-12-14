import {
  DownloadLanguage,
  DownloadQuality,
  EpisodeQualityState,
  GroupedEpisode,
  LanguageCode,
  MergedLecteur
} from '../types';
import { isVoeLecteur } from './catalogLogic';

export const DOWNLOAD_LANGUAGES: DownloadLanguage[] = ['VF', 'VOSTFR'];

export function normalizeDownloadLanguage(
  lang?: LanguageCode | string | null
): DownloadLanguage | null {
  const upper = (lang || '').trim().toUpperCase();
  if (upper === 'VF' || upper === 'FR' || upper === 'FRENCH' || upper === 'VFF' || upper === 'TRUEFRENCH' || upper === 'VFQ') {
    return 'VF';
  }
  if (upper === 'VOSTFR' || upper === 'SUBFRENCH' || upper === 'VOST') {
    return 'VOSTFR';
  }
  return null;
}

export function lecteurMatchesDownloadLanguage(
  lecteurLang: LanguageCode | string | undefined | null,
  targetLang: DownloadLanguage
): boolean {
  const upper = (lecteurLang || '').trim().toUpperCase();
  if (targetLang === 'VF') {
    return upper === 'VF' || upper === 'FR' || upper === 'FRENCH' || upper === 'VFF' || upper === 'TRUEFRENCH' || upper === 'VFQ';
  }
  return upper === 'VOSTFR' || upper === 'SUBFRENCH' || upper === 'VOST';
}

export function getEpisodeAvailableDownloadLanguages(
  ep: Pick<GroupedEpisode, 'languages' | 'lecteurs' | 'lecteursLoaded'>
): DownloadLanguage[] {
  const activeLecteurs = ep.lecteurs.filter(l => l.statut === 'actif' && l.url_iframe.trim());
  const sourceLangs: Array<LanguageCode | string> =
    activeLecteurs.length > 0
      ? activeLecteurs.map(l => l.langue)
      : ep.lecteurs.length > 0
      ? ep.lecteurs.map(l => l.langue)
      : ep.languages;

  const available: DownloadLanguage[] = [];
  if (sourceLangs.some(l => lecteurMatchesDownloadLanguage(l, 'VF'))) {
    available.push('VF');
  }
  if (sourceLangs.some(l => lecteurMatchesDownloadLanguage(l, 'VOSTFR'))) {
    available.push('VOSTFR');
  }
  // If lecteurs are not hydrated yet and ep.languages is empty, allow choosing VF or VOSTFR
  if (available.length === 0 && !ep.lecteursLoaded && sourceLangs.length === 0) {
    return ['VF', 'VOSTFR'];
  }
  return available;
}

export interface RobotDetectedStream {
  lecteurId: string;
  serverName: string;
  language: string;
  iframeUrl: string;
  streamUrl: string;
  qualities: DownloadQuality[];
  isDirectFile: boolean;
  isAdaptive: boolean;
  contentLength?: number;
  reachable: boolean;
}

export interface EpisodeDetectionResult {
  qualities: DownloadQuality[];
  results: RobotDetectedStream[];
  bestStream: RobotDetectedStream | null;
  robotsUsed: number;
}

interface CacheEntry {
  expiresAt: number;
  detectedAt: number;
  result: EpisodeDetectionResult;
}

const DETECTION_TTL_MS = 15 * 60 * 1000;
const TOKENIZED_STREAM_TTL_MS = 2 * 60 * 1000;
const NON_TOKENIZED_FRESH_MS = 5 * 60 * 1000;
const detectionCache = new Map<string, CacheEntry>();
const inFlightDetections = new Map<string, Promise<EpisodeDetectionResult>>();

function getDetectionCacheKey(
  cacheKey: string,
  languageFilter?: LanguageCode | DownloadLanguage | null
): string {
  return `${cacheKey}::${languageFilter || 'ALL'}`;
}

export function clearDetectionCacheForEpisode(episodeKey: string): void {
  const prefix = `${episodeKey}::`;
  for (const key of detectionCache.keys()) {
    if (key === episodeKey || key.startsWith(prefix)) {
      detectionCache.delete(key);
    }
  }
}

const EXPIRING_TOKEN_PATTERNS = [
  'token=',
  'expires=',
  'expiry=',
  'md5=',
  'sig=',
  'hash=',
  '&e=',
  '?e=',
  '&st=',
  '?st=',
  'get_video'
];

export function hasExpiringTokenUrl(url?: string | null): boolean {
  if (!url) return false;
  const lower = url.trim().toLowerCase();
  return EXPIRING_TOKEN_PATTERNS.some(p => lower.includes(p));
}

export function isStreamEntryExpired(
  detectedAt: number | undefined,
  streamUrl?: string | null,
  now: number = Date.now()
): boolean {
  if (!streamUrl) return true;
  if (!detectedAt) return hasExpiringTokenUrl(streamUrl);
  const maxAge = hasExpiringTokenUrl(streamUrl)
    ? TOKENIZED_STREAM_TTL_MS
    : NON_TOKENIZED_FRESH_MS;
  return now - detectedAt > maxAge;
}

const AD_DECOY_PATTERNS = [
  'vast',
  'vmap',
  'preroll',
  'postroll',
  'doubleclick',
  'googlesyndication',
  'googleadservices',
  'imasdk',
  'popads',
  'popcash',
  'popunder',
  'adsterra',
  'exoclick',
  'juicyads',
  'propellerads',
  'hilltopads',
  'admaven',
  'monetag',
  'clickadu',
  'blank.mp4',
  'empty.mp4',
  'sample.mp4',
  '/ads/',
  'adserver',
  'adservice'
];

export function isLikelyDecoyUrl(url: string): boolean {
  const lower = url.trim().toLowerCase();
  return AD_DECOY_PATTERNS.some(p => lower.includes(p));
}

const QUALITY_ORDER: Record<DownloadQuality, number> = {
  Auto: -1,
  '1080p': 0,
  '720p': 1,
  '480p': 2,
  '360p': 3,
  '240p': 4
};

export function sortQualitiesDesc(qualities: DownloadQuality[]): DownloadQuality[] {
  return Array.from(new Set(qualities.filter(q => q !== 'Auto'))).sort(
    (a, b) => QUALITY_ORDER[a] - QUALITY_ORDER[b]
  );
}

export function adjustVoeStreamQualityUrl(url: string, targetQuality: DownloadQuality): string {
  if (!url) return url;
  if (targetQuality === '480p' || targetQuality === '360p' || targetQuality === '240p') {
    return url.replace(/_(?:n|h)(\/index-v\d|\.m3u8)/i, '_l$1');
  }
  if (targetQuality === '720p') {
    return url.replace(/_(?:n|l)(\/index-v\d|\.m3u8)/i, '_h$1');
  }
  if (targetQuality === '1080p') {
    return url.replace(/_(?:l|h)(\/index-v\d|\.m3u8)/i, '_n$1');
  }
  return url;
}

export function extractQualitiesFromLabel(text: string): DownloadQuality[] {
  const found = new Set<DownloadQuality>();
  const upper = text.toUpperCase();
  if (upper.includes('1080') || upper.includes('FHD') || upper.includes('FULL HD')) found.add('1080p');
  if (upper.includes('720') || (upper.includes('HD') && !upper.includes('FHD'))) found.add('720p');
  if (upper.includes('480') || upper.includes('SD')) found.add('480p');
  if (upper.includes('360')) found.add('360p');
  if (upper.includes('240')) found.add('240p');

  // VOE / Voembed quality suffixes in URL (e.g. jbcd9nkbexbz_n / _l / _h)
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

function isDirectFileUrl(url: string): boolean {
  const clean = url.toLowerCase().split('?')[0].split('#')[0];
  return (
    clean.endsWith('.mp4') ||
    clean.endsWith('.webm') ||
    clean.endsWith('.m4v') ||
    clean.endsWith('.mkv') ||
    clean.endsWith('.mov') ||
    url.toLowerCase().includes('videoplayback')
  );
}

function isAdaptiveUrl(url: string): boolean {
  const lower = url.toLowerCase();
  return lower.includes('.m3u8') || lower.includes('.mpd');
}

function matchesStrictLanguage(
  streamLanguage: string | undefined | null,
  languageFilter?: LanguageCode | DownloadLanguage | null
): boolean {
  if (!languageFilter) return true;
  const dlLang = normalizeDownloadLanguage(languageFilter);
  if (dlLang) {
    return lecteurMatchesDownloadLanguage(streamLanguage, dlLang);
  }
  return (streamLanguage || '').trim().toUpperCase() === String(languageFilter).trim().toUpperCase();
}

export function selectBestStreamForQuality(
  results: RobotDetectedStream[],
  targetQuality: DownloadQuality = 'Auto',
  preferDirectFile = false,
  languageFilter?: LanguageCode | DownloadLanguage | null
): RobotDetectedStream | null {
  const cleanResults = results.filter(r => !isLikelyDecoyUrl(r.streamUrl));
  if (cleanResults.length === 0) return null;

  // Strict language isolation: never silently cross-fallback VF <-> VOSTFR
  const langPool = languageFilter
    ? cleanResults.filter(r => matchesStrictLanguage(r.language, languageFilter))
    : cleanResults;

  if (langPool.length === 0) return null;

  const exactLangMatches = languageFilter
    ? langPool.filter(r => (r.language || '').trim().toUpperCase() === String(languageFilter).trim().toUpperCase())
    : langPool;
  const orderedLangPool =
    exactLangMatches.length > 0 && exactLangMatches.length < langPool.length
      ? [...exactLangMatches, ...langPool.filter(r => !exactLangMatches.includes(r))]
      : langPool;

  const pool =
    preferDirectFile && orderedLangPool.some(r => r.isDirectFile)
      ? orderedLangPool.filter(r => r.isDirectFile)
      : orderedLangPool;

  if (targetQuality === 'Auto') {
    const autoPicked = pool[0] || orderedLangPool[0] || null;
    return autoPicked;
  }

  const exactMatch = pool.find(r => r.qualities.includes(targetQuality));
  let chosen: RobotDetectedStream | null = null;
  if (exactMatch) {
    chosen = exactMatch;
  } else {
    const targetRank = QUALITY_ORDER[targetQuality];
    const scored = [...pool].sort((a, b) => {
      const aBest = a.qualities.length > 0 ? Math.min(...a.qualities.map(q => Math.abs(QUALITY_ORDER[q] - targetRank))) : 99;
      const bBest = b.qualities.length > 0 ? Math.min(...b.qualities.map(q => Math.abs(QUALITY_ORDER[q] - targetRank))) : 99;
      return aBest - bBest;
    });
    chosen = scored[0] || pool[0] || null;
  }

  if (chosen && chosen.streamUrl && /_(?:n|h|l|m|s)(?:\/index|-v\d|\.m3u8)/i.test(chosen.streamUrl)) {
    const adjustedUrl = adjustVoeStreamQualityUrl(chosen.streamUrl, targetQuality);
    if (adjustedUrl !== chosen.streamUrl) {
      return {
        ...chosen,
        streamUrl: adjustedUrl
      };
    }
  }

  return chosen;
}

function buildFallbackFromLecteurs(
  lecteurs: MergedLecteur[],
  targetQuality: DownloadQuality,
  preferDirectFile: boolean,
  languageFilter?: LanguageCode | DownloadLanguage | null
): EpisodeDetectionResult {
  const active = lecteurs.filter(
    l => l.statut === 'actif' && l.url_iframe.trim() && matchesStrictLanguage(l.langue, languageFilter)
  );
  const candidatesRaw =
    active.length > 0
      ? active
      : lecteurs.filter(l => l.url_iframe.trim() && matchesStrictLanguage(l.langue, languageFilter));
  const candidates = [...candidatesRaw].sort((a, b) => (isVoeLecteur(a) ? 0 : 1) - (isVoeLecteur(b) ? 0 : 1));

  const results: RobotDetectedStream[] = candidates
    .filter(l => !isLikelyDecoyUrl(l.url_iframe))
    .map(l => {
      const qList = extractQualitiesFromLabel(`${l.qualite} ${l.nom_serveur}`);
      const url = l.url_iframe.trim();
      const direct = isDirectFileUrl(url);
      const adaptive = isAdaptiveUrl(url);
      return {
        lecteurId: l.id,
        serverName: l.nom_serveur,
        language: normalizeDownloadLanguage(l.langue) || l.langue,
        iframeUrl: url,
        streamUrl: url,
        qualities: qList.length > 0 ? qList : ['720p', '480p'],
        isDirectFile: direct,
        isAdaptive: adaptive,
        reachable: direct || adaptive
      };
    });

  const qualities = sortQualitiesDesc(results.flatMap(r => r.qualities));
  const bestStream = selectBestStreamForQuality(results, targetQuality, preferDirectFile, languageFilter);
  return {
    qualities,
    results,
    bestStream,
    robotsUsed: candidates.length
  };
}

export function getCachedEpisodeQualities(
  episodeKey: string,
  languageFilter?: DownloadLanguage | LanguageCode | null
): EpisodeQualityState | null {
  const entry = detectionCache.get(getDetectionCacheKey(episodeKey, languageFilter));
  if (!entry || entry.expiresAt < Date.now()) {
    return null;
  }
  return {
    status: entry.result.qualities.length > 0 ? 'ready' : 'unavailable',
    qualities: entry.result.qualities,
    bestStreamUrl: entry.result.bestStream?.streamUrl,
    resolvedServerName: entry.result.bestStream?.serverName,
    resolvedLanguage: entry.result.bestStream?.language as LanguageCode | undefined,
    isDirectFile: entry.result.bestStream?.isDirectFile
  };
}

export async function detectStreamsFromLecteurs(
  cacheKey: string,
  lecteurs: MergedLecteur[],
  options: {
    targetQuality?: DownloadQuality;
    preferDirectFile?: boolean;
    languageFilter?: LanguageCode | DownloadLanguage | null;
    maxRobots?: number;
    signal?: AbortSignal;
    forceRefresh?: boolean;
  } = {}
): Promise<EpisodeDetectionResult> {
  const {
    targetQuality = 'Auto',
    preferDirectFile = false,
    languageFilter = null,
    maxRobots = 12,
    signal,
    forceRefresh = false
  } = options;

  const partitionedCacheKey = getDetectionCacheKey(cacheKey, languageFilter);

  if (!forceRefresh) {
    const cached = detectionCache.get(partitionedCacheKey);
    if (cached && cached.expiresAt > Date.now()) {
      const best = selectBestStreamForQuality(
        cached.result.results,
        targetQuality,
        preferDirectFile,
        languageFilter
      );
      const chosenUrl = best?.streamUrl;
      if (!preferDirectFile || (chosenUrl && !isStreamEntryExpired(cached.detectedAt, chosenUrl))) {
        return {
          ...cached.result,
          bestStream: best
        };
      }
    }
  } else {
    detectionCache.delete(partitionedCacheKey);
  }

  const inflightKey = `${partitionedCacheKey}::${preferDirectFile ? 'D' : 'A'}::${forceRefresh ? 'R' : 'C'}`;
  const existingFlight = inFlightDetections.get(inflightKey);
  if (existingFlight) {
    return existingFlight;
  }

  const activeLecteurs = lecteurs.filter(
    l => l.statut === 'actif' && l.url_iframe.trim() && !isLikelyDecoyUrl(l.url_iframe)
  );

  let fallbackPool: MergedLecteur[];
  if (languageFilter) {
    const scopedActive = activeLecteurs.filter(l => matchesStrictLanguage(l.langue, languageFilter));
    const exactActive = scopedActive.filter(
      l => l.langue.trim().toUpperCase() === String(languageFilter).trim().toUpperCase()
    );
    const orderedScoped = [
      ...exactActive,
      ...scopedActive.filter(l => !exactActive.includes(l))
    ];
    fallbackPool =
      orderedScoped.length > 0
        ? orderedScoped
        : lecteurs.filter(
            l =>
              l.url_iframe.trim() &&
              !isLikelyDecoyUrl(l.url_iframe) &&
              matchesStrictLanguage(l.langue, languageFilter)
          );
  } else {
    fallbackPool =
      activeLecteurs.length > 0
        ? activeLecteurs
        : lecteurs.filter(l => l.url_iframe.trim() && !isLikelyDecoyUrl(l.url_iframe));
  }

  if (fallbackPool.length === 0) {
    return { qualities: [], results: [], bestStream: null, robotsUsed: 0 };
  }

  // Priorité absolue à VOE / voembed pour les robots et les qualités (en conservant les autres)
  fallbackPool = [...fallbackPool].sort((a, b) => (isVoeLecteur(a) ? 0 : 1) - (isVoeLecteur(b) ? 0 : 1));

  const runDetection = async (): Promise<EpisodeDetectionResult> => {
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        const response = await fetch('/api/detect-streams', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          signal,
          body: JSON.stringify({
            candidates: fallbackPool.slice(0, 16).map(l => ({
              id: l.id,
              nom_serveur: l.nom_serveur,
              url_iframe: l.url_iframe,
              langue: l.langue,
              qualite: l.qualite
            })),
            targetQuality,
            maxRobots,
            preferDirectFile
          })
        });

        if (!response.ok) {
          throw new Error(`HTTP ${response.status}`);
        }

        const data = (await response.json()) as {
          availableQualities?: DownloadQuality[];
          results?: RobotDetectedStream[];
          bestStream?: RobotDetectedStream | null;
          robotsUsed?: number;
        };

        const rawServerResults = Array.isArray(data.results) ? data.results : [];
        const serverResults = rawServerResults.filter(
          r => !isLikelyDecoyUrl(r.streamUrl) && matchesStrictLanguage(r.language, languageFilter)
        );
        if (serverResults.length > 0) {
          const qualities = sortQualitiesDesc(serverResults.flatMap(r => r.qualities));
          const bestStream = selectBestStreamForQuality(
            serverResults,
            targetQuality,
            preferDirectFile,
            languageFilter
          );

          const finalResult: EpisodeDetectionResult = {
            qualities,
            results: serverResults,
            bestStream,
            robotsUsed: data.robotsUsed || fallbackPool.length
          };
          const now = Date.now();
          const ttl = hasExpiringTokenUrl(bestStream?.streamUrl)
            ? TOKENIZED_STREAM_TTL_MS
            : DETECTION_TTL_MS;
          detectionCache.set(partitionedCacheKey, {
            expiresAt: now + ttl,
            detectedAt: now,
            result: finalResult
          });
          return finalResult;
        }
        break;
      } catch (err) {
        if ((err as Error)?.name === 'AbortError') {
          throw err;
        }
        if (attempt === 0) {
          await new Promise(r => setTimeout(r, 250));
          continue;
        }
      }
    }

    const fallbackResult = buildFallbackFromLecteurs(
      fallbackPool,
      targetQuality,
      preferDirectFile,
      languageFilter
    );
    const now = Date.now();
    detectionCache.set(partitionedCacheKey, {
      expiresAt: now + TOKENIZED_STREAM_TTL_MS,
      detectedAt: now,
      result: fallbackResult
    });
    return fallbackResult;
  };

  const promise = runDetection().finally(() => {
    inFlightDetections.delete(inflightKey);
  });
  inFlightDetections.set(inflightKey, promise);
  return promise;
}

export async function detectEpisodeStreamsAndQualities(
  episode: GroupedEpisode,
  options: {
    targetQuality?: DownloadQuality;
    preferDirectFile?: boolean;
    languageFilter?: LanguageCode | DownloadLanguage | null;
    maxRobots?: number;
    signal?: AbortSignal;
    hydrateLecteurs?: (ep: GroupedEpisode) => Promise<GroupedEpisode>;
  } = {}
): Promise<EpisodeDetectionResult> {
  let targetEp = episode;
  if (!targetEp.lecteursLoaded && targetEp.lecteurs.length === 0 && options.hydrateLecteurs) {
    targetEp = await options.hydrateLecteurs(targetEp);
  }
  return detectStreamsFromLecteurs(targetEp.key, targetEp.lecteurs, options);
}

export async function probeEpisodesQualitiesPool(
  episodes: GroupedEpisode[],
  options: {
    concurrency?: number;
    languageFilter?: DownloadLanguage | LanguageCode | null;
    signal?: AbortSignal;
    hydrateLecteurs?: (ep: GroupedEpisode) => Promise<GroupedEpisode>;
    onEpisodeUpdate: (episodeKey: string, state: EpisodeQualityState) => void;
  }
): Promise<void> {
  const { concurrency = 4, languageFilter = null, signal, hydrateLecteurs, onEpisodeUpdate } = options;
  if (episodes.length === 0) return;

  const toProbe: GroupedEpisode[] = [];
  for (const ep of episodes) {
    const cached = getCachedEpisodeQualities(ep.key, languageFilter);
    if (cached) {
      onEpisodeUpdate(ep.key, cached);
    } else {
      onEpisodeUpdate(ep.key, { status: 'detecting', qualities: [] });
      toProbe.push(ep);
    }
  }

  if (toProbe.length === 0) return;

  let cursor = 0;
  const workers = Array.from({ length: Math.min(concurrency, toProbe.length) }, async () => {
    while (cursor < toProbe.length) {
      if (signal?.aborted) return;
      const idx = cursor++;
      const ep = toProbe[idx];
      try {
        const res = await detectEpisodeStreamsAndQualities(ep, {
          languageFilter,
          maxRobots: 8,
          signal,
          hydrateLecteurs
        });
        if (signal?.aborted) return;
        onEpisodeUpdate(ep.key, {
          status: res.qualities.length > 0 ? 'ready' : 'unavailable',
          qualities: res.qualities,
          bestStreamUrl: res.bestStream?.streamUrl,
          resolvedServerName: res.bestStream?.serverName,
          resolvedLanguage: res.bestStream?.language as LanguageCode | undefined,
          isDirectFile: res.bestStream?.isDirectFile
        });
      } catch (err) {
        if ((err as Error)?.name === 'AbortError') return;
        const scopedLecteurs = languageFilter
          ? ep.lecteurs.filter(l => matchesStrictLanguage(l.langue, languageFilter))
          : ep.lecteurs;
        onEpisodeUpdate(ep.key, {
          status: 'unavailable',
          qualities: extractQualitiesFromLabel(scopedLecteurs.map(l => l.qualite).join(' '))
        });
      }
    }
  });

  await Promise.all(workers);
}
