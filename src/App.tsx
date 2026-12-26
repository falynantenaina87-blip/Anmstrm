import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  DownloadLanguage,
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
  fetchFullCatalogWithWatermark,
  fetchIncrementalCatalogUpdates,
  fetchLecteursForFilmIds,
  fetchSingleWorkTmdbPoster,
  hydrateWorkEpisodesOnly,
  isDirectMediaUrl
} from './services/supabaseService';
import {
  mergeGroupedWorks,
  mergeLecteursIntoEpisode,
  normalizeSeriesGroupingKey
} from './utils/catalogLogic';
import {
  clearCachedCatalog,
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
  clearDetectionCacheForEpisode,
  detectStreamsFromLecteurs,
  isStreamEntryExpired,
  lecteurMatchesDownloadLanguage,
  normalizeDownloadLanguage
} from './utils/streamExtractor';
import {
  assembleOfflineMedia,
  deleteOfflineMedia,
  downloadHlsToIndexedDb,
  requestPersistentHeavyStorage,
  revokeAllActiveOfflineUrls
} from './utils/heavyOfflineStorage';
import { DirectDownloader } from './utils/directDownloader';
import { IntroSplash } from './components/IntroSplash';
import {
  AnimeFilterSection,
  AppPrimaryTab,
  BottomCapsuleDock,
  Navbar
} from './components/Navbar';
import { HomeCatalog } from './components/HomeCatalog';
import { DetailModal } from './components/DetailModal';
import { PlayerModal } from './components/PlayerModal';
import { DownloadsView } from './components/DownloadsView';
import { SocialView } from './components/SocialView';
import { AboutModal } from './components/AboutModal';
import { SupportModal } from './components/SupportModal';
import { AdminAccessModal } from './components/AdminAccessModal';
import { AdminView } from './components/AdminView';
import { ThemeCustomizerModal } from './components/ThemeCustomizerModal';
import { NicknameOnboardingModal } from './components/NicknameOnboardingModal';
import {
  getVisitorIdentity,
  hasCompletedNicknamePrompt,
  markNicknamePromptSeen,
  updateVisitorLabel
} from './utils/visitorIdentity';
import {
  DEFAULT_MONETIZATION_CONFIG,
  hasDonateInfo,
  MonetizationConfig
} from './utils/appConfigHelpers';
import {
  FavoriteWorkEntry,
  loadFavoritesMap,
  resolveFavoriteWorks,
  saveFavoritesMap,
  toggleFavoriteEntry
} from './utils/favoritesStore';
import { resolveResumeItems, ResumeWorkItem } from './utils/resumeHelper';
import {
  applyThemeToDocument,
  AppThemeColors,
  DEFAULT_THEME_COLORS,
  findMatchingPresetId,
  loadThemeConfig,
  saveThemeConfig,
  StoredThemeConfig
} from './utils/themeStore';
import {
  deleteVisitorNotification,
  fetchAllReportsForAdmin,
  fetchAppUpdateConfig,
  fetchMonetizationConfig,
  fetchRecentCommentsForAdmin,
  markVisitorNotificationRead,
  subscribeToVisitorNotifications,
  VisitorNotification
} from './services/communityService';
import {
  ensureLocalFirstSeenAt,
  fetchAdminAnalyticsBundle,
  recordVisitorHeartbeat,
  snoozeLocalRatingPrompt,
  submitAppRating,
  syncVisitorNickname,
  trackEpisodeDownloaded,
  trackEpisodeWatched
} from './services/analyticsService';
import { onAuthStateChanged } from 'firebase/auth';
import { auth } from './firebase';
import { clearAdminCache, isAdminEmail, loadAdminCacheWithDedupe } from './utils/adminCache';
import { shouldShowRatingPrompt } from './utils/analyticsLogic';
import {
  dismissBroadcastId,
  fetchBroadcastConfig,
  fetchRemoteControlConfig,
  getCachedBroadcastConfig,
  getCachedRemoteControlConfig,
  getDismissedBroadcastIds,
  subscribeRemoteControlConfig
} from './services/remoteControlService';
import {
  BroadcastNotificationConfig,
  isVisitorBlocked,
  isWorkHidden,
  isWorkPinned,
  RemoteControlConfig,
  shouldShowBroadcast
} from './utils/remoteControlLogic';
import { AppRatingModal } from './components/AppRatingModal';
import { Ban, BellRing, CheckCircle2, Megaphone, Wrench, X } from 'lucide-react';

