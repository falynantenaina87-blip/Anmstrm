import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  DownloadQuality,
  GroupedEpisode,
  GroupedWork,
  DownloadItem,
  LanguageCode,
  MergedLecteur,
  PlaybackProgress
} from './types';
import {
  fetchAnimeDiscoverySpotlight,
  fetchFullCatalogAtoZ,
  fetchLecteursForFilmIds,
  fetchSingleWorkTmdbPoster,
  hydrateWorkEpisodesOnly,
  isDirectMediaUrl
} from './services/supabaseService';
import { mergeLecteursIntoEpisode } from './utils/catalogLogic';
import {
  loadCachedCatalog,
  saveCachedCatalog,
  sortWorksAtoZ,
  stripVisualAssetsForHome,
  updateCachedWorkEpisodes
} from './utils/catalogCache';
import {
  getNextPreDetectCandidates,
  normalizePlaylistKey,
  resumeAllFailedOrPaused,
  togglePauseResumeDownload
} from './utils/streamAndQueueLogic';
import {
  detectStreamsFromLecteurs,
  isStreamEntryExpired
} from './utils/streamExtractor';
import {
  assembleOfflineMedia,
  deleteOfflineMedia,
  downloadHlsToIndexedDb,
  fetchWithWifiRetry,
  finalizeOfflineMp4,
  getOfflineResumeInfo,
  requestPersistentHeavyStorage,
  revokeAllActiveOfflineUrls,
  storeOfflineChunk
} from './utils/heavyOfflineStorage';
import { MOCK_CATALOG_WORKS } from './data/mockCatalogData';
import { IntroSplash } from './components/IntroSplash';
import { Navbar, NavSection } from './components/Navbar';
import { HomeCatalog } from './components/HomeCatalog';
import { DetailModal } from './components/DetailModal';
import { PlayerModal } from './components/PlayerModal';
import { DownloadsView } from './components/DownloadsView';
import { CheckCircle2 } from 'lucide-react';

const PROGRESS_STORAGE_KEY = 'cineflow_playback_progress';
const DOWNLOADS_STORAGE_KEY = 'cineflow_downloads';
const VIEW_MODE_STORAGE_KEY = 'animstream_view_mode';

const SUPABASE_URL = (import.meta.env.VITE_SUPABASE_URL ?? '').trim();
const SUPABASE_KEY = (import.meta.env.VITE_SUPABASE_ANON_KEY ?? '').trim();
const TMDB_API_KEY = (import.meta.env.VITE_TMDB_API_KEY ?? '').trim();

