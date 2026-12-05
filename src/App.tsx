import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ConnectionStatus,
  DownloadQuality,
  GroupedEpisode,
  GroupedWork,
  DownloadItem,
  LanguageCode,
  MergedLecteur,
  PlaybackProgress
} from './types';
import {
  checkConnectionStatus,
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
import { togglePauseResumeDownload } from './utils/streamAndQueueLogic';
import { Navbar } from './components/Navbar';
import { HomeCatalog } from './components/HomeCatalog';
import { DetailModal } from './components/DetailModal';
import { PlayerModal } from './components/PlayerModal';
import { DownloadsView } from './components/DownloadsView';
import { AndroidCodeExplorer } from './components/AndroidCodeExplorer';
import { SupabaseConfigModal } from './components/SupabaseConfigModal';
import { CheckCircle2 } from 'lucide-react';

const PROGRESS_STORAGE_KEY = 'cineflow_playback_progress';
const DOWNLOADS_STORAGE_KEY = 'cineflow_downloads';
const SUPABASE_CONFIG_KEY = 'cineflow_supabase_config';
const OFFLINE_CACHE_NAME = 'cineflow-offline-media';

function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '';
  const mb = bytes / (1024 * 1024);
  if (mb >= 1024) return `${(mb / 1024).toFixed(1)} Go`;
  return `${Math.max(1, Math.round(mb))} Mo`;
}