const ADMIN_REQUIRED_CLICKS = 21;
const ADMIN_IDLE_WAIT_MS = 5000;
const ADMIN_STALE_RESET_MS = 15000;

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
  const [primaryTab, setPrimaryTab] = useState<AppPrimaryTab>('anime');
  const [animeFilter, setAnimeFilter] = useState<AnimeFilterSection>('discover');
  const [searchQuery, setSearchQuery] = useState('');
  const [showAboutModal, setShowAboutModal] = useState(false);
  const [showThemeModal, setShowThemeModal] = useState(false);
  const [themeConfig, setThemeConfig] = useState<StoredThemeConfig>(() => loadThemeConfig());
  const [monetizationConfig, setMonetizationConfig] = useState<MonetizationConfig>(
    DEFAULT_MONETIZATION_CONFIG
  );
  const [showSupportModal, setShowSupportModal] = useState(false);
  const [showRatingModal, setShowRatingModal] = useState(false);

  useEffect(() => {
    applyThemeToDocument(themeConfig.colors);
  }, [themeConfig]);

  const handleUpdateThemeColors = useCallback((nextColors: AppThemeColors) => {
    const saved = saveThemeConfig({
      presetId: findMatchingPresetId(nextColors),
      colors: nextColors
    });
    setThemeConfig(saved);
  }, []);

  const handleResetThemeColors = useCallback(() => {
    const saved = saveThemeConfig({
      presetId: 'default-plum',
      colors: DEFAULT_THEME_COLORS
    });
    setThemeConfig(saved);
    showToast('Couleurs par défaut rétablies.');
  }, []);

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
  const [favoritesMap, setFavoritesMap] = useState<Record<string, FavoriteWorkEntry>>(() =>
    loadFavoritesMap()
  );
  const [posterMemoryMap, setPosterMemoryMap] = useState<Record<string, GroupedWork>>({});
  const [isLoadingCatalog, setIsLoadingCatalog] = useState(false);
  const [syncStatusText, setSyncStatusText] = useState<string | null>(null);
  const [catalogError, setCatalogError] = useState<string | null>(null);

  const [selectedWork, setSelectedWork] = useState<GroupedWork | null>(null);
  const [activeEpisodeContext, setActiveEpisodeContext] = useState<{
    episode: GroupedEpisode;
    seasonEpisodes: GroupedEpisode[];
    startPlaying?: boolean;
    initialLecteurId?: string;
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
  const [showAdminModal, setShowAdminModal] = useState(false);
  const [isAdminOpen, setIsAdminOpen] = useState(false);
  const [visitorIdentity, setVisitorIdentity] = useState(() => getVisitorIdentity());
  const [showNicknameOnboarding, setShowNicknameOnboarding] = useState(
    () => !hasCompletedNicknamePrompt()
  );
  const [notifications, setNotifications] = useState<VisitorNotification[]>([]);
  const [remoteControl, setRemoteControl] = useState<RemoteControlConfig>(() =>
    getCachedRemoteControlConfig()
  );
  const [broadcastConfig, setBroadcastConfig] = useState<BroadcastNotificationConfig>(() =>
    getCachedBroadcastConfig()
  );
  const [dismissedBroadcastIds, setDismissedBroadcastIds] = useState<string[]>(() =>
    getDismissedBroadcastIds()
  );
  const knownNotifIdsRef = useRef<Set<string>>(new Set());
  const initialNotifLoadRef = useRef(true);

  const activeControllersRef = useRef<Map<string, AbortController>>(new Map());
  const preDetectControllersRef = useRef<Map<string, AbortController>>(new Map());
  const selectedWorkIdRef = useRef<string | null>(null);

  const versionButtonRef = useRef<HTMLButtonElement | null>(null);
  const aboutVersionButtonRef = useRef<HTMLButtonElement | null>(null);
  const adminClickCountRef = useRef(0);
  const adminWaitTimerRef = useRef<number | null>(null);
  const adminStaleTimerRef = useRef<number | null>(null);

  const resetAdminSequence = useCallback(() => {
    adminClickCountRef.current = 0;
    if (adminWaitTimerRef.current !== null) {
      window.clearTimeout(adminWaitTimerRef.current);
      adminWaitTimerRef.current = null;
    }
    if (adminStaleTimerRef.current !== null) {
      window.clearTimeout(adminStaleTimerRef.current);
      adminStaleTimerRef.current = null;
    }
  }, []);

  useEffect(() => {
    const handleGlobalPointerDown = (event: PointerEvent) => {
      if (adminClickCountRef.current === 0) return;
      const target = event.target as Node | null;
      if (
        target &&
        (versionButtonRef.current?.contains(target) ||
          aboutVersionButtonRef.current?.contains(target))
      ) {
        return;
      }
      resetAdminSequence();
    };

    window.addEventListener('pointerdown', handleGlobalPointerDown, true);
    return () => {
      window.removeEventListener('pointerdown', handleGlobalPointerDown, true);
      resetAdminSequence();
    };
  }, [resetAdminSequence]);

  const handleVersionClick = useCallback(() => {
    if (showAdminModal || isAdminOpen) return;

    if (adminWaitTimerRef.current !== null) {
      window.clearTimeout(adminWaitTimerRef.current);
      adminWaitTimerRef.current = null;
    }
    if (adminStaleTimerRef.current !== null) {
      window.clearTimeout(adminStaleTimerRef.current);
      adminStaleTimerRef.current = null;
    }

    const nextCount = adminClickCountRef.current + 1;
    if (nextCount > ADMIN_REQUIRED_CLICKS) {
      resetAdminSequence();
      return;
    }

    adminClickCountRef.current = nextCount;

    if (nextCount === ADMIN_REQUIRED_CLICKS) {
      adminWaitTimerRef.current = window.setTimeout(() => {
        resetAdminSequence();
        setShowAdminModal(true);
      }, ADMIN_IDLE_WAIT_MS);
    } else {
      adminStaleTimerRef.current = window.setTimeout(() => {
        resetAdminSequence();
      }, ADMIN_STALE_RESET_MS);
    }
  }, [isAdminOpen, resetAdminSequence, showAdminModal]);

  const showToast = useCallback((msg: string) => {
    setToastMessage(msg);
    setTimeout(() => {
      setToastMessage(null);
    }, 3500);
  }, []);

  useEffect(() => {
    const unsubscribe = subscribeToVisitorNotifications(
      visitorIdentity.visitorId,
      items => {
        setNotifications(items);
        if (initialNotifLoadRef.current) {
          initialNotifLoadRef.current = false;
          for (const item of items) {
            knownNotifIdsRef.current.add(item.id);
          }
          const unreadOnMount = items.find(i => !i.read);
          if (unreadOnMount) {
            showToast(unreadOnMount.message);
          }
          return;
        }
        for (const item of items) {
          if (!knownNotifIdsRef.current.has(item.id)) {
            knownNotifIdsRef.current.add(item.id);
            if (!item.read) {
              showToast(item.message);
            }
          }
        }
      },
      () => {
        // Ignorer silencieusement si hors-ligne
      }
    );
    return unsubscribe;
  }, [visitorIdentity.visitorId, showToast]);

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
        const urlChanged = Boolean(
          cached?.supabaseUrl && SUPABASE_URL && cached.supabaseUrl !== SUPABASE_URL
        );
        if (urlChanged) {
          await clearCachedCatalog();
        } else if (cached && cached.synced && cached.works.length > 0) {
          const sorted = sortWorksAtoZ(cached.works.map(stripVisualAssetsForHome));
          setGroupedWorks(sorted);
          void loadDiscovery(sorted);

          if (SUPABASE_URL && SUPABASE_KEY) {
            void (async () => {
              try {
                if (cached.lastSyncedFilmId || cached.lastSyncedDateAjout) {
                  const delta = await fetchIncrementalCatalogUpdates(SUPABASE_URL, SUPABASE_KEY, {
                    lastFilmId: cached.lastSyncedFilmId,
                    lastDateAjout: cached.lastSyncedDateAjout
                  });
                  const nextFilmId = delta.maxFilmId ?? cached.lastSyncedFilmId;
                  const nextDate = delta.maxDateAjout ?? cached.lastSyncedDateAjout;
                  if (delta.works.length > 0) {
                    const merged = sortWorksAtoZ(
                      mergeGroupedWorks(sorted, delta.works).map(stripVisualAssetsForHome)
                    );
                    await saveCachedCatalog(merged, true, {
                      lastSyncedFilmId: nextFilmId,
                      lastSyncedDateAjout: nextDate,
                      supabaseUrl: SUPABASE_URL
                    });
                    setGroupedWorks(merged);
                    void loadDiscovery(merged);
                    if (selectedWorkIdRef.current) {
                      const activeMatch = merged.find(w => w.id === selectedWorkIdRef.current);
                      if (activeMatch) {
                        setSelectedWork(prev =>
                          prev
                            ? {
                                ...activeMatch,
                                poster_url: prev.poster_url || activeMatch.poster_url,
                                backdrop_url: prev.backdrop_url || activeMatch.backdrop_url,
                                synopsis: prev.synopsis || activeMatch.synopsis
                              }
                            : prev
                        );
                      }
                    }
                  } else if (
                    nextFilmId !== cached.lastSyncedFilmId ||
                    nextDate !== cached.lastSyncedDateAjout ||
                    !cached.supabaseUrl
                  ) {
                    await saveCachedCatalog(sorted, true, {
                      lastSyncedFilmId: nextFilmId,
                      lastSyncedDateAjout: nextDate,
                      supabaseUrl: SUPABASE_URL
                    });
                  }
                } else {
                  const refreshed = await fetchFullCatalogWithWatermark(SUPABASE_URL, SUPABASE_KEY);
                  if (refreshed.works.length > 0) {
                    const merged = sortWorksAtoZ(
                      mergeGroupedWorks(sorted, refreshed.works).map(stripVisualAssetsForHome)
                    );
                    await saveCachedCatalog(merged, true, {
                      lastSyncedFilmId: refreshed.lastFilmId,
                      lastSyncedDateAjout: refreshed.lastDateAjout,
                      supabaseUrl: SUPABASE_URL
                    });
                    setGroupedWorks(merged);
                    void loadDiscovery(merged);
                  }
                }
              } catch {
                // Conserver le cache local en cas d'erreur réseau
              }
            })();
          }
          return;
        }
      }

      if (!SUPABASE_URL || !SUPABASE_KEY) {
        await clearCachedCatalog();
        setGroupedWorks([]);
        setPopularWorks([]);
        setNewestWorks([]);
        setCatalogError('Configuration Supabase requise pour charger le catalogue.');
        return;
      }

      setIsLoadingCatalog(true);
      setSyncStatusText('Préparation du catalogue…');
      try {
        const result = await fetchFullCatalogWithWatermark(SUPABASE_URL, SUPABASE_KEY, count => {
          setSyncStatusText(`Chargement du catalogue… (${count} animés)`);
        });
        if (result.works.length === 0) {
          await clearCachedCatalog();
          setGroupedWorks([]);
          setPopularWorks([]);
          setNewestWorks([]);
          setCatalogError('Aucun animé disponible dans la base Supabase.');
          return;
        }
        const cleanHomeWorks = sortWorksAtoZ(result.works.map(stripVisualAssetsForHome));
        await saveCachedCatalog(cleanHomeWorks, true, {
          lastSyncedFilmId: result.lastFilmId,
          lastSyncedDateAjout: result.lastDateAjout,
          supabaseUrl: SUPABASE_URL
        });
        setGroupedWorks(cleanHomeWorks);
        void loadDiscovery(cleanHomeWorks);
      } catch (err) {
        setGroupedWorks([]);
        setPopularWorks([]);
        setNewestWorks([]);
        setCatalogError(
          err instanceof Error ? err.message : 'Impossible de charger le catalogue Supabase.'
        );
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

  useEffect(() => {
    void fetchMonetizationConfig()
      .then(cfg => setMonetizationConfig(cfg))
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    let active = true;
    void recordVisitorHeartbeat('web');
    void Promise.all([fetchRemoteControlConfig(), fetchBroadcastConfig()]).then(
      ([remoteCfg, bcCfg]) => {
        if (!active) return;
        setRemoteControl(remoteCfg);
        setBroadcastConfig(bcCfg);
        const state = ensureLocalFirstSeenAt();
        if (
          remoteCfg.ratingPromptEnabled &&
          shouldShowRatingPrompt(state.firstSeenAt, state.snoozedUntil, state.submitted)
        ) {
          window.setTimeout(() => {
            if (active) setShowRatingModal(true);
          }, 2800);
        }
      }
    );
    const unsubRemote = subscribeRemoteControlConfig(cfg => {
      if (!active) return;
      setRemoteControl(cfg);
      if (!cfg.socialEnabled) {
        setPrimaryTab(prev => (prev === 'social' ? 'anime' : prev));
      }
    });
    return () => {
      active = false;
      unsubRemote();
    };
  }, []);

  useEffect(() => {
    const unsub = onAuthStateChanged(auth, user => {
      if (!user || !isAdminEmail(user.email)) {
        if (!user) clearAdminCache();
        return;
      }
      void loadAdminCacheWithDedupe(async () => {
        const [
          fetchedReports,
          fetchedComments,
          fetchedMoney,
          fetchedUpdate,
          fetchedRemote,
          fetchedBroadcast,
          fetchedStats
        ] = await Promise.all([
          fetchAllReportsForAdmin(),
          fetchRecentCommentsForAdmin(),
          fetchMonetizationConfig(),
          fetchAppUpdateConfig(),
          fetchRemoteControlConfig(),
          fetchBroadcastConfig(),
          fetchAdminAnalyticsBundle().catch(() => null)
        ]);
        const resolvedUpdate =
          fetchedUpdate.updatedAt > 0
            ? fetchedUpdate
            : { ...fetchedUpdate, latestVersionCode: 14, latestVersionName: '1.4.7' };
        return {
          reports: fetchedReports,
          comments: fetchedComments,
          monetizationConfig: fetchedMoney,
          updateConfig: resolvedUpdate,
          remoteControlConfig: fetchedRemote,
          broadcastConfig: fetchedBroadcast,
          ...(fetchedStats ? { analyticsBundle: fetchedStats } : {})
        };
      }, false).catch(() => undefined);
    });
    return unsub;
  }, []);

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

      const syncEpisodesFromSupabase = async (base: GroupedWork) => {
        const hydrated = await hydrateWorkEpisodesOnly(SUPABASE_URL, SUPABASE_KEY, base);
        const existingByKey = new Map(base.episodes.map(ep => [ep.key, ep]));
        const mergedEpisodes = hydrated.episodes.map(ep => {
          const prevEp = existingByKey.get(ep.key);
          if (prevEp && prevEp.lecteursLoaded && !ep.lecteursLoaded) {
            return {
              ...ep,
              lecteurs: prevEp.lecteurs,
              lecteursLoaded: true,
              languages: Array.from(new Set([...prevEp.languages, ...ep.languages]))
            };
          }
          return ep;
        });
        const mergedWork = stripVisualAssetsForHome({
          ...hydrated,
          episodes: mergedEpisodes.length > 0 ? mergedEpisodes : base.episodes,
          episodesCached: true
        });
        await updateCachedWorkEpisodes(mergedWork);
        setGroupedWorks(prev =>
          sortWorksAtoZ(mergeGroupedWorks(prev, [mergedWork]).map(stripVisualAssetsForHome))
        );
        if (selectedWorkIdRef.current === mergedWork.id) {
          setSelectedWork(prev => ({
            ...mergedWork,
            poster_url: prev?.poster_url || work.poster_url || '',
            backdrop_url: prev?.backdrop_url || work.backdrop_url || '',
            synopsis: mergedWork.synopsis || prev?.synopsis || ''
          }));
        }
        return mergedWork;
      };

      if (!work.episodesCached || work.episodes.length === 0) {
        try {
          workWithEpisodes = await syncEpisodesFromSupabase(cleanStart);
        } catch {
          // Conserver les données locales
        }
      } else if (SUPABASE_URL && SUPABASE_KEY) {
        void syncEpisodesFromSupabase(cleanStart).catch(() => undefined);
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
        if (withDetailPoster.tmdb_id || withDetailPoster.titre_serie !== workWithEpisodes.titre_serie) {
          const strippedUpdate = stripVisualAssetsForHome(withDetailPoster);
          setGroupedWorks(prev => {
            const next = sortWorksAtoZ(
              mergeGroupedWorks(prev, [strippedUpdate]).map(stripVisualAssetsForHome)
            );
            if (next.length !== prev.length) {
              void updateCachedWorkEpisodes(strippedUpdate);
            }
            return next;
          });
        }
        if (
          selectedWorkIdRef.current === withDetailPoster.id ||
          selectedWorkIdRef.current === workWithEpisodes.id ||
          (selectedWorkIdRef.current &&
            normalizeSeriesGroupingKey(withDetailPoster.titre_serie) ===
              normalizeSeriesGroupingKey(workWithEpisodes.titre_serie))
        ) {
          selectedWorkIdRef.current = withDetailPoster.id;
          setSelectedWork(withDetailPoster);
        }
        if (withDetailPoster.poster_url || withDetailPoster.backdrop_url) {
          setPosterMemoryMap(prev => ({ ...prev, [withDetailPoster.id]: withDetailPoster }));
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

    const strictLang = normalizeDownloadLanguage(item.language);
    const hasStoredLecteurs = Boolean(item.lecteurs && item.lecteurs.length > 0);
    const lecteursPool: MergedLecteur[] = hasStoredLecteurs
      ? strictLang
        ? item.lecteurs!.filter(l => lecteurMatchesDownloadLanguage(l.langue, strictLang))
        : item.lecteurs!
      : item.streamUrl
      ? [
          {
            id: `fallback-${item.id}`,
            film_id: item.workId,
            nom_serveur: item.serverName || 'Source',
            url_iframe: item.streamUrl,
            langue: strictLang || item.language || 'VF',
            statut: 'actif',
            qualite: item.quality || 'HD'
          }
        ]
      : [];

    if (lecteursPool.length === 0) {
      preDetectControllersRef.current.delete(item.id);
      setDownloads(prev =>
        prev.map(d => (d.id === item.id ? { ...d, preDetectStatus: 'failed' } : d))
      );
      return;
    }

    try {
      const detected = await detectStreamsFromLecteurs(item.id, lecteursPool, {
        targetQuality: item.quality || 'Auto',
        preferDirectFile: true,
        languageFilter: strictLang,
        maxRobots: 10,
        signal: controller.signal
      });

      const best =
        detected.bestStream &&
        (!strictLang || lecteurMatchesDownloadLanguage(detected.bestStream.language, strictLang))
          ? detected.bestStream
          : null;
      const resolvedLang = best
        ? ((normalizeDownloadLanguage(best.language) || strictLang || best.language) as LanguageCode)
        : undefined;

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
                language: strictLang || resolvedLang || d.language,
                resolvedLanguage: resolvedLang || d.resolvedLanguage || d.language,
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

      const strictLang = normalizeDownloadLanguage(item.language);
      let sourceUrl = (item.resolvedStreamUrl || item.streamUrl || '').trim();
      let refererUrl = item.resolvedReferer || '';
      let detectedQualities = item.detectedQualities || [];
      let resolvedServerName = item.resolvedServerName || item.serverName;
      let resolvedLanguage: LanguageCode =
        (strictLang || normalizeDownloadLanguage(item.resolvedLanguage || item.language) || item.language || 'VF') as LanguageCode;

      const preDetectedMismatch = Boolean(
        strictLang &&
          item.resolvedLanguage &&
          !lecteurMatchesDownloadLanguage(item.resolvedLanguage, strictLang)
      );
      if (preDetectedMismatch) {
        sourceUrl = '';
      }

      const hasStoredLecteurs = Boolean(item.lecteurs && item.lecteurs.length > 0);
      const lecteursPool: MergedLecteur[] = hasStoredLecteurs
        ? strictLang
          ? item.lecteurs!.filter(l => lecteurMatchesDownloadLanguage(l.langue, strictLang))
          : item.lecteurs!
        : sourceUrl
        ? [
            {
              id: `fallback-${item.id}`,
              film_id: item.workId,
              nom_serveur: item.serverName || 'Source',
              url_iframe: sourceUrl,
              langue: strictLang || item.language || 'VF',
              statut: 'actif',
              qualite: item.quality || 'HD'
            }
          ]
        : [];

      if (strictLang && lecteursPool.length === 0) {
        throw new Error(`Aucune source ${strictLang} disponible pour cet épisode`);
      }

      const preDetectedExpired =
        item.preDetectStatus === 'ready' &&
        isStreamEntryExpired(item.preDetectedAt, sourceUrl);

      const failedLecteurIds = new Set<string>();
      let currentLecteurId = '';
      let sameServerRefreshedOnce = false;

      const resolveLecteurIdForStream = (
        pool: MergedLecteur[],
        refUrl?: string,
        srvName?: string
      ): string => {
        if (refUrl && refUrl.trim()) {
          const byUrl = pool.find(l => l.url_iframe && l.url_iframe.trim() === refUrl.trim());
          if (byUrl) return byUrl.id;
        }
        if (srvName && srvName.trim()) {
          const byName = pool.find(
            l => l.nom_serveur.trim().toLowerCase() === srvName.trim().toLowerCase()
          );
          if (byName) return byName.id;
        }
        return pool[0]?.id || '';
      };

      const extractFreshStream = async (forceRefresh: boolean, poolOverride?: MergedLecteur[]) => {
        const targetPool = poolOverride && poolOverride.length > 0 ? poolOverride : lecteursPool;
        if (targetPool.length === 0) return false;
        const detected = await detectStreamsFromLecteurs(item.id, targetPool, {
          targetQuality: item.quality || 'Auto',
          preferDirectFile: true,
          languageFilter: strictLang,
          maxRobots: 12,
          signal: controller.signal,
          forceRefresh
        });
        if (
          detected.bestStream &&
          (!strictLang || lecteurMatchesDownloadLanguage(detected.bestStream.language, strictLang))
        ) {
          sourceUrl = detected.bestStream.streamUrl;
          refererUrl = detected.bestStream.iframeUrl;
          resolvedServerName = detected.bestStream.serverName;
          resolvedLanguage = (normalizeDownloadLanguage(detected.bestStream.language) ||
            strictLang ||
            resolvedLanguage) as LanguageCode;
          currentLecteurId = resolveLecteurIdForStream(targetPool, refererUrl, resolvedServerName);
          if (detected.qualities.length > 0) {
            detectedQualities = detected.qualities;
          }
          return true;
        }
        if (detected.qualities.length > 0) {
          detectedQualities = detected.qualities;
        }
        if (strictLang) {
          sourceUrl = '';
          throw new Error(`Aucune source ${strictLang} détectée sur les serveurs disponibles`);
        }
        return false;
      };

      const needsRobotExtraction =
        preDetectedMismatch ||
        item.preDetectStatus !== 'ready' ||
        !item.resolvedStreamUrl ||
        !isDirectMediaUrl(sourceUrl) ||
        preDetectedExpired;

      if (needsRobotExtraction) {
        await extractFreshStream(preDetectedExpired || preDetectedMismatch);
      } else {
        currentLecteurId = resolveLecteurIdForStream(lecteursPool, refererUrl, resolvedServerName);
      }

      if (!sourceUrl) {
        throw new Error(
          strictLang
            ? `Aucun flux vidéo ${strictLang} détecté sur les serveurs disponibles`
            : 'Aucun flux vidéo détecté sur les serveurs disponibles'
        );
      }

      const isTokenExpirationError = (err: unknown): boolean => {
        const msg = err instanceof Error ? err.message : String(err ?? '');
        return /401|403|404|410|expir|protégé|html reçu|hls invalide/i.test(msg);
      };

      const maxAttempts = Math.min(14, Math.max(2, lecteursPool.length + 1));
      let completedTransfer = false;
      for (let tokenAttempt = 0; tokenAttempt < maxAttempts && !completedTransfer; tokenAttempt++) {
        if (tokenAttempt > 0) {
          const remainingPool = lecteursPool.filter(l => !failedLecteurIds.has(l.id));
          if (remainingPool.length === 0) break;
          const isSwitchingServer = failedLecteurIds.size > 0;
          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? {
                    ...d,
                    status: 'detecting',
                    statusMessage: isSwitchingServer
                      ? `Erreur serveur, essai du lecteur suivant (${remainingPool.length} restant${remainingPool.length > 1 ? 's' : ''})…`
                      : 'Lien expiré, renouvellement automatique…'
                  }
                : d
            )
          );
          const ok = await extractFreshStream(true, remainingPool);
          if (!ok || !sourceUrl) {
            break;
          }
        }

        const lowerUrl = sourceUrl.toLowerCase();
        if (lowerUrl.includes('.mpd')) {
          const mpdErr = new Error('Flux DASH (.mpd) réservé au lecteur natif Android');
          const failedId = currentLecteurId || resolveLecteurIdForStream(lecteursPool, refererUrl, resolvedServerName);
          if (failedId) failedLecteurIds.add(failedId);
          if (lecteursPool.some(l => !failedLecteurIds.has(l.id)) && tokenAttempt + 1 < maxAttempts) {
            continue;
          }
          throw mpdErr;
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
                      resolvedServerName,
                      language: strictLang || resolvedLanguage,
                      resolvedLanguage,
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
            void trackEpisodeDownloaded(item.workId, item.title, item.id, item.posterUrl);
            break;
          }

          if (!isDirectMediaUrl(sourceUrl)) {
            throw new Error('Impossible d’extraire un flux vidéo direct sur ce serveur');
          }

          // 2. Fichier direct MP4 / WebM via DirectDownloader (8 workers parallèles, blocs 3 Mo, réallocation sur blocage)
          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? {
                    ...d,
                    streamUrl: sourceUrl,
                    resolvedStreamUrl: sourceUrl,
                    resolvedReferer: refererUrl,
                    serverName: resolvedServerName,
                    resolvedServerName,
                    language: strictLang || resolvedLanguage,
                    resolvedLanguage,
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

          const directResult = await DirectDownloader.parallel({
            episodeKey: item.id,
            url: sourceUrl,
            referer: refererUrl,
            maxBytes: MAX_STORAGE_BYTES,
            signal: controller.signal,
            onProgress: (pct, speedMeta) => {
              setDownloads(prev =>
                prev.map(d =>
                  d.id === item.id
                    ? { ...d, status: 'downloading', progress: pct, fileSize: speedMeta }
                    : d
                )
              );
            }
          });

          setDownloads(prev =>
            prev.map(d =>
              d.id === item.id
                ? {
                    ...d,
                    progress: 100,
                    status: 'completed',
                    isDirectStream: true,
                    fileSize: formatBytes(directResult.totalBytes)
                  }
                : d
            )
          );
          completedTransfer = true;
          void trackEpisodeDownloaded(item.workId, item.title, item.id, item.posterUrl);
        } catch (transferErr) {
          if (controller.signal.aborted) {
            throw transferErr;
          }
          const isAuthExpired = isTokenExpirationError(transferErr);
          const failedId =
            currentLecteurId || resolveLecteurIdForStream(lecteursPool, refererUrl, resolvedServerName);
          const hasOtherLecteurs = lecteursPool.some(
            l => !failedLecteurIds.has(l.id) && l.id !== failedId
          );

          if (tokenAttempt + 1 < maxAttempts) {
            if (isAuthExpired && !sameServerRefreshedOnce && failedId) {
              sameServerRefreshedOnce = true;
              continue;
            }
            if (hasOtherLecteurs) {
              if (failedId) failedLecteurIds.add(failedId);
              continue;
            }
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

  const handleDownloadEpisode = async (
    episode: GroupedEpisode,
    lecteur: MergedLecteur,
    quality: DownloadQuality = 'Auto',
    chosenLanguage?: DownloadLanguage
  ) => {
    const parentWork = groupedWorks.find(w => w.titre_serie === episode.titre_serie);
    if (!parentWork) return;

    const targetLang: DownloadLanguage =
      chosenLanguage || normalizeDownloadLanguage(lecteur.langue) || 'VF';

    const matchingLecteurs = episode.lecteurs.filter(l =>
      lecteurMatchesDownloadLanguage(l.langue, targetLang)
    );
    const activeMatching = matchingLecteurs.filter(l => l.statut === 'actif');
    const pool = activeMatching.length > 0 ? activeMatching : matchingLecteurs;
    const orderedScopedLecteurs = [
      ...(lecteurMatchesDownloadLanguage(lecteur.langue, targetLang) ? [lecteur] : []),
      ...pool.filter(l => l.id !== lecteur.id)
    ].sort((a, b) => (a.langue === targetLang ? 0 : 1) - (b.langue === targetLang ? 0 : 1));

    const primaryLecteur = orderedScopedLecteurs[0];
    if (!primaryLecteur) {
      showToast(`Aucune source ${targetLang} disponible pour cet épisode.`);
      return;
    }

    const existing = downloads.find(d => d.id === episode.key);
    const existingLang = existing
      ? normalizeDownloadLanguage(existing.resolvedLanguage || existing.language)
      : null;

    if (existing && existingLang === targetLang) {
      showToast('Cet épisode est déjà dans votre file de téléchargement.');
      return;
    }

    if (existing) {
      const controller = activeControllersRef.current.get(episode.key);
      if (controller) {
        controller.abort();
        activeControllersRef.current.delete(episode.key);
      }
      const preCtrl = preDetectControllersRef.current.get(episode.key);
      if (preCtrl) {
        preCtrl.abort();
        preDetectControllersRef.current.delete(episode.key);
      }
      clearDetectionCacheForEpisode(episode.key);
      await deleteOfflineMedia(episode.key, existing.streamUrl);
    }

    const activeCount = downloads.filter(
      d => d.id !== episode.key && (d.status === 'downloading' || d.status === 'detecting')
    ).length;

    const newItem: DownloadItem = {
      id: episode.key,
      workId: parentWork.id,
      title: parentWork.titre_serie,
      episodeTitle: episode.episode_title,
      seasonNumber: episode.saison,
      episodeNumber: episode.episode,
      language: targetLang,
      resolvedLanguage: targetLang,
      quality,
      serverName: primaryLecteur.nom_serveur,
      posterUrl: '',
      progress: 0,
      status: activeCount < 2 ? 'detecting' : 'queued',
      fileSize: '',
      streamUrl: primaryLecteur.url_iframe,
      downloadDate: Date.now(),
      lecteurs: orderedScopedLecteurs,
      preDetectStatus: 'idle'
    };

    setDownloads(prev => [newItem, ...prev.filter(d => d.id !== episode.key)]);
    showToast(
      existing
        ? `« ${episode.episode_title} » remplacé en ${targetLang} (${quality}).`
        : `« ${episode.episode_title} » ajouté (${targetLang} · ${quality}).`
    );
  };

  const handleDownloadSeasonBatch = async (
    work: GroupedWork,
    season: number,
    episodes: GroupedEpisode[],
    languageFilter: DownloadLanguage,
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
    const existingById = new Map(downloads.map(d => [d.id, d]));
    const replacedIds = new Set<string>();
    let activeCount = downloads.filter(
      d => d.status === 'downloading' || d.status === 'detecting'
    ).length;
    const toAdd: DownloadItem[] = [];
    let skippedUnavailable = 0;

    for (const ep of orderedEpisodes) {
      const matchingLecteurs = ep.lecteurs.filter(l =>
        lecteurMatchesDownloadLanguage(l.langue, languageFilter)
      );
      const activeMatching = matchingLecteurs.filter(l => l.statut === 'actif');
      const scopedLecteurs = (activeMatching.length > 0 ? activeMatching : matchingLecteurs).sort(
        (a, b) => (a.langue === languageFilter ? 0 : 1) - (b.langue === languageFilter ? 0 : 1)
      );
      const bestLecteur = scopedLecteurs[0];
      if (!bestLecteur) {
        skippedUnavailable++;
        continue;
      }

      const existing = existingById.get(ep.key);
      if (existing) {
        const existingLang = normalizeDownloadLanguage(
          existing.resolvedLanguage || existing.language
        );
        if (existingLang === languageFilter) {
          continue;
        }
        const controller = activeControllersRef.current.get(ep.key);
        if (controller) {
          controller.abort();
          activeControllersRef.current.delete(ep.key);
        }
        const preCtrl = preDetectControllersRef.current.get(ep.key);
        if (preCtrl) {
          preCtrl.abort();
          preDetectControllersRef.current.delete(ep.key);
        }
        clearDetectionCacheForEpisode(ep.key);
        await deleteOfflineMedia(ep.key, existing.streamUrl);
        replacedIds.add(ep.key);
        if (existing.status === 'downloading' || existing.status === 'detecting') {
          activeCount = Math.max(0, activeCount - 1);
        }
      }

      const isSlotFree = activeCount < 2;
      if (isSlotFree) activeCount++;

      toAdd.push({
        id: ep.key,
        workId: work.id,
        title: work.titre_serie,
        episodeTitle: ep.episode_title,
        seasonNumber: ep.saison,
        episodeNumber: ep.episode,
        language: languageFilter,
        resolvedLanguage: languageFilter,
        quality,
        serverName: bestLecteur.nom_serveur,
        posterUrl: '',
        progress: 0,
        status: isSlotFree ? 'detecting' : 'queued',
        fileSize: '',
        streamUrl: bestLecteur.url_iframe,
        downloadDate: Date.now(),
        lecteurs: scopedLecteurs,
        preDetectStatus: 'idle'
      });
    }

    if (toAdd.length === 0) {
      if (skippedUnavailable > 0) {
        showToast(`Aucune source ${languageFilter} disponible pour les épisodes sélectionnés.`);
      } else {
        showToast(
          `Tous les épisodes sélectionnés de la saison ${season} sont déjà enregistrés en ${languageFilter}.`
        );
      }
      return;
    }

    setDownloads(prev => [...toAdd, ...prev.filter(d => !replacedIds.has(d.id))]);
    const suffix = skippedUnavailable > 0 ? ` · ${skippedUnavailable} sans ${languageFilter}` : '';
    showToast(
      `${toAdd.length} épisode(s) de la saison ${season} ajouté(s) (${languageFilter} · ${quality}${suffix}).`
    );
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
      const offlineLang = d.resolvedLanguage || d.language || 'VF';
      return {
        key: d.id,
        titre_serie: d.title,
        saison: sNum,
        episode: eNum,
        cle_tri: `${String(sNum).padStart(3, '0')}|${String(eNum).padStart(4, '0')}`,
        episode_title: d.episodeTitle || d.title,
        synopsis: '',
        duration: 'Hors-ligne',
        languages: [offlineLang],
        lecteurs:
          d.id === item.id && updatedItem.streamUrl
            ? [
                {
                  id: `offline-${d.id}`,
                  film_id: d.workId,
                  nom_serveur: d.serverName || 'Hors-ligne',
                  url_iframe: updatedItem.streamUrl,
                  langue: offlineLang,
                  statut: 'actif',
                  qualite: 'HD'
                }
              ]
            : [],
        sourceFilmIds: [d.workId]
      };
    });

    const activeOfflineLang = item.resolvedLanguage || item.language || 'VF';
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
        languages: [activeOfflineLang],
        lecteurs: updatedItem.streamUrl
          ? [
              {
                id: `offline-${item.id}`,
                film_id: item.workId,
                nom_serveur: item.serverName || 'Hors-ligne',
                url_iframe: updatedItem.streamUrl,
                langue: activeOfflineLang,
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

  const downloadedLanguageMap = useMemo(() => {
    const map: Record<string, LanguageCode | undefined> = {};
    for (const d of downloads) {
      if (d.status === 'completed') {
        map[d.id] = d.resolvedLanguage || d.language;
      }
    }
    return map;
  }, [downloads]);

  const enrichedWorkLookup = useMemo(() => {
    const map = new Map<string, GroupedWork>();
    for (const w of newestWorks) {
      map.set(w.id, w);
    }
    for (const w of popularWorks) {
      map.set(w.id, w);
    }
    for (const [id, w] of Object.entries(posterMemoryMap)) {
      map.set(id, w);
    }
    return map;
  }, [popularWorks, newestWorks, posterMemoryMap]);

  const favoriteIds = useMemo(() => new Set(Object.keys(favoritesMap)), [favoritesMap]);

  const favoriteWorks = useMemo(
    () => resolveFavoriteWorks(favoritesMap, groupedWorks, enrichedWorkLookup),
    [favoritesMap, groupedWorks, enrichedWorkLookup]
  );

  const resumeItems = useMemo(
    () => resolveResumeItems(playbackProgressMap, groupedWorks, enrichedWorkLookup, 12),
    [playbackProgressMap, groupedWorks, enrichedWorkLookup]
  );

  const handleToggleFavorite = useCallback(
    (work: GroupedWork) => {
      const enriched = enrichedWorkLookup.get(work.id) || work;
      setFavoritesMap(prev => {
        const { nextMap, isFavorite } = toggleFavoriteEntry(prev, enriched);
        saveFavoritesMap(nextMap);
        showToast(
          isFavorite
            ? `« ${work.titre_serie} » ajouté aux favoris.`
            : `« ${work.titre_serie} » retiré des favoris.`
        );
        return nextMap;
      });
    },
    [enrichedWorkLookup, showToast]
  );

  const handleResumeItem = useCallback(
    async (item: ResumeWorkItem) => {
      await handleSelectWork(item.work);
      if (item.episode) {
        const seasonEps = item.work.episodes.filter(e => e.saison === item.episode!.saison);
        setActiveEpisodeContext({
          episode: item.episode,
          seasonEpisodes: seasonEps.length > 0 ? seasonEps : [item.episode],
          startPlaying: true
        });
        void ensureEpisodeLecteurs(item.work.id, item.episode);
      }
    },
    [ensureEpisodeLecteurs, handleSelectWork]
  );

  const activeDownloadItem = activeEpisodeContext
    ? downloads.find(d => d.id === activeEpisodeContext.episode.key)
    : undefined;
  const resolvedDownloadItem =
    activeDownloadItem && activeEpisodeContext?.offlineStreamUrl
      ? { ...activeDownloadItem, streamUrl: activeEpisodeContext.offlineStreamUrl }
      : activeDownloadItem;

  return (
    <div className="min-h-screen flex flex-col bg-[var(--as-bg)] text-[var(--as-text)] font-sans antialiased selection:bg-[var(--as-accent)] selection:text-[var(--as-accent-text)] transition-colors duration-200">
      {showIntro && <IntroSplash onFinish={() => setShowIntro(false)} />}

      <Navbar
        activeTab={primaryTab}
        onSelectTab={tab => {
          setIsAdminOpen(false);
          setPrimaryTab(tab);
          window.scrollTo({ top: 0, behavior: 'smooth' });
        }}
        showSocialTab={remoteControl.socialEnabled}
        downloadsCount={downloads.length}
        onBrandClick={() => {
          setIsAdminOpen(false);
          setPrimaryTab('anime');
          setAnimeFilter('discover');
          setSearchQuery('');
        }}
        showDonateButton={hasDonateInfo(monetizationConfig)}
        onOpenDonate={() => setShowSupportModal(true)}
        onOpenThemeCustomizer={() => setShowThemeModal(true)}
        onOpenInfo={() => setShowAboutModal(true)}
        onRefresh={() => {
          void loadCatalogInitial(true);
        }}
        isRefreshing={isLoadingCatalog}
        visitorLabel={visitorIdentity.visitorLabel}
        notifications={notifications}
        onMarkNotificationRead={id => {
          void markVisitorNotificationRead(visitorIdentity.visitorId, id).catch(() => undefined);
        }}
        onDeleteNotification={id => {
          void deleteVisitorNotification(visitorIdentity.visitorId, id).catch(() => undefined);
        }}
      />

      <main className="flex-1 w-full max-w-7xl mx-auto px-3.5 sm:px-6 lg:px-8 pt-4 sm:pt-6">
        {remoteControl.bannerEnabled && remoteControl.bannerText && !isAdminOpen && (
          <div
            className={`mb-4 rounded-2xl border px-4 py-3 flex flex-wrap items-center justify-between gap-3 text-sm ${
              remoteControl.bannerLevel === 'alert'
                ? 'bg-rose-950/60 border-rose-500/40 text-rose-100'
                : remoteControl.bannerLevel === 'promo'
                ? 'bg-amber-950/50 border-amber-500/40 text-amber-100'
                : 'bg-sky-950/50 border-sky-500/35 text-sky-100'
            }`}
          >
            <div className="flex items-center gap-2.5 min-w-0">
              <Megaphone className="w-4 h-4 shrink-0" />
              <span className="font-medium">{remoteControl.bannerText}</span>
            </div>
            {remoteControl.bannerActionLabel && remoteControl.bannerActionUrl && (
              <a
                href={remoteControl.bannerActionUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="shrink-0 px-3 py-1 rounded-xl bg-white/15 hover:bg-white/25 text-xs font-bold transition-colors"
              >
                {remoteControl.bannerActionLabel}
              </a>
            )}
          </div>
        )}

        {isAdminOpen ? (
          <AdminView
            onExit={() => {
              setIsAdminOpen(false);
              void Promise.all([
                fetchMonetizationConfig().then(cfg => setMonetizationConfig(cfg)),
                fetchRemoteControlConfig().then(cfg => setRemoteControl(cfg)),
                fetchBroadcastConfig().then(cfg => setBroadcastConfig(cfg))
              ]).catch(() => undefined);
            }}
            onNotify={showToast}
          />
        ) : isVisitorBlocked(remoteControl, visitorIdentity.visitorId) ? (
          <div className="max-w-lg mx-auto my-16 bg-[#11131B] border border-rose-500/30 rounded-3xl p-8 text-center space-y-4">
            <div className="w-14 h-14 rounded-2xl bg-rose-500/15 text-rose-400 flex items-center justify-center mx-auto">
              <Ban className="w-7 h-7" />
            </div>
            <h1 className="font-display text-2xl font-extrabold text-white">
              Accès suspendu
            </h1>
            <p className="text-sm text-zinc-300">
              Votre accès à Animstream a été restreint par l’administrateur.
            </p>
            <p className="text-xs text-zinc-500">
              Identifiant : {visitorIdentity.visitorId.slice(-8)}
            </p>
          </div>
        ) : remoteControl.maintenanceEnabled ? (
          <div className="max-w-lg mx-auto my-16 bg-[#11131B] border border-amber-500/30 rounded-3xl p-8 text-center space-y-4">
            <div className="w-14 h-14 rounded-2xl bg-amber-500/15 text-amber-400 flex items-center justify-center mx-auto">
              <Wrench className="w-7 h-7" />
            </div>
            <h1 className="font-display text-2xl font-extrabold text-white">
              Maintenance en cours
            </h1>
            <p className="text-sm text-zinc-300 whitespace-pre-line">
              {remoteControl.maintenanceMessage}
            </p>
          </div>
        ) : primaryTab === 'offline' ? (
          <DownloadsView
            downloads={downloads}
            onPlayOffline={handlePlayOfflineItem}
            onTogglePauseResume={handleTogglePauseResume}
            onDeleteDownload={handleDeleteDownload}
            onResumeAll={handleResumeAllFailedOrPaused}
            transferEnabled={remoteControl.transferEnabled}
          />
        ) : primaryTab === 'social' && remoteControl.socialEnabled ? (
          <SocialView
            works={groupedWorks.filter(w => !isWorkHidden(remoteControl, w.id))}
            onOpenWork={work => {
              void handleSelectWork(work);
            }}
            onNotify={showToast}
          />
        ) : (
          <HomeCatalog
            works={groupedWorks.filter(w => !isWorkHidden(remoteControl, w.id))}
            popularWorks={[
              ...groupedWorks.filter(
                w => !isWorkHidden(remoteControl, w.id) && isWorkPinned(remoteControl, w.id)
              ),
              ...popularWorks.filter(
                w => !isWorkHidden(remoteControl, w.id) && !isWorkPinned(remoteControl, w.id)
              )
            ]}
            newestWorks={newestWorks.filter(w => !isWorkHidden(remoteControl, w.id))}
            favoriteWorks={favoriteWorks.filter(w => !isWorkHidden(remoteControl, w.id))}
            favoriteIds={favoriteIds}
            resumeItems={resumeItems.filter(r => !isWorkHidden(remoteControl, r.work.id))}
            activeFilter={animeFilter}
            onChangeFilter={filter => {
              setIsAdminOpen(false);
              setPrimaryTab('anime');
              setAnimeFilter(filter);
            }}
            searchQuery={searchQuery}
            onSearchQueryChange={q => {
              setIsAdminOpen(false);
              setSearchQuery(q);
            }}
            onSelectWork={handleSelectWork}
            onResumeItem={item => {
              void handleResumeItem(item);
            }}
            onToggleFavorite={handleToggleFavorite}
            isLoading={isLoadingCatalog}
            syncStatusText={syncStatusText}
            error={catalogError}
            onRetry={() => loadCatalogInitial(true)}
            viewMode={viewMode}
            onViewModeChange={setViewMode}
          />
        )}
      </main>

      <footer className="w-full py-4 px-4 pb-24 md:pb-8 text-center">
        <button
          ref={versionButtonRef}
          type="button"
          onClick={handleVersionClick}
          className="text-xs font-medium text-white/45 hover:text-white/70 tracking-wide select-none bg-transparent border-0 p-0 cursor-default focus:outline-none transition-colors"
        >
          v{__APP_VERSION__}
        </button>
      </footer>

      {!isAdminOpen && (
        <BottomCapsuleDock
          activeTab={primaryTab}
          onSelectTab={tab => {
            setIsAdminOpen(false);
            setPrimaryTab(tab);
            window.scrollTo({ top: 0, behavior: 'smooth' });
          }}
          showSocialTab={remoteControl.socialEnabled}
          downloadsCount={downloads.length}
        />
      )}

      <AboutModal
        isOpen={showAboutModal}
        onClose={() => setShowAboutModal(false)}
        onOpenThemeCustomizer={() => {
          setShowAboutModal(false);
          setShowThemeModal(true);
        }}
        visitorLabel={visitorIdentity.visitorLabel}
        versionButtonRef={aboutVersionButtonRef}
        onVersionClick={handleVersionClick}
      />

      <ThemeCustomizerModal
        isOpen={showThemeModal}
        themeConfig={themeConfig}
        onUpdateColors={handleUpdateThemeColors}
        onReset={handleResetThemeColors}
        onClose={() => setShowThemeModal(false)}
      />

      <SupportModal
        isOpen={showSupportModal}
        config={monetizationConfig}
        onClose={() => setShowSupportModal(false)}
      />

      {!showIntro && !isAdminOpen && !isVisitorBlocked(remoteControl, visitorIdentity.visitorId) && showNicknameOnboarding && (
        <NicknameOnboardingModal
          initialLabel={visitorIdentity.visitorLabel}
          onSave={newLabel => {
            try {
              const updated = updateVisitorLabel(newLabel);
              setVisitorIdentity(updated);
              setShowNicknameOnboarding(false);
              void syncVisitorNickname('web');
              showToast(`Pseudo enregistré : ${updated.visitorLabel}`);
            } catch (err) {
              showToast(err instanceof Error ? err.message : 'Pseudo invalide.');
            }
          }}
          onSkip={() => {
            markNicknamePromptSeen();
            setShowNicknameOnboarding(false);
          }}
        />
      )}

      {selectedWork && !activeEpisodeContext && (
        <DetailModal
          work={selectedWork}
          isFavorite={favoriteIds.has(selectedWork.id)}
          onToggleFavorite={handleToggleFavorite}
          onClose={() => {
            selectedWorkIdRef.current = null;
            setSelectedWork(null);
          }}
          onSelectEpisode={(episode, seasonEpisodes) => {
            setActiveEpisodeContext({ episode, seasonEpisodes, startPlaying: false });
            void ensureEpisodeLecteurs(selectedWork.id, episode);
            void trackEpisodeWatched(
              selectedWork.id,
              selectedWork.titre_serie,
              episode.key,
              selectedWork.poster_url
            );
          }}
          onExpandEpisodeFullscreen={(episode, seasonEpisodes, initialLecteurId) => {
            setActiveEpisodeContext({
              episode,
              seasonEpisodes,
              startPlaying: true,
              initialLecteurId
            });
            void ensureEpisodeLecteurs(selectedWork.id, episode);
            void trackEpisodeWatched(
              selectedWork.id,
              selectedWork.titre_serie,
              episode.key,
              selectedWork.poster_url
            );
          }}
          onLoadSeasonLecteurs={ensureSeasonLecteurs}
          onHydrateEpisodeLecteurs={ensureEpisodeLecteurs}
          onDownloadSeasonBatch={handleDownloadSeasonBatch}
          downloadedKeys={downloadedCompletedKeys}
          downloadedLanguageMap={downloadedLanguageMap}
          savedProgressMap={playbackProgressMap}
          onSaveProgress={handleSavePlaybackProgress}
          onNotify={showToast}
          commentsEnabled={remoteControl.commentsEnabled}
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
          downloadedLanguageMap={downloadedLanguageMap}
          onHydrateEpisodeLecteurs={ensureEpisodeLecteurs}
          startPlayingImmediately={activeEpisodeContext.startPlaying}
          initialLecteurId={activeEpisodeContext.initialLecteurId}
          offlineIsHls={activeEpisodeContext.offlineIsHls}
          onNotify={showToast}
        />
      )}

      <AdminAccessModal
        isOpen={showAdminModal}
        onClose={() => {
          setShowAdminModal(false);
        }}
        onSuccess={() => {
          setShowAdminModal(false);
          setShowAboutModal(false);
          setShowRatingModal(false);
          setIsAdminOpen(true);
          window.scrollTo({ top: 0, behavior: 'smooth' });
        }}
      />

      <AppRatingModal
        isOpen={showRatingModal && !showIntro && !isAdminOpen && !showAdminModal}
        onSubmit={async (stars, comment) => {
          await submitAppRating(stars, comment);
        }}
        onLater={() => {
          snoozeLocalRatingPrompt();
          setShowRatingModal(false);
        }}
      />

      {!showIntro &&
        !isAdminOpen &&
        shouldShowBroadcast(broadcastConfig, 'web', dismissedBroadcastIds) && (
          <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-sm">
            <div className="w-full max-w-md bg-[#11131B] border border-white/15 rounded-3xl p-6 space-y-4 shadow-2xl">
              <div className="flex items-start justify-between gap-3">
                <div className="flex items-center gap-2.5">
                  <div
                    className={`w-10 h-10 rounded-2xl flex items-center justify-center shrink-0 ${
                      broadcastConfig.level === 'alert'
                        ? 'bg-rose-500/20 text-rose-400'
                        : broadcastConfig.level === 'promo'
                        ? 'bg-amber-500/20 text-amber-400'
                        : 'bg-sky-500/20 text-sky-400'
                    }`}
                  >
                    <BellRing className="w-5 h-5" />
                  </div>
                  <h2 className="font-display text-lg font-bold text-white">
                    {broadcastConfig.title || 'Annonce Animstream'}
                  </h2>
                </div>
                <button
                  type="button"
                  aria-label="Fermer"
                  onClick={() =>
                    setDismissedBroadcastIds(dismissBroadcastId(broadcastConfig.broadcastId))
                  }
                  className="p-1.5 rounded-xl text-zinc-400 hover:text-white cursor-pointer"
                >
                  <X className="w-5 h-5" />
                </button>
              </div>
              {broadcastConfig.message && (
                <p className="text-sm text-zinc-300 leading-relaxed whitespace-pre-line">
                  {broadcastConfig.message}
                </p>
              )}
              <div className="flex flex-wrap items-center justify-end gap-2.5 pt-1">
                {broadcastConfig.actionLabel && broadcastConfig.actionUrl && (
                  <a
                    href={broadcastConfig.actionUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    onClick={() =>
                      setDismissedBroadcastIds(dismissBroadcastId(broadcastConfig.broadcastId))
                    }
                    className="px-4 py-2 rounded-xl bg-[var(--as-accent)] text-[var(--as-accent-text)] text-xs font-bold"
                  >
                    {broadcastConfig.actionLabel}
                  </a>
                )}
                <button
                  type="button"
                  onClick={() =>
                    setDismissedBroadcastIds(dismissBroadcastId(broadcastConfig.broadcastId))
                  }
                  className="px-4 py-2 rounded-xl bg-white/10 hover:bg-white/15 text-xs font-semibold text-white cursor-pointer"
                >
                  Compris
                </button>
              </div>
            </div>
          </div>
        )}

      {toastMessage && (
        <div
          role="status"
          aria-live="polite"
          className="fixed bottom-24 right-4 sm:right-6 z-50 bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 shadow-2xl rounded-2xl p-4 flex items-center gap-3 max-w-sm"
        >
          <div className="w-8 h-8 rounded-full bg-emerald-500/20 text-emerald-300 flex items-center justify-center shrink-0">
            <CheckCircle2 className="w-5 h-5" />
          </div>
          <p className="text-sm font-semibold text-[var(--as-surface-text)]">{toastMessage}</p>
        </div>
      )}
    </div>
  );
}