function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '';
  const mb = bytes / (1024 * 1024);
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} Go`;
  return `${Math.max(1, Math.round(mb))} Mo`;
}

export default function App() {
  const [showIntro, setShowIntro] = useState(true);
  const [activeSection, setActiveSection] = useState<NavSection>('discover');
  const [searchQuery, setSearchQuery] = useState('');

  const [viewMode, setViewMode] = useState<'grid' | 'list'>(() => {
    try {
      const saved = localStorage.getItem(VIEW_MODE_STORAGE_KEY);
      if (saved === 'list' || saved === 'grid') return saved;
    } catch {
      // Ignorer
    }
    return 'list';
  });

  const [groupedWorks, setGroupedWorks] = useState<GroupedWork[]>([]);
  const [popularWorks, setPopularWorks] = useState<GroupedWork[]>([]);
  const [newestWorks, setNewestWorks] = useState<GroupedWork[]>([]);
  const [isLoadingCatalog, setIsLoadingCatalog] = useState(false);
  const [syncStatusText, setSyncStatusText] = useState<string | null>(null);
  const [catalogError, setCatalogError] = useState<string | null>(null);

  const [selectedWork, setSelectedWork] = useState<GroupedWork | null>(null);
  const [activeEpisodeContext, setActiveEpisodeContext] = useState<{
    episode: GroupedEpisode;
    seasonEpisodes: GroupedEpisode[];
    startPlaying?: boolean;
    offlineStreamUrl?: string;
    offlineIsHls?: boolean;
  } | null>(null);

  const [downloads, setDownloads] = useState<DownloadItem[]>(() => {
    try {
      const raw = localStorage.getItem(DOWNLOADS_STORAGE_KEY);
      return raw ? JSON.parse(raw) : [];
    } catch {
      return [];
    }
  });

  const [playbackProgressMap, setPlaybackProgressMap] = useState<Record<string, PlaybackProgress>>(() => {
    try {
      const raw = localStorage.getItem(PROGRESS_STORAGE_KEY);
      return raw ? JSON.parse(raw) : {};
    } catch {
      return {};
    }
  });

  const [toastMessage, setToastMessage] = useState<string | null>(null);
  const activeControllersRef = useRef<Map<string, AbortController>>(new Map());
  const preDetectControllersRef = useRef<Map<string, AbortController>>(new Map());
  const selectedWorkIdRef = useRef<string | null>(null);

  const showToast = (msg: string) => {
    setToastMessage(msg);
    setTimeout(() => {
      setToastMessage(null);
    }, 3500);
  };

  useEffect(() => {
    try {
      localStorage.setItem(VIEW_MODE_STORAGE_KEY, viewMode);
    } catch {
      // Ignorer
    }
  }, [viewMode]);

  useEffect(() => {
    try {
      localStorage.setItem(DOWNLOADS_STORAGE_KEY, JSON.stringify(downloads));
    } catch {
      // Ignorer
    }
  }, [downloads]);

  const loadDiscovery = useCallback(async (worksList: GroupedWork[]) => {
    if (worksList.length === 0) {
      setPopularWorks([]);
      setNewestWorks([]);
      return;
    }
    const spotlight = await fetchAnimeDiscoverySpotlight(worksList);
    setPopularWorks(spotlight.popular);
    setNewestWorks(spotlight.newest);
  }, []);

  const loadCatalogInitial = useCallback(
    async (forceResync = false) => {
      setCatalogError(null);

      if (!forceResync) {
        const cached = await loadCachedCatalog();
        if (cached && cached.synced && cached.works.length > 0) {
          const sorted = sortWorksAtoZ(cached.works.map(stripVisualAssetsForHome));
          setGroupedWorks(sorted);
          void loadDiscovery(sorted);
          return;
        }
      }

      setIsLoadingCatalog(true);
      setSyncStatusText('Préparation du catalogue…');
      try {
        let allWorks: GroupedWork[] = [];
        if (SUPABASE_URL && SUPABASE_KEY) {
          allWorks = await fetchFullCatalogAtoZ(SUPABASE_URL, SUPABASE_KEY, count => {
            setSyncStatusText(`Chargement du catalogue… (${count} animés)`);
          });
        }
        if (allWorks.length === 0) {
          allWorks = MOCK_CATALOG_WORKS;
        }
        const cleanHomeWorks = sortWorksAtoZ(allWorks.map(stripVisualAssetsForHome));
        await saveCachedCatalog(cleanHomeWorks, true);
        setGroupedWorks(cleanHomeWorks);
        void loadDiscovery(cleanHomeWorks);
      } catch (err) {
        const cleanHomeWorks = sortWorksAtoZ(MOCK_CATALOG_WORKS.map(stripVisualAssetsForHome));
        setGroupedWorks(cleanHomeWorks);
        void loadDiscovery(cleanHomeWorks);
      } finally {
        setSyncStatusText(null);
        setIsLoadingCatalog(false);
      }
    },
    [loadDiscovery]
  );

  useEffect(() => {
    void loadCatalogInitial(false);
  }, [loadCatalogInitial]);

  const handleSelectWork = useCallback(
    async (work: GroupedWork) => {
      const cleanStart = stripVisualAssetsForHome(work);
      selectedWorkIdRef.current = cleanStart.id;
      setSelectedWork({
        ...cleanStart,
        poster_url: work.poster_url || '',
        backdrop_url: work.backdrop_url || ''
      });

      let workWithEpisodes = cleanStart;

      if (!work.episodesCached || work.episodes.length === 0) {
        try {
          const hydrated = await hydrateWorkEpisodesOnly(SUPABASE_URL, SUPABASE_KEY, cleanStart);
          workWithEpisodes = stripVisualAssetsForHome({ ...hydrated, episodesCached: true });
          await updateCachedWorkEpisodes(workWithEpisodes);
          setGroupedWorks(prev =>
            prev.map(w => (w.id === workWithEpisodes.id ? workWithEpisodes : w))
          );
          if (selectedWorkIdRef.current === workWithEpisodes.id) {
            setSelectedWork({
              ...workWithEpisodes,
              poster_url: work.poster_url || '',
              backdrop_url: work.backdrop_url || ''
            });
          }
        } catch {
          // Conserver les données locales
        }
      }

      try {
        const withDetailPoster = await fetchSingleWorkTmdbPoster(
          {
            ...workWithEpisodes,
            poster_url: work.poster_url || '',
            backdrop_url: work.backdrop_url || ''
          },
          TMDB_API_KEY
        );
        if (selectedWorkIdRef.current === withDetailPoster.id) {
          setSelectedWork(withDetailPoster);
        }
      } catch {
        // Ignorer erreur ponctuelle d'affiche
      }
    },
    []
  );

  const ensureSeasonLecteurs = useCallback(
    async (work: GroupedWork, _season: number, seasonEpisodes: GroupedEpisode[]) => {
      const filmIds = Array.from(
        new Set(
          seasonEpisodes
            .filter(ep => !ep.lecteursLoaded)
            .flatMap(ep => ep.sourceFilmIds)
        )
      );
      if (filmIds.length === 0) return;
      try {
        const rows = await fetchLecteursForFilmIds(SUPABASE_URL, SUPABASE_KEY, filmIds);
        const applySeasonRows = (w: GroupedWork): GroupedWork => {
          if (w.id !== work.id) return w;
          const updatedEpisodes = w.episodes.map(ep => {
            if (!seasonEpisodes.some(se => se.key === ep.key)) return ep;
            const epIds = new Set(ep.sourceFilmIds);
            const matching = rows.filter(r => epIds.has(String(r.film_id ?? '').trim()));
            return mergeLecteursIntoEpisode(ep, matching);
          });
          return { ...w, episodes: updatedEpisodes, episodesCached: true };
        };
        setGroupedWorks(prev =>
          prev.map(w => (w.id === work.id ? stripVisualAssetsForHome(applySeasonRows(w)) : w))
        );
        setSelectedWork(prev => (prev ? applySeasonRows(prev) : prev));
        const updatedHome = stripVisualAssetsForHome(applySeasonRows(work));
        void updateCachedWorkEpisodes(updatedHome);
      } catch {
        // Ignorer erreur ponctuelle
      }
    },
    []
  );

  const ensureEpisodeLecteurs = useCallback(
    async (workId: string, episode: GroupedEpisode): Promise<GroupedEpisode> => {
      if (episode.lecteursLoaded || episode.sourceFilmIds.length === 0) {
        return episode;
      }
      try {
        const rows = await fetchLecteursForFilmIds(SUPABASE_URL, SUPABASE_KEY, episode.sourceFilmIds);
        const updatedEp = mergeLecteursIntoEpisode(episode, rows);
        setGroupedWorks(prev =>
          prev.map(w =>
            w.id === workId
              ? {
                  ...w,
                  episodes: w.episodes.map(ep => (ep.key === updatedEp.key ? updatedEp : ep))
                }
              : w
          )
        );
        setSelectedWork(prev =>
          prev?.id === workId
            ? {
                ...prev,
                episodes: prev.episodes.map(ep => (ep.key === updatedEp.key ? updatedEp : ep))
              }
            : prev
        );
        setActiveEpisodeContext(prev => {
          if (!prev || prev.episode.key !== updatedEp.key) return prev;
          return {
            ...prev,
            episode: updatedEp,
            seasonEpisodes: prev.seasonEpisodes.map(ep =>
              ep.key === updatedEp.key ? updatedEp : ep
            )
          };
        });
        return updatedEp;
      } catch {
        return episode;
      }
    },
    []
  );

  const preDetectQueuedDownload = useCallback(async (item: DownloadItem) => {
    if (preDetectControllersRef.current.has(item.id)) return;
    const controller = new AbortController();
    preDetectControllersRef.current.set(item.id, controller);

    setDownloads(prev =>
      prev.map(d => (d.id === item.id ? { ...d, preDetectStatus: 'detecting' } : d))
    );

    const lecteursPool: MergedLecteur[] =
      item.lecteurs && item.lecteurs.length > 0
        ? item.lecteurs
        : item.streamUrl
        ? [
            {
              id: `fallback-${item.id}`,
              film_id: item.workId,
              nom_serveur: item.serverName || 'Source',
              url_iframe: item.streamUrl,
              langue: item.language || 'VF',
              statut: 'actif',
              qualite: item.quality || 'HD'
            }
          ]
        : [];

    try {
      const detected = await detectStreamsFromLecteurs(item.id, lecteursPool, {
        targetQuality: item.quality || 'Auto',
        preferDirectFile: true,
        languageFilter: item.language || null,
        maxRobots: 10,
        signal: controller.signal
      });

      const best = detected.bestStream;
      setDownloads(prev =>
        prev.map(d =>
          d.id === item.id
            ? {
                ...d,
                preDetectStatus: best ? 'ready' : 'failed',
                preDetectedAt: best ? Date.now() : d.preDetectedAt,
                detectedQualities: detected.qualities,
                resolvedStreamUrl: best?.streamUrl || d.resolvedStreamUrl,
                resolvedServerName: best?.serverName || d.serverName,
                resolvedLanguage: (best?.language as LanguageCode | undefined) || d.language,
                resolvedReferer: best?.iframeUrl || d.resolvedReferer,
                isDirectStream: best?.isDirectFile,
                streamUrl: best?.streamUrl || d.streamUrl,
                serverName: best?.serverName || d.serverName
              }
            : d
        )
      );
    } catch (err) {
      if ((err as Error)?.name === 'AbortError') return;
      setDownloads(prev =>
        prev.map(d => (d.id === item.id ? { ...d, preDetectStatus: 'failed' } : d))
      );
    } finally {
      preDetectControllersRef.current.delete(item.id);
    }
  }, []);

  const startRealDownload = useCallback(async (item: DownloadItem) => {
    if (activeControllersRef.current.has(item.id)) return;

    const controller = new AbortController();
    activeControllersRef.current.set(item.id, controller);
    const MAX_STORAGE_BYTES = 500 * 1024 * 1024;

    try {
      await requestPersistentHeavyStorage();

      let sourceUrl = (item.resolvedStreamUrl || item.streamUrl || '').trim();
      let refererUrl = item.resolvedReferer || '';
      let detectedQualities = item.detectedQualities || [];
      let resolvedServerName = item.resolvedServerName || item.serverName;

      const lecteursPool: MergedLecteur[] =
        item.lecteurs && item.lecteurs.length > 0
          ? item.lecteurs
          : sourceUrl
          ? [
              {
                id: `fallback-${item.id}`,
                film_id: item.workId,
                nom_serveur: item.serverName || 'Source',
                url_iframe: sourceUrl,
                langue: item.language || 'VF',
                statut: 'actif',
                qualite: item.quality || 'HD'
              }
            ]
          : [];

      const preDetectedExpired =
        item.preDetectStatus === 'ready' &&
        isStreamEntryExpired(item.preDetectedAt, sourceUrl);

      const extractFreshStream = async (forceRefresh: boolean) => {
        if (lecteursPool.length === 0) return;
        const detected = await detectStreamsFromLecteurs(item.id, lecteursPool, {
          targetQuality: item.quality || 'Auto',
          preferDirectFile: true,
          languageFilter: item.language || null,
          maxRobots: 12,
          signal: controller.signal,
          forceRefresh
        });
        if (detected.bestStream) {
          sourceUrl = detected.bestStream.streamUrl;
          refererUrl = detected.bestStream.iframeUrl;
          resolvedServerName = detected.bestStream.serverName;
        }
        if (detected.qualities.length > 0) {
          detectedQualities = detected.qualities;
        }
      };

      const needsRobotExtraction =
        item.preDetectStatus !== 'ready' ||
        !item.resolvedStreamUrl ||
        !isDirectMediaUrl(sourceUrl) ||
        preDetectedExpired;

      if (needsRobotExtraction) {
        await extractFreshStream(preDetectedExpired);
      }

      if (!sourceUrl) {
        throw new Error('Aucun flux vidéo détecté sur les serveurs disponibles');
      }

      const isTokenExpirationError = (err: unknown): boolean => {
        const msg = err instanceof Error ? err.message : String(err ?? '');
        return /401|403|404|410|expir|protégé|html reçu|hls invalide/i.test(msg);
      };

      let completedTransfer = false;
      for (let tokenAttempt = 0; tokenAttempt < 2 && !completedTransfer; tokenAttempt++) {
        if (tokenAttempt > 0) {
          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? {
                    ...d,
                    status: 'detecting',
                    statusMessage: 'Lien expiré, renouvellement automatique…'
                  }
                : d
            )
          );
          await extractFreshStream(true);
        }

        const lowerUrl = sourceUrl.toLowerCase();
        if (lowerUrl.includes('.mpd')) {
          throw new Error('Flux DASH (.mpd) réservé au lecteur natif Android');
        }

        try {
          // 1. Flux HLS (.m3u8) : téléchargement multi-robots (4 segments parallèles + IndexedDB)
          if (lowerUrl.includes('.m3u8')) {
            setDownloads(prev =>
              prev.map(d =>
                d.id === item.id
                  ? {
                      ...d,
                      streamUrl: sourceUrl,
                      resolvedStreamUrl: sourceUrl,
                      resolvedReferer: refererUrl,
                      serverName: resolvedServerName,
                      detectedQualities,
                      preDetectStatus: 'ready',
                      preDetectedAt: Date.now(),
                      isDirectStream: false,
                      status: 'downloading',
                      statusMessage: undefined
                    }
                  : d
              )
            );

            let lastHlsUpdate = 0;
            const hlsResult = await downloadHlsToIndexedDb({
              episodeKey: item.id,
              m3u8Url: sourceUrl,
              referer: refererUrl,
              targetQuality: item.quality || 'Auto',
              signal: controller.signal,
              onProgress: (pct, speedMeta) => {
                const now = Date.now();
                if (now - lastHlsUpdate >= 400 || pct >= 99) {
                  lastHlsUpdate = now;
                  setDownloads(prev =>
                    prev.map(d =>
                      d.id === item.id
                        ? { ...d, status: 'downloading', progress: pct, fileSize: speedMeta }
                        : d
                    )
                  );
                }
              }
            });

            setDownloads(prev =>
              prev.map(d =>
                d.id === item.id
                  ? {
                      ...d,
                      progress: 100,
                      status: 'completed',
                      isDirectStream: false,
                      fileSize: formatBytes(hlsResult.totalBytes)
                    }
                  : d
              )
            );
            completedTransfer = true;
            break;
          }

          if (!isDirectMediaUrl(sourceUrl)) {
            throw new Error('Impossible d’extraire un flux vidéo direct sur ce serveur');
          }

          // 2. Fichier direct MP4 / WebM avec reprise Wi-Fi octet par octet (Range) + cache lourd IndexedDB
          const resumeState = await getOfflineResumeInfo(item.id);
          let chunkIdx = resumeState.nextChunkIndex;
          let received = resumeState.bytesSaved;
          let totalExpectedBytes = 0;
          let detectedMimeType = 'video/mp4';

          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? {
                    ...d,
                    streamUrl: sourceUrl,
                    resolvedStreamUrl: sourceUrl,
                    resolvedReferer: refererUrl,
                    serverName: resolvedServerName,
                    detectedQualities,
                    preDetectStatus: 'ready',
                    preDetectedAt: Date.now(),
                    isDirectStream: true,
                    status: 'downloading',
                    statusMessage: undefined
                  }
                : d
            )
          );

          let lastUpdateAt = Date.now();
          let lastSpeedBytes = received;
          let lastPct = -1;
          let transferFinished = false;

          for (let wifiHop = 0; wifiHop < 6 && !transferFinished; wifiHop++) {
            if (controller.signal.aborted) {
              throw new DOMException('Aborted', 'AbortError');
            }

            const rangeHeader = received > 0 ? `bytes=${received}-` : undefined;
            const response = await fetchWithWifiRetry(sourceUrl, {
              referer: refererUrl,
              range: rangeHeader,
              signal: controller.signal,
              timeoutMs: 28_000,
              maxRetries: 4
            });

            const contentType = (response.headers.get('content-type') || 'video/mp4').toLowerCase();
            if (contentType.includes('text/html')) {
              await response.body?.cancel().catch(() => undefined);
              throw new Error('Lien protégé ou expiré (HTML reçu)');
            }
            detectedMimeType = contentType;

            const respLen = Number(response.headers.get('content-length') || 0);
            const contentRange = response.headers.get('content-range') || '';
            const rangeTotalMatch = contentRange.match(/\/(\d+)\s*$/);
            if (rangeTotalMatch) {
              totalExpectedBytes = Number(rangeTotalMatch[1]) || 0;
            } else if (response.status === 206 && respLen > 0) {
              totalExpectedBytes = received + respLen;
            } else if (respLen > 0) {
              // Serveur ne supportant pas Range (réponse 200 complète) : repartir de 0 proprement
              if (received > 0) {
                received = 0;
                chunkIdx = 0;
                lastSpeedBytes = 0;
              }
              totalExpectedBytes = respLen;
            }

            if (totalExpectedBytes > MAX_STORAGE_BYTES) {
              await response.body?.cancel().catch(() => undefined);
              throw new Error('Fichier supérieur à 500 Mo');
            }

            const reader = response.body?.getReader();
            if (!reader) {
              const blob = await response.blob();
              const buf = new Uint8Array(await blob.arrayBuffer());
              await storeOfflineChunk(item.id, 0, buf);
              received = buf.byteLength;
              chunkIdx = 1;
              totalExpectedBytes = buf.byteLength;
              transferFinished = true;
              break;
            }

            // Accumulateur léger de 1 Mo avant écriture IndexedDB (évite de saturer RAM ou transactions IDB)
            const FLUSH_THRESHOLD = 1024 * 1024;
            let pendingParts: Uint8Array[] = [];
            let pendingLen = 0;

            const flushPendingChunk = async () => {
              if (pendingLen === 0) return;
              const merged = new Uint8Array(pendingLen);
              let offset = 0;
              for (const part of pendingParts) {
                merged.set(part, offset);
                offset += part.byteLength;
              }
              await storeOfflineChunk(item.id, chunkIdx, merged);
              chunkIdx++;
              pendingParts = [];
              pendingLen = 0;
            };

            try {
              while (true) {
                const { done, value } = await reader.read();
                if (done) {
                  await flushPendingChunk();
                  transferFinished = true;
                  break;
                }
                if (!value || value.byteLength === 0) continue;

                received += value.byteLength;
                if (received > MAX_STORAGE_BYTES) {
                  await reader.cancel().catch(() => undefined);
                  throw new Error('Fichier supérieur à 500 Mo');
                }

                pendingParts.push(value);
                pendingLen += value.byteLength;
                if (pendingLen >= FLUSH_THRESHOLD) {
                  await flushPendingChunk();
                }

                const pct =
                  totalExpectedBytes > 0
                    ? Math.min(99, Math.round((received / totalExpectedBytes) * 100))
                    : 0;
                const now = Date.now();
                const elapsed = now - lastUpdateAt;
                if (elapsed >= 450 && (pct !== lastPct || totalExpectedBytes === 0)) {
                  const bytesPerSec = ((received - lastSpeedBytes) * 1000) / Math.max(1, elapsed);
                  const mbPerSec = bytesPerSec / (1024 * 1024);
                  const speedLabel =
                    bytesPerSec > 0
                      ? mbPerSec >= 1
                        ? `${mbPerSec.toFixed(1)} Mo/s`
                        : `${Math.max(1, Math.round(bytesPerSec / 1024))} Ko/s`
                      : '';
                  const sizeLabel = formatBytes(totalExpectedBytes || received);
                  const combinedMeta = [speedLabel, sizeLabel].filter(Boolean).join(' · ');

                  lastUpdateAt = now;
                  lastSpeedBytes = received;
                  lastPct = pct;
                  setDownloads(prev =>
                    prev.map(d =>
                      d.id === item.id
                        ? { ...d, status: 'downloading', progress: pct, fileSize: combinedMeta }
                        : d
                    )
                  );
                }
              }
            } catch (streamErr) {
              if (controller.signal.aborted) {
                throw streamErr;
              }
              // Sauvegarder ce qui a déjà été reçu avant de reprendre en Range sur Wi-Fi !
              await flushPendingChunk().catch(() => undefined);
              if (wifiHop >= 5) {
                throw streamErr;
              }
            }
          }

          if (!transferFinished) {
            throw new Error('Connexion Wi-Fi trop instable pendant le téléchargement');
          }

          const finalSize = totalExpectedBytes || received;
          await finalizeOfflineMp4(item.id, detectedMimeType, finalSize, chunkIdx);

          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? { ...d, progress: 100, status: 'completed', fileSize: formatBytes(finalSize) }
                : d
            )
          );
          completedTransfer = true;
        } catch (transferErr) {
          if (controller.signal.aborted) {
            throw transferErr;
          }
          if (tokenAttempt === 0 && lecteursPool.length > 0 && isTokenExpirationError(transferErr)) {
            continue;
          }
          throw transferErr;
        }
      }
    } catch (err) {
      if ((err as Error)?.name === 'AbortError') return;
      setDownloads(prev =>
        prev.map(d =>
          d.id === item.id
            ? {
                ...d,
                status: 'error',
                progress: d.progress,
                statusMessage: err instanceof Error ? err.message : 'Échec du téléchargement'
              }
            : d
        )
      );
    } finally {
      activeControllersRef.current.delete(item.id);
    }
  }, []);

  // Reprise automatique immédiate dès que le Wi-Fi / réseau revient
  useEffect(() => {
    const handleOnline = () => {
      setDownloads(prev => {
        const hasRecoverable = prev.some(
          d =>
            d.status === 'error' &&
            Boolean(d.statusMessage) &&
            /wi-fi|réseau|délai|joindre|interrompu|network/i.test(d.statusMessage || '')
        );
        if (!hasRecoverable) return prev;
        return prev.map(d =>
          d.status === 'error' &&
          /wi-fi|réseau|délai|joindre|interrompu|network/i.test(d.statusMessage || '')
            ? { ...d, status: 'queued', statusMessage: undefined }
            : d
        );
      });
    };
    window.addEventListener('online', handleOnline);
    return () => window.removeEventListener('online', handleOnline);
  }, []);

  useEffect(() => {
    const activeItems = downloads.filter(d => d.status === 'detecting' || d.status === 'downloading');
    const availableSlots = Math.max(0, 2 - activeItems.length);
    const queuedToPromote = downloads.filter(d => d.status === 'queued').slice(0, availableSlots);

    if (queuedToPromote.length > 0) {
      const promoteMap = new Map(queuedToPromote.map(q => [q.id, q]));
      setDownloads(prev =>
        prev.map(d => {
          const promoted = promoteMap.get(d.id);
          if (!promoted) return d;
          const alreadyReady = d.preDetectStatus === 'ready' && Boolean(d.resolvedStreamUrl);
          return {
            ...d,
            status: alreadyReady ? 'downloading' : 'detecting',
            progress: d.progress || 0
          };
        })
      );
    }

    for (const active of activeItems) {
      if (!activeControllersRef.current.has(active.id)) {
        void startRealDownload(active);
      }
    }

    // Pré-détecter en arrière-plan le flux des 2 prochains épisodes en attente pendant que les 2 premiers téléchargent
    const preDetectTargets = getNextPreDetectCandidates(downloads, 2);
    for (const candidate of preDetectTargets) {
      if (!preDetectControllersRef.current.has(candidate.id)) {
        void preDetectQueuedDownload(candidate);
      }
    }
  }, [downloads, startRealDownload, preDetectQueuedDownload]);

  const handleSavePlaybackProgress = (
    episodeKey: string,
    positionSec: number,
    durationSec: number
  ) => {
    setPlaybackProgressMap(prev => {
      const next = {
        ...prev,
        [episodeKey]: {
          episodeKey,
          positionSec,
          durationSec,
          updatedAt: Date.now()
        }
      };
      try {
        localStorage.setItem(PROGRESS_STORAGE_KEY, JSON.stringify(next));
      } catch {
        // Ignorer
      }
      return next;
    });
  };

  const handleDownloadEpisode = (
    episode: GroupedEpisode,
    lecteur: MergedLecteur,
    quality: DownloadQuality = 'Auto'
  ) => {
    const parentWork = groupedWorks.find(w => w.titre_serie === episode.titre_serie);
    if (!parentWork) return;

    if (downloads.some(d => d.id === episode.key)) {
      showToast('Cet épisode est déjà dans votre file de téléchargement.');
      return;
    }

    const activeCount = downloads.filter(
      d => d.status === 'downloading' || d.status === 'detecting'
    ).length;

    const newItem: DownloadItem = {
      id: episode.key,
      workId: parentWork.id,
      title: parentWork.titre_serie,
      episodeTitle: episode.episode_title,
      seasonNumber: episode.saison,
      episodeNumber: episode.episode,
      language: lecteur.langue,
      quality,
      serverName: lecteur.nom_serveur,
      posterUrl: '',
      progress: 0,
      status: activeCount < 2 ? 'detecting' : 'queued',
      fileSize: '',
      streamUrl: lecteur.url_iframe,
      downloadDate: Date.now(),
      lecteurs: [lecteur, ...episode.lecteurs.filter(l => l.id !== lecteur.id)],
      preDetectStatus: 'idle'
    };

    setDownloads(prev => [newItem, ...prev]);
    showToast(`« ${episode.episode_title} » ajouté (${quality}).`);
  };

  const handleDownloadSeasonBatch = async (
    work: GroupedWork,
    season: number,
    episodes: GroupedEpisode[],
    languageFilter?: LanguageCode | null,
    quality: DownloadQuality = 'Auto'
  ) => {
    let hydratedEpisodes = episodes;
    const missingIds = Array.from(
      new Set(
        episodes
          .filter(ep => !ep.lecteursLoaded && ep.lecteurs.length === 0)
          .flatMap(ep => ep.sourceFilmIds)
      )
    );
    if (missingIds.length > 0) {
      try {
        const fetchedRows = await fetchLecteursForFilmIds(SUPABASE_URL, SUPABASE_KEY, missingIds);
        hydratedEpisodes = episodes.map(ep => {
          const epIdSet = new Set(ep.sourceFilmIds);
          const matching = fetchedRows.filter(r => epIdSet.has(String(r.film_id ?? '').trim()));
          return mergeLecteursIntoEpisode(ep, matching);
        });
      } catch {
        // Fallback local
      }
    }

    const orderedEpisodes = [...hydratedEpisodes].sort((a, b) => a.episode - b.episode);
    const existingIds = new Set(downloads.map(d => d.id));
    let activeCount = downloads.filter(
      d => d.status === 'downloading' || d.status === 'detecting'
    ).length;
    const toAdd: DownloadItem[] = [];

    for (const ep of orderedEpisodes) {
      if (existingIds.has(ep.key)) continue;
      const bestLecteur =
        (languageFilter
          ? ep.lecteurs.find(l => l.statut === 'actif' && l.langue === languageFilter)
          : undefined) ||
        ep.lecteurs.find(l => l.statut === 'actif') ||
        ep.lecteurs[0];

      if (!bestLecteur) continue;

      const isSlotFree = activeCount < 2;
      if (isSlotFree) activeCount++;

      toAdd.push({
        id: ep.key,
        workId: work.id,
        title: work.titre_serie,
        episodeTitle: ep.episode_title,
        seasonNumber: ep.saison,
        episodeNumber: ep.episode,
        language: languageFilter || bestLecteur.langue,
        quality,
        serverName: bestLecteur.nom_serveur,
        posterUrl: '',
        progress: 0,
        status: isSlotFree ? 'detecting' : 'queued',
        fileSize: '',
        streamUrl: bestLecteur.url_iframe,
        downloadDate: Date.now(),
        lecteurs: ep.lecteurs,
        preDetectStatus: 'idle'
      });
    }

    if (toAdd.length === 0) {
      showToast(`Tous les épisodes sélectionnés de la saison ${season} sont déjà enregistrés.`);
      return;
    }

    setDownloads(prev => [...toAdd, ...prev]);
    showToast(`${toAdd.length} épisode(s) de la saison ${season} ajouté(s) (${quality}).`);
  };

  const handleTogglePauseResume = (id: string) => {
    const controller = activeControllersRef.current.get(id);
    if (controller) {
      controller.abort();
      activeControllersRef.current.delete(id);
    }
    const preCtrl = preDetectControllersRef.current.get(id);
    if (preCtrl) {
      preCtrl.abort();
      preDetectControllersRef.current.delete(id);
    }
    setDownloads(prev => togglePauseResumeDownload(prev, id, 2));
  };

  const handleResumeAllFailedOrPaused = (onlyIds?: string[]) => {
    const idSet = onlyIds && onlyIds.length > 0 ? new Set(onlyIds) : undefined;
    setDownloads(prev => resumeAllFailedOrPaused(prev, 2, idSet));
    showToast('Reprise automatique de la playlist en cours…');
  };

  const handleDeleteDownload = async (id: string) => {
    const target = downloads.find(d => d.id === id);
    const controller = activeControllersRef.current.get(id);
    if (controller) {
      controller.abort();
      activeControllersRef.current.delete(id);
    }
    const preCtrl = preDetectControllersRef.current.get(id);
    if (preCtrl) {
      preCtrl.abort();
      preDetectControllersRef.current.delete(id);
    }
    await deleteOfflineMedia(id, target?.streamUrl);
    setDownloads(prev => prev.filter(d => d.id !== id));
    showToast('Épisode supprimé de vos téléchargements.');
  };

  const handlePlayOfflineItem = async (item: DownloadItem) => {
    revokeAllActiveOfflineUrls();
    const assembled = await assembleOfflineMedia(item.id, item.streamUrl);
    const playableUrl = assembled?.url || item.streamUrl || '';
    const offlineIsHls = Boolean(assembled?.isHls);

    const updatedItem: DownloadItem = { ...item, streamUrl: playableUrl };
    const parentWork = groupedWorks.find(w => w.id === item.workId);

    const playlistDownloads = downloads
      .filter(
        d =>
          normalizePlaylistKey(d.title) === normalizePlaylistKey(item.title) &&
          d.status === 'completed'
      )
      .sort((a, b) => {
        const sDiff = (a.seasonNumber ?? 1) - (b.seasonNumber ?? 1);
        if (sDiff !== 0) return sDiff;
        return (a.episodeNumber ?? 0) - (b.episodeNumber ?? 0);
      });

    const playlistEpisodes: GroupedEpisode[] = playlistDownloads.map(d => {
      const sNum = d.seasonNumber || 1;
      const eNum = d.episodeNumber || 1;
      return {
        key: d.id,
        titre_serie: d.title,
        saison: sNum,
        episode: eNum,
        cle_tri: `${String(sNum).padStart(3, '0')}|${String(eNum).padStart(4, '0')}`,
        episode_title: d.episodeTitle || d.title,
        synopsis: '',
        duration: 'Hors-ligne',
        languages: d.language ? [d.language] : ['VF'],
        lecteurs:
          d.id === item.id && updatedItem.streamUrl
            ? [
                {
                  id: `offline-${d.id}`,
                  film_id: d.workId,
                  nom_serveur: d.serverName || 'Hors-ligne',
                  url_iframe: updatedItem.streamUrl,
                  langue: d.language || 'VF',
                  statut: 'actif',
                  qualite: 'HD'
                }
              ]
            : [],
        sourceFilmIds: [d.workId]
      };
    });

    const activeOfflineEp =
      playlistEpisodes.find(e => e.key === item.id) || {
        key: item.id,
        titre_serie: item.title,
        saison: item.seasonNumber || 1,
        episode: item.episodeNumber || 1,
        cle_tri: `${String(item.seasonNumber || 1).padStart(3, '0')}|${String(
          item.episodeNumber || 1
        ).padStart(4, '0')}`,
        episode_title: item.episodeTitle || item.title,
        synopsis: '',
        duration: 'Hors-ligne',
        languages: item.language ? [item.language] : ['VF'],
        lecteurs: updatedItem.streamUrl
          ? [
              {
                id: `offline-${item.id}`,
                film_id: item.workId,
                nom_serveur: item.serverName || 'Hors-ligne',
                url_iframe: updatedItem.streamUrl,
                langue: item.language || 'VF',
                statut: 'actif',
                qualite: 'HD'
              }
            ]
          : [],
        sourceFilmIds: [item.workId]
      };

    const allPlaylistEps = playlistEpisodes.length > 0 ? playlistEpisodes : [activeOfflineEp];
    const offlinePlaylistWork: GroupedWork = {
      id: parentWork?.id || item.workId,
      titre_serie: item.title,
      type: 'anime',
      poster_url: '',
      backdrop_url: '',
      synopsis: '',
      release_year: parentWork?.release_year || new Date().getFullYear(),
      rating: parentWork?.rating || 0,
      genres: parentWork?.genres || [],
      seasons: Array.from(new Set(allPlaylistEps.map(e => e.saison))).sort((a, b) => a - b),
      episodes: allPlaylistEps,
      availableLanguages: activeOfflineEp.languages
    };

    selectedWorkIdRef.current = offlinePlaylistWork.id;
    setSelectedWork(offlinePlaylistWork);
    setActiveEpisodeContext({
      episode: activeOfflineEp,
      seasonEpisodes: allPlaylistEps.filter(e => e.saison === activeOfflineEp.saison),
      startPlaying: true,
      offlineStreamUrl: playableUrl,
      offlineIsHls
    });
  };

  const nextEpisodeForActive = useMemo(() => {
    if (!selectedWork || !activeEpisodeContext) return null;
    const idx = selectedWork.episodes.findIndex(
      e => e.key === activeEpisodeContext.episode.key
    );
    if (idx < 0 || idx >= selectedWork.episodes.length - 1) return null;
    return selectedWork.episodes[idx + 1];
  }, [selectedWork, activeEpisodeContext]);

  const downloadedCompletedKeys = downloads
    .filter(d => d.status === 'completed')
    .map(d => d.id);

  const activeDownloadItem = activeEpisodeContext
    ? downloads.find(d => d.id === activeEpisodeContext.episode.key)
    : undefined;
  const resolvedDownloadItem =
    activeDownloadItem && activeEpisodeContext?.offlineStreamUrl
      ? { ...activeDownloadItem, streamUrl: activeEpisodeContext.offlineStreamUrl }
      : activeDownloadItem;

  return (
    <div className="min-h-screen bg-[#08090C] text-zinc-100 font-sans antialiased selection:bg-rose-600 selection:text-white">
      {showIntro && <IntroSplash onFinish={() => setShowIntro(false)} />}

      <Navbar
        activeSection={activeSection}
        setActiveSection={setActiveSection}
        searchQuery={searchQuery}
        setSearchQuery={setSearchQuery}
        downloadsCount={downloads.length}
      />

      <main className="max-w-7xl mx-auto px-4 lg:px-8 py-8">
        {activeSection !== 'downloads' ? (
          <HomeCatalog
            works={groupedWorks}
            popularWorks={popularWorks}
            newestWorks={newestWorks}
            activeSection={activeSection}
            onNavigateSection={setActiveSection}
            searchQuery={searchQuery}
            onSelectWork={handleSelectWork}
            isLoading={isLoadingCatalog}
            syncStatusText={syncStatusText}
            error={catalogError}
            onRetry={() => loadCatalogInitial(true)}
            viewMode={viewMode}
            onViewModeChange={setViewMode}
          />
        ) : (
          <DownloadsView
            downloads={downloads}
            onPlayOffline={handlePlayOfflineItem}
            onTogglePauseResume={handleTogglePauseResume}
            onDeleteDownload={handleDeleteDownload}
            onResumeAll={handleResumeAllFailedOrPaused}
          />
        )}
      </main>

      {selectedWork && !activeEpisodeContext && (
        <DetailModal
          work={selectedWork}
          onClose={() => {
            selectedWorkIdRef.current = null;
            setSelectedWork(null);
          }}
          onSelectEpisode={(episode, seasonEpisodes) => {
            setActiveEpisodeContext({ episode, seasonEpisodes, startPlaying: false });
            void ensureEpisodeLecteurs(selectedWork.id, episode);
          }}
          onLoadSeasonLecteurs={ensureSeasonLecteurs}
          onHydrateEpisodeLecteurs={ensureEpisodeLecteurs}
          onDownloadSeasonBatch={handleDownloadSeasonBatch}
          downloadedKeys={downloadedCompletedKeys}
        />
      )}

      {activeEpisodeContext && selectedWork && (
        <PlayerModal
          work={selectedWork}
          episode={activeEpisodeContext.episode}
          seasonEpisodes={activeEpisodeContext.seasonEpisodes}
          nextEpisode={nextEpisodeForActive}
          downloadItem={resolvedDownloadItem}
          savedProgress={playbackProgressMap[activeEpisodeContext.episode.key]}
          onSaveProgress={handleSavePlaybackProgress}
          onSelectEpisode={(nextEp, startPlaying) => {
            if (activeEpisodeContext.offlineStreamUrl) {
              const offlineNext = downloads.find(
                d => d.id === nextEp.key && d.status === 'completed'
              );
              if (offlineNext) {
                void handlePlayOfflineItem(offlineNext);
                return;
              }
            }
            const seasonEps = selectedWork.episodes.filter(e => e.saison === nextEp.saison);
            setActiveEpisodeContext({
              episode: nextEp,
              seasonEpisodes: seasonEps,
              startPlaying
            });
            void ensureEpisodeLecteurs(selectedWork.id, nextEp);
          }}
          onClose={() => {
            revokeAllActiveOfflineUrls();
            setActiveEpisodeContext(null);
          }}
          onDownloadEpisode={handleDownloadEpisode}
          onDownloadSeasonBatch={handleDownloadSeasonBatch}
          downloadedKeys={downloadedCompletedKeys}
          onHydrateEpisodeLecteurs={ensureEpisodeLecteurs}
          startPlayingImmediately={activeEpisodeContext.startPlaying}
          offlineIsHls={activeEpisodeContext.offlineIsHls}
        />
      )}

      {toastMessage && (
        <div
          role="status"
          aria-live="polite"
          className="fixed bottom-6 right-6 z-50 bg-[#11131B] border border-white/[0.08] shadow-2xl rounded-2xl p-4 flex items-center gap-3"
        >
          <div className="w-8 h-8 rounded-full bg-emerald-600/20 text-emerald-400 flex items-center justify-center shrink-0">
            <CheckCircle2 className="w-5 h-5" />
          </div>
          <p className="text-sm font-semibold text-white">{toastMessage}</p>
        </div>
      )}
    </div>
  );
}
