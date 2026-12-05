import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  GroupedEpisode,
  GroupedWork,
  DownloadItem,
  LanguageCode,
  MergedLecteur,
  PlaybackProgress
} from './types';
import { fetchSupabaseCatalog, isDirectMediaUrl } from './services/supabaseService';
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
  if (!Number.isFinite(bytes) || bytes <= 0) return '—';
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

  const [groupedWorks, setGroupedWorks] = useState<GroupedWork[]>([]);
  const [isLoadingCatalog, setIsLoadingCatalog] = useState(false);
  const [catalogError, setCatalogError] = useState<string | null>(null);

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
        JSON.stringify({ url: supabaseUrl.trim(), key: supabaseKey.trim(), tmdbKey: tmdbApiKey.trim() })
      );
    } catch {
      // Ignorer
    }
  }, [supabaseUrl, supabaseKey, tmdbApiKey]);

  useEffect(() => {
    try {
      localStorage.setItem(DOWNLOADS_STORAGE_KEY, JSON.stringify(downloads));
    } catch {
      // Ignorer
    }
  }, [downloads]);

  const loadCatalog = useCallback(async () => {
    if (!supabaseUrl.trim() || !supabaseKey.trim()) {
      setGroupedWorks([]);
      setCatalogError(null);
      return;
    }

    setIsLoadingCatalog(true);
    setCatalogError(null);
    try {
      const works = await fetchSupabaseCatalog(
        supabaseUrl,
        supabaseKey,
        tmdbApiKey || import.meta.env.VITE_TMDB_API_KEY
      );
      setGroupedWorks(works);
    } catch (err) {
      setCatalogError(
        err instanceof Error ? err.message : 'Erreur lors du chargement du catalogue.'
      );
    } finally {
      setIsLoadingCatalog(false);
    }
  }, [supabaseUrl, supabaseKey, tmdbApiKey]);

  useEffect(() => {
    loadCatalog();
  }, [loadCatalog]);

  // Exécution réelle de la file d'attente (max 2 téléchargements simultanés)
  const startRealDownload = useCallback(async (item: DownloadItem) => {
    const sourceUrl = item.streamUrl?.trim();
    if (!sourceUrl || activeControllersRef.current.has(item.id)) return;

    const controller = new AbortController();
    activeControllersRef.current.set(item.id, controller);

    try {
      if (!isDirectMediaUrl(sourceUrl) || sourceUrl.toLowerCase().includes('.m3u8') || sourceUrl.toLowerCase().includes('.mpd')) {
        // Pour un flux adaptatif (.m3u8/.mpd) ou source distante, enregistrement du lien pour reprise rapide
        setDownloads(prev =>
          prev.map(d =>
            d.id === item.id
              ? { ...d, progress: 100, status: 'completed', fileSize: 'Flux HD' }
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
      const reader = response.body?.getReader();

      if (!reader) {
        const blob = await response.blob();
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
        return;
      }

      const chunks: Uint8Array[] = [];
      let received = 0;
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          chunks.push(value);
          received += value.length;
          const pct = contentLength > 0 ? Math.min(99, Math.round((received / contentLength) * 100)) : 50;
          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? { ...d, progress: pct, fileSize: formatBytes(contentLength || received) }
                : d
            )
          );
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
          d.id === item.id ? { ...d, status: 'error' } : d
        )
      );
    } finally {
      activeControllersRef.current.delete(item.id);
    }
  }, []);

  // Promotion automatique des éléments 'queued' jusqu'à 2 téléchargements simultanés
  useEffect(() => {
    const activeItems = downloads.filter(d => d.status === 'downloading');
    const availableSlots = Math.max(0, 2 - activeItems.length);
    const queuedToPromote = downloads.filter(d => d.status === 'queued').slice(0, availableSlots);

    if (queuedToPromote.length > 0) {
      const idsToStart = new Set(queuedToPromote.map(q => q.id));
      setDownloads(prev =>
        prev.map(d => (idsToStart.has(d.id) ? { ...d, status: 'downloading' } : d))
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

  const handleDownloadEpisode = (episode: GroupedEpisode, lecteur: MergedLecteur) => {
    const parentWork = groupedWorks.find(w => w.titre_serie === episode.titre_serie);
    if (!parentWork) return;

    if (downloads.some(d => d.id === episode.key)) {
      showToast('Cet épisode est déjà dans votre file de téléchargement.');
      return;
    }

    const activeCount = downloads.filter(d => d.status === 'downloading').length;

    const newItem: DownloadItem = {
      id: episode.key,
      workId: parentWork.id,
      title: parentWork.titre_serie,
      episodeTitle: episode.episode_title,
      seasonNumber: episode.saison,
      episodeNumber: episode.episode,
      language: lecteur.langue,
      serverName: lecteur.nom_serveur,
      posterUrl: parentWork.poster_url,
      progress: 0,
      status: activeCount < 2 ? 'downloading' : 'queued',
      fileSize: 'Calcul...',
      streamUrl: lecteur.url_iframe,
      downloadDate: Date.now()
    };

    setDownloads(prev => [newItem, ...prev]);
    showToast(`« ${episode.episode_title} » ajouté à la file d'attente.`);
  };

  const handleDownloadSeasonBatch = (
    work: GroupedWork,
    season: number,
    episodes: GroupedEpisode[],
    languageFilter?: LanguageCode | null
  ) => {
    const existingIds = new Set(downloads.map(d => d.id));
    let activeCount = downloads.filter(d => d.status === 'downloading').length;
    const toAdd: DownloadItem[] = [];

    for (const ep of episodes) {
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
        serverName: bestLecteur.nom_serveur,
        posterUrl: work.poster_url,
        progress: 0,
        status: isSlotFree ? 'downloading' : 'queued',
        fileSize: 'Calcul...',
        streamUrl: bestLecteur.url_iframe,
        downloadDate: Date.now()
      });
    }

    if (toAdd.length === 0) {
      showToast(`Tous les épisodes de la saison ${season} sont déjà enregistrés.`);
      return;
    }

    setDownloads(prev => [...toAdd, ...prev]);
    showToast(`${toAdd.length} épisodes de la saison ${season} ajoutés (2 max en parallèle).`);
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

    // Reconstitution hors-ligne autonome si le catalogue réseau n'est pas encore chargé
    const fallbackEp: GroupedEpisode = {
      key: item.id,
      titre_serie: item.title,
      saison: item.seasonNumber || 1,
      episode: item.episodeNumber || 1,
      cle_tri: (item.seasonNumber || 1) * 10000 + (item.episodeNumber || 1),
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
      poster_url: item.posterUrl,
      backdrop_url: item.posterUrl,
      synopsis: '',
      release_year: new Date().getFullYear(),
      rating: 0,
      genres: [],
      seasons: [fallbackEp.saison],
      episodes: [fallbackEp],
      availableLanguages: fallbackEp.languages
    };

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
            onSelectWork={(work) => setSelectedWork(work)}
            isConfigured={isConfigured}
            isLoading={isLoadingCatalog}
            error={catalogError}
            onOpenConfig={() => setIsConfigModalOpen(true)}
            onRetry={loadCatalog}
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
          onClose={() => setSelectedWork(null)}
          onSelectEpisode={(episode, seasonEpisodes) =>
            setActiveEpisodeContext({ episode, seasonEpisodes, startPlaying: false })
          }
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