export default function App() {
  const [activeTab, setActiveTab] = useState<'catalog' | 'downloads' | 'code'>('catalog');
  const [searchQuery, setSearchQuery] = useState('');

  const [isConfigModalOpen, setIsConfigModalOpen] = useState(false);
  const [supabaseUrl, setSupabaseUrl] = useState<string>(() => {
    try {
      const saved = localStorage.getItem(SUPABASE_CONFIG_KEY);
      if (saved) {
        const parsed = JSON.parse(saved);
        if (parsed.url) return parsed.url;
      }
    } catch {
      // Ignorer
    }
    return import.meta.env.VITE_SUPABASE_URL ?? '';
  });
  const [supabaseKey, setSupabaseKey] = useState<string>(() => {
    try {
      const saved = localStorage.getItem(SUPABASE_CONFIG_KEY);
      if (saved) {
        const parsed = JSON.parse(saved);
        if (parsed.key) return parsed.key;
      }
    } catch {
      // Ignorer
    }
    return import.meta.env.VITE_SUPABASE_ANON_KEY ?? '';
  });
  const [tmdbApiKey, setTmdbApiKey] = useState<string>(() => {
    try {
      const saved = localStorage.getItem(SUPABASE_CONFIG_KEY);
      if (saved) {
        const parsed = JSON.parse(saved);
        if (parsed.tmdbKey) return parsed.tmdbKey;
      }
    } catch {
      // Ignorer
    }
    return import.meta.env.VITE_TMDB_API_KEY ?? '';
  });

  const [viewMode, setViewMode] = useState<'grid' | 'list'>(() => {
    try {
      const saved = localStorage.getItem(SUPABASE_CONFIG_KEY);
      if (saved) {
        const parsed = JSON.parse(saved);
        if (parsed.viewMode === 'list' || parsed.viewMode === 'grid') return parsed.viewMode;
      }
    } catch {
      // Ignorer
    }
    return 'list';
  });

  const [groupedWorks, setGroupedWorks] = useState<GroupedWork[]>([]);
  const [selectedCategory, setSelectedCategory] = useState<'all' | 'film' | 'serie' | 'anime'>('all');
  const [isLoadingCatalog, setIsLoadingCatalog] = useState(false);
  const [syncStatusText, setSyncStatusText] = useState<string | null>(null);
  const [catalogError, setCatalogError] = useState<string | null>(null);
  const [connectionStatus, setConnectionStatus] = useState<ConnectionStatus>({
    supabase: { status: 'checking', detail: 'Vérification...' },
    tmdb: { status: 'not_configured', detail: 'À la demande' }
  });

  const [selectedWork, setSelectedWork] = useState<GroupedWork | null>(null);
  const [activeEpisodeContext, setActiveEpisodeContext] = useState<{
    episode: GroupedEpisode;
    seasonEpisodes: GroupedEpisode[];
    startPlaying?: boolean;
    offlineStreamUrl?: string;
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
  const selectedWorkIdRef = useRef<string | null>(null);

  const isConfigured = Boolean(supabaseUrl.trim() && supabaseKey.trim());

  const showToast = (msg: string) => {
    setToastMessage(msg);
    setTimeout(() => {
      setToastMessage(null);
    }, 3500);
  };

  useEffect(() => {
    try {
      localStorage.setItem(
        SUPABASE_CONFIG_KEY,
        JSON.stringify({
          url: supabaseUrl.trim(),
          key: supabaseKey.trim(),
          tmdbKey: tmdbApiKey.trim(),
          viewMode
        })
      );
    } catch {
      // Ignorer
    }
  }, [supabaseUrl, supabaseKey, tmdbApiKey, viewMode]);

  useEffect(() => {
    try {
      localStorage.setItem(DOWNLOADS_STORAGE_KEY, JSON.stringify(downloads));
    } catch {
      // Ignorer
    }
  }, [downloads]);

  const loadCatalogInitial = useCallback(
    async (forceResync = false) => {
      const healthPromise = checkConnectionStatus(supabaseUrl, supabaseKey, '');

      if (!supabaseUrl.trim() || !supabaseKey.trim()) {
        setGroupedWorks([]);
        setCatalogError(null);
        setConnectionStatus(await healthPromise);
        return;
      }

      setCatalogError(null);

      // 1. Lire le cache local A–Z persistant : si déjà synchronisé au premier démarrage, zéro rechargement Supabase !
      if (!forceResync) {
        const cached = await loadCachedCatalog();
        if (cached && cached.synced && cached.works.length > 0) {
          setGroupedWorks(sortWorksAtoZ(cached.works.map(stripVisualAssetsForHome)));
          setConnectionStatus(await healthPromise);
          return;
        }
      }

      // 2. Premier démarrage (ou resynchronisation manuelle) : charger tous les titres de A jusqu'à Z puis mettre en cache
      setIsLoadingCatalog(true);
      setSyncStatusText('Synchronisation initiale A–Z...');
      try {
        const [allWorks, health] = await Promise.all([
          fetchFullCatalogAtoZ(supabaseUrl, supabaseKey, count => {
            setSyncStatusText(`Synchronisation A–Z… (${count} titres)`);
          }),
          healthPromise
        ]);
        const cleanHomeWorks = sortWorksAtoZ(allWorks.map(stripVisualAssetsForHome));
        await saveCachedCatalog(cleanHomeWorks, true);
        setGroupedWorks(cleanHomeWorks);
        setConnectionStatus(health);
      } catch (err) {
        setCatalogError(
          err instanceof Error ? err.message : 'Erreur lors du chargement du catalogue.'
        );
        setConnectionStatus(await healthPromise);
      } finally {
        setSyncStatusText(null);
        setIsLoadingCatalog(false);
      }
    },
    [supabaseUrl, supabaseKey]
  );

  useEffect(() => {
    loadCatalogInitial(false);
  }, [loadCatalogInitial]);

  // Clic sur une série :
  // 1) Si ses épisodes + leur nombre sont déjà en cache, ne plus interroger Supabase pour les épisodes.
  // 2) Charger uniquement l'affiche TMDB de CETTE série dans l'état détail éphémère (zéro affiche sur l'accueil).
  const handleSelectWork = useCallback(
    async (work: GroupedWork) => {
      const cleanStart = stripVisualAssetsForHome(work);
      selectedWorkIdRef.current = cleanStart.id;
      setSelectedWork(cleanStart);

      const activeTmdbKey = tmdbApiKey || import.meta.env.VITE_TMDB_API_KEY || '';
      let workWithEpisodes = cleanStart;

      if (!work.episodesCached || work.episodes.length === 0) {
        if (supabaseUrl.trim() && supabaseKey.trim()) {
          try {
            const hydrated = await hydrateWorkEpisodesOnly(supabaseUrl, supabaseKey, cleanStart);
            workWithEpisodes = stripVisualAssetsForHome({ ...hydrated, episodesCached: true });
            await updateCachedWorkEpisodes(workWithEpisodes);
            setGroupedWorks(prev =>
              prev.map(w => (w.id === workWithEpisodes.id ? workWithEpisodes : w))
            );
            if (selectedWorkIdRef.current === workWithEpisodes.id) {
              setSelectedWork(workWithEpisodes);
            }
          } catch {
            // Conserver les données locales
          }
        }
      }

      // Charger UNIQUEMENT l'affiche TMDB de cette série ouverte (sans l'enregistrer sur l'accueil)
      try {
        const withDetailPoster = await fetchSingleWorkTmdbPoster(workWithEpisodes, activeTmdbKey);
        if (selectedWorkIdRef.current === withDetailPoster.id) {
          setSelectedWork(withDetailPoster);
        }
      } catch {
        // Ignorer erreur TMDB ponctuelle
      }
    },
    [supabaseUrl, supabaseKey, tmdbApiKey]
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
      if (filmIds.length === 0 || !supabaseUrl.trim() || !supabaseKey.trim()) return;
      try {
        const rows = await fetchLecteursForFilmIds(supabaseUrl, supabaseKey, filmIds);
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
    [supabaseUrl, supabaseKey]
  );

  const ensureEpisodeLecteurs = useCallback(
    async (workId: string, episode: GroupedEpisode): Promise<GroupedEpisode> => {
      if (episode.lecteursLoaded || episode.sourceFilmIds.length === 0) {
        return episode;
      }
      if (!supabaseUrl.trim() || !supabaseKey.trim()) return episode;
      try {
        const rows = await fetchLecteursForFilmIds(supabaseUrl, supabaseKey, episode.sourceFilmIds);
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
    [supabaseUrl, supabaseKey]
  );

  // Téléchargement honnête : commence à 0% pendant la détection/connexion, aucune fausse progression à 2% ou 50%
  const startRealDownload = useCallback(async (item: DownloadItem) => {
    const sourceUrl = item.streamUrl?.trim();
    if (!sourceUrl || activeControllersRef.current.has(item.id)) return;

    const controller = new AbortController();
    activeControllersRef.current.set(item.id, controller);
    const MAX_IN_MEMORY_BYTES = 150 * 1024 * 1024;

    try {
      const lowerUrl = sourceUrl.toLowerCase();
      if (!isDirectMediaUrl(sourceUrl) || lowerUrl.includes('.m3u8') || lowerUrl.includes('.mpd')) {
        setDownloads(prev =>
          prev.map(d =>
            d.id === item.id
              ? {
                  ...d,
                  progress: 0,
                  status: 'error',
                  fileSize: '',
                  statusMessage: 'Flux iframe/HLS : utilisez l’application Android pour extraire et télécharger'
                }
              : d
          )
        );
        return;
      }

      const response = await fetch(sourceUrl, { signal: controller.signal });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }

      const contentLength = Number(response.headers.get('content-length') || 0);
      if (contentLength > MAX_IN_MEMORY_BYTES) {
        await response.body?.cancel().catch(() => undefined);
        setDownloads(prev =>
          prev.map(d =>
            d.id === item.id
              ? {
                  ...d,
                  progress: 0,
                  status: 'error',
                  fileSize: formatBytes(contentLength),
                  statusMessage: 'Fichier > 150 Mo : téléchargement natif Android requis'
                }
              : d
          )
        );
        return;
      }

      setDownloads(prev =>
        prev.map(d =>
          d.id === item.id
            ? {
                ...d,
                status: 'downloading',
                progress: 0,
                statusMessage: undefined,
                fileSize: contentLength > 0 ? formatBytes(contentLength) : ''
              }
            : d
        )
      );

      const reader = response.body?.getReader();

      if (!reader) {
        const blob = await response.blob();
        if (blob.size <= MAX_IN_MEMORY_BYTES && 'caches' in window) {
          const cache = await caches.open(OFFLINE_CACHE_NAME);
          await cache.put(sourceUrl, new Response(blob));
        }
        setDownloads(prev =>
          prev.map(d =>
            d.id === item.id
              ? { ...d, progress: 100, status: 'completed', fileSize: formatBytes(blob.size) }
              : d
          )
        );
        return;
      }

      const chunks: Uint8Array[] = [];
      let received = 0;
      let lastUpdateAt = 0;
      let lastPct = -1;

      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          received += value.length;
          if (received > MAX_IN_MEMORY_BYTES) {
            await reader.cancel().catch(() => undefined);
            chunks.length = 0;
            setDownloads(prev =>
              prev.map(d =>
                d.id === item.id
                  ? {
                      ...d,
                      progress: 0,
                      status: 'error',
                      fileSize: '> 150 Mo',
                      statusMessage: 'Fichier > 150 Mo : téléchargement natif Android requis'
                    }
                  : d
              )
            );
            return;
          }
          chunks.push(value);
          const pct = contentLength > 0 ? Math.min(99, Math.round((received / contentLength) * 100)) : 0;
          const now = Date.now();
          if (now - lastUpdateAt >= 350 && (pct !== lastPct || contentLength === 0)) {
            lastUpdateAt = now;
            lastPct = pct;
            setDownloads(prev =>
              prev.map(d =>
                d.id === item.id
                  ? { ...d, status: 'downloading', progress: pct, fileSize: formatBytes(contentLength || received) }
                  : d
              )
            );
          }
        }
      }

      const blob = new Blob(chunks as BlobPart[], {
        type: response.headers.get('content-type') || 'video/mp4'
      });
      if ('caches' in window) {
        const cache = await caches.open(OFFLINE_CACHE_NAME);
        await cache.put(sourceUrl, new Response(blob));
      }

      setDownloads(prev =>
        prev.map(d =>
          d.id === item.id
            ? { ...d, progress: 100, status: 'completed', fileSize: formatBytes(blob.size) }
            : d
        )
      );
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

  useEffect(() => {
    const activeItems = downloads.filter(d => d.status === 'detecting' || d.status === 'downloading');
    const availableSlots = Math.max(0, 2 - activeItems.length);
    const queuedToPromote = downloads.filter(d => d.status === 'queued').slice(0, availableSlots);

    if (queuedToPromote.length > 0) {
      const idsToStart = new Set(queuedToPromote.map(q => q.id));
      setDownloads(prev =>
        prev.map(d => (idsToStart.has(d.id) ? { ...d, status: 'detecting', progress: 0 } : d))
      );
    }

    for (const active of activeItems) {
      if (!activeControllersRef.current.has(active.id)) {
        startRealDownload(active);
      }
    }
  }, [downloads, startRealDownload]);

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
        // Ignorer si quota dépassé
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
      downloadDate: Date.now()
    };

    setDownloads(prev => [newItem, ...prev]);
    showToast(`« ${episode.episode_title} » ajouté en ${quality}.`);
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
    if (missingIds.length > 0 && supabaseUrl.trim() && supabaseKey.trim()) {
      try {
        const fetchedRows = await fetchLecteursForFilmIds(supabaseUrl, supabaseKey, missingIds);
        hydratedEpisodes = episodes.map(ep => {
          const epIdSet = new Set(ep.sourceFilmIds);
          const matching = fetchedRows.filter(r => epIdSet.has(String(r.film_id ?? '').trim()));
          return mergeLecteursIntoEpisode(ep, matching);
        });
      } catch {
        // Fallback sur les lecteurs déjà chargés
      }
    }

    const existingIds = new Set(downloads.map(d => d.id));
    let activeCount = downloads.filter(
      d => d.status === 'downloading' || d.status === 'detecting'
    ).length;
    const toAdd: DownloadItem[] = [];

    for (const ep of hydratedEpisodes) {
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
        language: bestLecteur.langue,
        quality,
        serverName: bestLecteur.nom_serveur,
        posterUrl: '',
        progress: 0,
        status: isSlotFree ? 'detecting' : 'queued',
        fileSize: '',
        streamUrl: bestLecteur.url_iframe,
        downloadDate: Date.now()
      });
    }

    if (toAdd.length === 0) {
      showToast(`Tous les épisodes de la saison ${season} sont déjà enregistrés.`);
      return;
    }

    setDownloads(prev => [...toAdd, ...prev]);
    showToast(`${toAdd.length} épisodes de la saison ${season} ajoutés en ${quality}.`);
  };

  const handleTogglePauseResume = (id: string) => {
    const controller = activeControllersRef.current.get(id);
    if (controller) {
      controller.abort();
      activeControllersRef.current.delete(id);
    }
    setDownloads(prev => togglePauseResumeDownload(prev, id, 2));
  };

  const handleDeleteDownload = async (id: string) => {
    const target = downloads.find(d => d.id === id);
    const controller = activeControllersRef.current.get(id);
    if (controller) {
      controller.abort();
      activeControllersRef.current.delete(id);
    }
    if (target?.streamUrl && 'caches' in window) {
      try {
        const cache = await caches.open(OFFLINE_CACHE_NAME);
        await cache.delete(target.streamUrl);
      } catch {
        // Ignorer
      }
    }
    setDownloads(prev => prev.filter(d => d.id !== id));
    showToast('Vidéo supprimée de vos téléchargements.');
  };

  const handlePlayOfflineItem = async (item: DownloadItem) => {
    let playableUrl = item.streamUrl || '';
    if (playableUrl && 'caches' in window) {
      try {
        const cache = await caches.open(OFFLINE_CACHE_NAME);
        const cached = await cache.match(playableUrl);
        if (cached) {
          const blob = await cached.blob();
          playableUrl = URL.createObjectURL(blob);
        }
      } catch {
        // Fallback sur streamUrl
      }
    }

    const updatedItem: DownloadItem = { ...item, streamUrl: playableUrl };
    const parentWork = groupedWorks.find(w => w.id === item.workId);

    if (parentWork) {
      const matchingEpisode =
        parentWork.episodes.find(e => e.key === item.id) || parentWork.episodes[0];
      if (matchingEpisode) {
        const seasonEps = parentWork.episodes.filter(e => e.saison === matchingEpisode.saison);
        selectedWorkIdRef.current = parentWork.id;
        setSelectedWork(parentWork);
        setActiveEpisodeContext({
          episode: matchingEpisode,
          seasonEpisodes: seasonEps,
          startPlaying: true,
          offlineStreamUrl: playableUrl
        });
        return;
      }
    }

    const sNum = item.seasonNumber || 1;
    const eNum = item.episodeNumber || 1;
    const fallbackEp: GroupedEpisode = {
      key: item.id,
      titre_serie: item.title,
      saison: sNum,
      episode: eNum,
      cle_tri: `${String(sNum).padStart(3, '0')}|${String(eNum).padStart(4, '0')}`,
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

    const fallbackWork: GroupedWork = {
      id: item.workId,
      titre_serie: item.title,
      type: item.seasonNumber ? 'serie' : 'film',
      poster_url: '',
      backdrop_url: '',
      synopsis: '',
      release_year: new Date().getFullYear(),
      rating: 0,
      genres: [],
      seasons: [fallbackEp.saison],
      episodes: [fallbackEp],
      availableLanguages: fallbackEp.languages
    };

    selectedWorkIdRef.current = fallbackWork.id;
    setSelectedWork(fallbackWork);
    setActiveEpisodeContext({
      episode: fallbackEp,
      seasonEpisodes: [fallbackEp],
      startPlaying: true,
      offlineStreamUrl: playableUrl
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
    <div className="min-h-screen bg-zinc-950 text-white font-sans antialiased selection:bg-red-600 selection:text-white">
      <Navbar
        activeTab={activeTab}
        setActiveTab={setActiveTab}
        searchQuery={searchQuery}
        setSearchQuery={setSearchQuery}
        downloadsCount={downloads.length}
        onOpenConfig={() => setIsConfigModalOpen(true)}
      />

      <main className="max-w-7xl mx-auto px-4 lg:px-8 py-8">
        {activeTab === 'catalog' && (
          <HomeCatalog
            works={groupedWorks}
            searchQuery={searchQuery}
            onSelectWork={handleSelectWork}
            isConfigured={isConfigured}
            isLoading={isLoadingCatalog}
            syncStatusText={syncStatusText}
            selectedCategory={selectedCategory}
            onCategoryChange={setSelectedCategory}
            connectionStatus={connectionStatus}
            error={catalogError}
            onOpenConfig={() => setIsConfigModalOpen(true)}
            onRetry={() => loadCatalogInitial(true)}
            viewMode={viewMode}
            onViewModeChange={setViewMode}
          />
        )}

        {activeTab === 'downloads' && (
          <DownloadsView
            downloads={downloads}
            onPlayOffline={handlePlayOfflineItem}
            onTogglePauseResume={handleTogglePauseResume}
            onDeleteDownload={handleDeleteDownload}
          />
        )}

        {activeTab === 'code' && (
          <AndroidCodeExplorer />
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
            const seasonEps = selectedWork.episodes.filter(e => e.saison === nextEp.saison);
            setActiveEpisodeContext({
              episode: nextEp,
              seasonEpisodes: seasonEps,
              startPlaying
            });
            void ensureEpisodeLecteurs(selectedWork.id, nextEp);
          }}
          onClose={() => setActiveEpisodeContext(null)}
          onDownloadEpisode={handleDownloadEpisode}
          onDownloadSeasonBatch={handleDownloadSeasonBatch}
          startPlayingImmediately={activeEpisodeContext.startPlaying}
        />
      )}

      <SupabaseConfigModal
        isOpen={isConfigModalOpen}
        onClose={() => setIsConfigModalOpen(false)}
        supabaseUrl={supabaseUrl}
        setSupabaseUrl={setSupabaseUrl}
        supabaseKey={supabaseKey}
        setSupabaseKey={setSupabaseKey}
        tmdbApiKey={tmdbApiKey}
        setTmdbApiKey={setTmdbApiKey}
      />

      {toastMessage && (
        <div
          role="status"
          aria-live="polite"
          className="fixed bottom-6 right-6 z-50 bg-zinc-900 border border-zinc-800 shadow-2xl rounded-2xl p-4 flex items-center gap-3"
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
