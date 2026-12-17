import React, { useState, useEffect, useRef, useMemo } from 'react';
import {
  DownloadItem,
  DownloadLanguage,
  DownloadQuality,
  GroupedEpisode,
  GroupedWork,
  LanguageCode,
  MergedLecteur,
  PlaybackProgress
} from '../types';
import { DownloadQualityModal } from './DownloadQualityModal';
import { DownloadSelectionModal } from './DownloadSelectionModal';
import {
  getEpisodeAvailableDownloadLanguages,
  lecteurMatchesDownloadLanguage,
  normalizeDownloadLanguage,
  probeEpisodesQualitiesPool
} from '../utils/streamExtractor';
import {
  resolveFallbackChain,
  shouldOfferResume,
  formatPlaybackTime
} from '../utils/streamAndQueueLogic';
import { isDirectMediaUrl } from '../services/supabaseService';
import {
  X,
  Play,
  Download,
  CheckCircle2,
  ArrowLeft,
  Tv,
  AlertCircle,
  Loader2,
  Layers,
  SkipForward,
  Maximize,
  Minimize,
  Gauge,
  SlidersHorizontal,
  RotateCcw,
  Smartphone,
  Flag
} from 'lucide-react';
import Hls from 'hls.js';
import { ReportModal } from './ReportModal';
import { SwipeSeekHud, useVideoSwipeSeek } from './VideoSwipeOverlay';

interface PlayerModalProps {
  work: GroupedWork;
  episode: GroupedEpisode;
  seasonEpisodes: GroupedEpisode[];
  nextEpisode: GroupedEpisode | null;
  downloadItem?: DownloadItem;
  savedProgress?: PlaybackProgress;
  onSaveProgress: (episodeKey: string, positionSec: number, durationSec: number) => void;
  onSelectEpisode: (episode: GroupedEpisode, startPlaying?: boolean) => void;
  onClose: () => void;
  onDownloadEpisode: (
    episode: GroupedEpisode,
    lecteur: MergedLecteur,
    quality?: DownloadQuality,
    language?: DownloadLanguage
  ) => void;
  onDownloadSeasonBatch: (
    work: GroupedWork,
    season: number,
    episodes: GroupedEpisode[],
    languageFilter: DownloadLanguage,
    quality?: DownloadQuality
  ) => void;
  downloadedKeys?: string[];
  downloadedLanguageMap?: Record<string, LanguageCode | undefined>;
  onHydrateEpisodeLecteurs?: (workId: string, episode: GroupedEpisode) => Promise<GroupedEpisode>;
  startPlayingImmediately?: boolean;
  initialLecteurId?: string;
  offlineIsHls?: boolean;
  onNotify?: (msg: string) => void;
}

const SPEED_OPTIONS = [0.5, 1, 1.25, 1.5, 2] as const;
const QUALITY_OPTIONS = ['Auto', '1080p', '720p', '480p'] as const;

export const PlayerModal: React.FC<PlayerModalProps> = ({
  work,
  episode,
  seasonEpisodes,
  nextEpisode,
  downloadItem,
  savedProgress,
  onSaveProgress,
  onSelectEpisode,
  onClose,
  onDownloadEpisode,
  onDownloadSeasonBatch,
  downloadedKeys = [],
  downloadedLanguageMap,
  onHydrateEpisodeLecteurs,
  startPlayingImmediately = false,
  initialLecteurId,
  offlineIsHls = false,
  onNotify
}) => {
  const [selectedLang, setSelectedLang] = useState<LanguageCode | null>(null);
  const [isPlaying, setIsPlaying] = useState(startPlayingImmediately);
  const [isPreparing, setIsPreparing] = useState(startPlayingImmediately);
  const [preparationStatus, setPreparationStatus] = useState('Connexion au lecteur...');
  const [failoverNotice, setFailoverNotice] = useState<string | null>(null);
  const [playbackError, setPlaybackError] = useState<string | null>(null);
  const [activeStreamUrl, setActiveStreamUrl] = useState<string>('');
  const [isEmbedMode, setIsEmbedMode] = useState(false);
  const [playbackSpeed, setPlaybackSpeed] = useState<number>(1);
  const [selectedQuality, setSelectedQuality] = useState<string>('Auto');
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [isLandscapeMode, setIsLandscapeMode] = useState(false);
  const [resumeBannerPos, setResumeBannerPos] = useState<number | null>(null);
  const [pendingDownloadLecteur, setPendingDownloadLecteur] = useState<MergedLecteur | null>(null);
  const [showBatchQualityModal, setShowBatchQualityModal] = useState(false);
  const [showReportModal, setShowReportModal] = useState(false);
  const [episodeDetectedQualities, setEpisodeDetectedQualities] = useState<{
    status: 'detecting' | 'ready' | 'unavailable';
    qualities: DownloadQuality[];
  }>({ status: 'detecting', qualities: [] });

  const playerContainerRef = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const hlsRef = useRef<Hls | null>(null);
  const lastSavedRef = useRef<number>(0);
  const chainRef = useRef<MergedLecteur[]>([]);
  const chainIndexRef = useRef<number>(0);

  const { swipePreview, swipeHandlers } = useVideoSwipeSeek({
    videoRef,
    enabled: isPlaying && !isPreparing && !isEmbedMode && !playbackError && Boolean(activeStreamUrl),
    onSeekCommitted: (targetSec, durationSec) => {
      onSaveProgress(episode.key, targetSec, durationSec);
    }
  });

  const filteredLecteurs = useMemo(() => {
    if (!selectedLang) return episode.lecteurs;
    return episode.lecteurs.filter(l => l.langue === selectedLang);
  }, [episode.lecteurs, selectedLang]);

  const [selectedLecteurId, setSelectedLecteurId] = useState<string>(() => {
    const preferred = initialLecteurId
      ? episode.lecteurs.find(l => l.id === initialLecteurId)
      : undefined;
    const firstActive = episode.lecteurs.find(l => l.statut === 'actif');
    return preferred?.id || firstActive?.id || episode.lecteurs[0]?.id || '';
  });

  // Réinitialiser proprement la sélection quand on change d'épisode
  useEffect(() => {
    const preferred = initialLecteurId
      ? episode.lecteurs.find(l => l.id === initialLecteurId)
      : undefined;
    const firstActive = episode.lecteurs.find(l => l.statut === 'actif');
    setSelectedLang(null);
    setSelectedQuality('Auto');
    setSelectedLecteurId(preferred?.id || firstActive?.id || episode.lecteurs[0]?.id || '');
    setFailoverNotice(null);
    setPlaybackError(null);
    setActiveStreamUrl('');
    setIsEmbedMode(false);
    setResumeBannerPos(null);

    const ctrl = new AbortController();
    setEpisodeDetectedQualities({ status: 'detecting', qualities: [] });
    void probeEpisodesQualitiesPool([episode], {
      concurrency: 1,
      signal: ctrl.signal,
      hydrateLecteurs: onHydrateEpisodeLecteurs
        ? ep => onHydrateEpisodeLecteurs(work.id, ep)
        : undefined,
      onEpisodeUpdate: (_k, st) => {
        setEpisodeDetectedQualities({
          status: st.status === 'detecting' || st.status === 'idle' ? 'detecting' : st.status,
          qualities: st.qualities
        });
      }
    });
    return () => ctrl.abort();
  }, [episode.key, episode.lecteurs, initialLecteurId]);

  const selectedLecteur = useMemo(() => {
    return (
      filteredLecteurs.find(l => l.id === selectedLecteurId) ||
      filteredLecteurs.find(l => l.statut === 'actif') ||
      filteredLecteurs[0] ||
      null
    );
  }, [filteredLecteurs, selectedLecteurId]);

  useEffect(() => {
    if (selectedLecteur && selectedLecteur.id !== selectedLecteurId) {
      setSelectedLecteurId(selectedLecteur.id);
    }
  }, [selectedLecteur, selectedLecteurId]);

  const selectedLecteurRef = useRef(selectedLecteur);
  selectedLecteurRef.current = selectedLecteur;

  const advanceToCandidate = (idx: number, previousServerName?: string) => {
    const chain = chainRef.current;
    if (idx >= chain.length) {
      setIsPreparing(false);
      setActiveStreamUrl('');
      setPlaybackError('Aucune source de lecture disponible pour cet épisode.');
      return;
    }

    const candidate = chain[idx];
    chainIndexRef.current = idx;
    if (previousServerName) {
      setFailoverNotice(
        `${previousServerName} indisponible — bascule automatique sur ${candidate.nom_serveur} (${candidate.langue})`
      );
    }
    setSelectedLecteurId(candidate.id);
    setPreparationStatus(`Connexion à ${candidate.nom_serveur} (${candidate.langue})...`);
    setPlaybackError(null);

    const url = candidate.url_iframe.trim();
    if (!url) {
      advanceToCandidate(idx + 1, candidate.nom_serveur);
      return;
    }

    setIsEmbedMode(!isDirectMediaUrl(url));
    setActiveStreamUrl(url);
    setIsPreparing(false);
  };

  // Initialisation de la source sélectionnée (hors-ligne ou chaîne de failover)
  useEffect(() => {
    const initialLecteur = selectedLecteurRef.current;
    if (!isPlaying) return;

    setPlaybackError(null);
    setFailoverNotice(null);

    if (downloadItem?.status === 'completed' && downloadItem.streamUrl) {
      setIsPreparing(false);
      setIsEmbedMode(!isDirectMediaUrl(downloadItem.streamUrl));
      setActiveStreamUrl(downloadItem.streamUrl);
      return;
    }

    if (!initialLecteur) {
      setIsPreparing(false);
      setPlaybackError('Aucune source active disponible pour cet épisode.');
      return;
    }

    const chain = resolveFallbackChain(episode, initialLecteur);
    chainRef.current = chain;
    if (chain.length === 0) {
      setIsPreparing(false);
      setPlaybackError('Aucune source active disponible pour cet épisode.');
      return;
    }

    setIsPreparing(true);
    advanceToCandidate(0);

    return () => {
      if (hlsRef.current) {
        hlsRef.current.destroy();
        hlsRef.current = null;
      }
    };
  }, [isPlaying, episode.key, downloadItem?.status, downloadItem?.streamUrl]);

  // Initialisation du lecteur vidéo unifié (HLS / MP4) + reprise + failover sur erreur fatale
  useEffect(() => {
    if (!isPlaying || isPreparing || isEmbedMode || !activeStreamUrl || !videoRef.current) return;

    const video = videoRef.current;

    const handleStreamFailure = () => {
      const current = chainRef.current[chainIndexRef.current];
      advanceToCandidate(chainIndexRef.current + 1, current?.nom_serveur || 'Source précédente');
    };

    const applyResumeIfSaved = () => {
      if (
        savedProgress &&
        savedProgress.episodeKey === episode.key &&
        shouldOfferResume(savedProgress.positionSec, video.duration || savedProgress.durationSec)
      ) {
        video.currentTime = savedProgress.positionSec;
        setResumeBannerPos(savedProgress.positionSec);
      } else {
        setResumeBannerPos(null);
      }
      video.playbackRate = playbackSpeed;
    };

    if (activeStreamUrl.toLowerCase().includes('.m3u8') || offlineIsHls) {
      if (Hls.isSupported()) {
        if (hlsRef.current) {
          hlsRef.current.destroy();
        }
        const hls = new Hls();
        hls.loadSource(activeStreamUrl);
        hls.attachMedia(video);
        hlsRef.current = hls;
        hls.on(Hls.Events.MANIFEST_PARSED, () => {
          applyResumeIfSaved();
          video.play().catch(() => {});
        });
        hls.on(Hls.Events.ERROR, (_evt, data) => {
          if (data.fatal) {
            hls.destroy();
            handleStreamFailure();
          }
        });
      } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
        video.src = activeStreamUrl;
        video.addEventListener('loadedmetadata', () => {
          applyResumeIfSaved();
          video.play().catch(() => {});
        }, { once: true });
        video.addEventListener('error', handleStreamFailure, { once: true });
      }
    } else {
      video.src = activeStreamUrl;
      const onLoaded = () => {
        applyResumeIfSaved();
        video.play().catch(() => {});
      };
      video.addEventListener('loadedmetadata', onLoaded, { once: true });
      video.addEventListener('error', handleStreamFailure, { once: true });
    }

    return () => {
      if (hlsRef.current) {
        hlsRef.current.destroy();
        hlsRef.current = null;
      }
    };
  }, [isPlaying, isPreparing, isEmbedMode, activeStreamUrl, episode.key]);

  useEffect(() => {
    if (videoRef.current) {
      videoRef.current.playbackRate = playbackSpeed;
    }
  }, [playbackSpeed]);

  const handleQualityChange = (quality: string) => {
    setSelectedQuality(quality);
    const hls = hlsRef.current;
    if (!hls || !hls.levels || hls.levels.length === 0) return;

    if (quality === 'Auto') {
      hls.currentLevel = -1;
      return;
    }
    const targetHeight = parseInt(quality.replace('p', ''), 10);
    const idx = hls.levels.findIndex(lvl => lvl.height <= targetHeight);
    if (idx >= 0) {
      hls.currentLevel = idx;
    }
  };

  const handleCycleSpeed = () => {
    const idx = SPEED_OPTIONS.indexOf(playbackSpeed as (typeof SPEED_OPTIONS)[number]);
    const next = SPEED_OPTIONS[(idx + 1) % SPEED_OPTIONS.length];
    setPlaybackSpeed(next);
  };

  const handleToggleFullscreen = () => {
    const el = playerContainerRef.current;
    if (!el) return;
    if (!document.fullscreenElement) {
      el.requestFullscreen?.().then(() => setIsFullscreen(true)).catch(() => {});
    } else {
      document.exitFullscreen?.().then(() => setIsFullscreen(false)).catch(() => {});
    }
  };

  const handleToggleOrientation = async () => {
    const nextLandscape = !isLandscapeMode;
    setIsLandscapeMode(nextLandscape);
    const orientationApi = (
      screen as unknown as {
        orientation?: {
          lock?: (mode: string) => Promise<void>;
          unlock?: () => void;
        };
      }
    )?.orientation;

    if (nextLandscape) {
      if (!document.fullscreenElement && playerContainerRef.current?.requestFullscreen) {
        try {
          await playerContainerRef.current.requestFullscreen();
          setIsFullscreen(true);
        } catch {
          // Ignorer si le navigateur refuse le plein écran auto
        }
      }
      try {
        await orientationApi?.lock?.('landscape');
      } catch {
        // Ignorer sur desktop ou iOS Safari
      }
    } else {
      try {
        await orientationApi?.lock?.('portrait');
      } catch {
        try {
          orientationApi?.unlock?.();
        } catch {
          // Ignorer
        }
      }
      if (document.fullscreenElement && document.exitFullscreen) {
        try {
          await document.exitFullscreen();
          setIsFullscreen(false);
        } catch {
          // Ignorer
        }
      }
    }
  };

  const handleTimeUpdate = () => {
    const video = videoRef.current;
    if (!video || !video.duration || Number.isNaN(video.duration)) return;
    const now = Date.now();
    if (now - lastSavedRef.current >= 2000) {
      lastSavedRef.current = now;
      onSaveProgress(episode.key, video.currentTime, video.duration);
    }
  };

  const isDownloaded = downloadItem?.status === 'completed';
  const isQueuedOrActive =
    downloadItem?.status === 'downloading' || downloadItem?.status === 'queued';

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={`Lecture et téléchargement pour ${episode.episode_title}`}
      className="fixed inset-0 z-50 flex items-center justify-center p-3 md:p-6 bg-zinc-950/90 backdrop-blur-xl overflow-y-auto"
    >
      <div className="relative w-full max-w-5xl bg-zinc-900 border border-zinc-800 rounded-3xl overflow-hidden shadow-2xl flex flex-col my-auto max-h-[92vh]">
        
        {/* Top Bar */}
        <div className="flex items-center justify-between px-5 md:px-6 py-4 bg-zinc-950 border-b border-zinc-800 shrink-0">
          <div className="flex items-center gap-3">
            {isPlaying && (
              <button
                type="button"
                onClick={() => setIsPlaying(false)}
                aria-label="Revenir au choix de la source"
                className="p-2 rounded-xl bg-zinc-900 border border-zinc-800 text-zinc-300 hover:text-white transition-colors"
              >
                <ArrowLeft className="w-4 h-4" />
              </button>
            )}
            <div>
              <span className="text-xs text-rose-400 font-semibold tracking-wide">
                {work.titre_serie} · Saison {episode.saison} Ép. {episode.episode}
              </span>
              <div className="flex items-center gap-2 flex-wrap">
                <h3 className="font-display text-white font-bold text-base md:text-lg line-clamp-1">
                  {episode.episode_title}
                </h3>
                {episodeDetectedQualities.status === 'detecting' ? (
                  <Loader2 className="w-3.5 h-3.5 text-amber-300 animate-spin shrink-0" />
                ) : (
                  episodeDetectedQualities.qualities.map(q => (
                    <span
                      key={q}
                      className="px-1.5 py-0.5 rounded bg-zinc-900 border border-white/10 text-[10px] font-bold text-zinc-200 tabular-nums"
                    >
                      {q}
                    </span>
                  ))
                )}
              </div>
            </div>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={() => setShowReportModal(true)}
              aria-label="Signaler un problème sur cet épisode"
              title="Signaler un problème"
              className="px-3 h-10 rounded-full bg-zinc-900 border border-zinc-800 text-zinc-300 hover:text-white flex items-center gap-1.5 text-xs font-semibold transition-colors cursor-pointer"
            >
              <Flag className="w-3.5 h-3.5 text-rose-400" />
              <span className="hidden sm:inline">Signaler</span>
            </button>

            <button
              type="button"
              onClick={onClose}
              aria-label="Fermer le lecteur"
              className="w-10 h-10 rounded-full bg-zinc-900 border border-zinc-800 text-zinc-300 hover:text-white flex items-center justify-center transition-colors cursor-pointer"
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        </div>

        {/* Either Server Selection View OR Unified Video Player */}
        {!isPlaying ? (
          <div className="p-6 md:p-8 space-y-6 overflow-y-auto flex-1">
            
            {savedProgress &&
              savedProgress.episodeKey === episode.key &&
              shouldOfferResume(savedProgress.positionSec, savedProgress.durationSec) && (
                <div className="bg-[#08090C] border border-rose-500/40 rounded-2xl p-3.5 flex items-center justify-between gap-3">
                  <div className="flex items-center gap-2.5 text-sm text-zinc-200">
                    <RotateCcw className="w-4 h-4 text-rose-500 shrink-0" />
                    <span>
                      Reprise disponible à <strong>{formatPlaybackTime(savedProgress.positionSec)}</strong>
                    </span>
                  </div>
                  <button
                    type="button"
                    onClick={() => setIsPlaying(true)}
                    className="px-3.5 py-1.5 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-xs font-bold"
                  >
                    Reprendre
                  </button>
                </div>
              )}

            {/* Language Filter */}
            <div className="space-y-2.5">
              <span className="text-xs font-bold text-zinc-400 uppercase tracking-wider block">
                Choisir la langue
              </span>
              <div className="flex flex-wrap gap-2">
                <button
                  type="button"
                  onClick={() => setSelectedLang(null)}
                  className={`px-3.5 py-1.5 rounded-xl text-xs font-bold transition-all ${
                    selectedLang === null
                      ? 'bg-rose-600 text-white shadow'
                      : 'bg-[#08090C] border border-white/10 text-zinc-400 hover:text-white'
                  }`}
                >
                  Toutes ({episode.lecteurs.length})
                </button>
                {episode.languages.map(lang => (
                  <button
                    type="button"
                    key={lang}
                    onClick={() => setSelectedLang(lang)}
                    className={`px-3.5 py-1.5 rounded-xl text-xs font-bold transition-all ${
                      selectedLang === lang
                        ? 'bg-rose-600 text-white shadow'
                        : 'bg-[#08090C] border border-white/10 text-zinc-300 hover:text-white'
                    }`}
                  >
                    {lang}
                  </button>
                ))}
              </div>
            </div>

            {/* Sorted Sources List */}
            <div className="space-y-2.5">
              <span className="text-xs font-bold text-zinc-400 uppercase tracking-wider block">
                Choisir un lecteur vidéo
              </span>

              {filteredLecteurs.length === 0 ? (
                <div className="p-6 rounded-2xl bg-[#08090C]/60 border border-white/10 text-center text-sm text-zinc-400">
                  Aucune source disponible pour ce filtre.
                </div>
              ) : (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                  {filteredLecteurs.map(lecteur => {
                    const isActif = lecteur.statut === 'actif';
                    const isSelected = selectedLecteur?.id === lecteur.id;

                    return (
                      <button
                        type="button"
                        key={lecteur.id}
                        disabled={!isActif}
                        onClick={() => setSelectedLecteurId(lecteur.id)}
                        className={`text-left p-4 rounded-2xl border transition-all flex items-center justify-between gap-3 ${
                          !isActif
                            ? 'bg-[#08090C]/40 border-white/5 opacity-50 cursor-not-allowed'
                            : isSelected
                            ? 'bg-white/[0.06] border-rose-500 shadow-lg shadow-rose-600/10'
                            : 'bg-[#08090C]/70 border-white/10 hover:border-white/20'
                        }`}
                      >
                        <div className="space-y-1">
                          <div className="flex items-center gap-2">
                            <Tv className={`w-4 h-4 ${isActif ? 'text-rose-500' : 'text-zinc-600'}`} />
                            <span className="font-bold text-white text-sm">
                              {lecteur.nom_serveur}
                            </span>
                            <span className="text-[11px] font-bold bg-[#11131B] border border-white/10 text-zinc-200 px-2 py-0.5 rounded-md">
                              {lecteur.langue}
                            </span>
                          </div>
                          <div className="flex items-center gap-2 text-xs">
                            {isActif ? (
                              <span className="text-emerald-400 font-medium">
                                Disponible · {lecteur.qualite}
                              </span>
                            ) : (
                              <span className="text-rose-400 flex items-center gap-1">
                                <AlertCircle className="w-3 h-3" /> Indisponible
                              </span>
                            )}
                          </div>
                        </div>

                        <div
                          className={`w-5 h-5 rounded-full border-2 flex items-center justify-center shrink-0 ${
                            isSelected && isActif
                              ? 'border-rose-500 bg-rose-600'
                              : 'border-zinc-700'
                          }`}
                        >
                          {isSelected && isActif && (
                            <span className="w-2 h-2 rounded-full bg-white" />
                          )}
                        </div>
                      </button>
                    );
                  })}
                </div>
              )}
            </div>

            {/* Primary Actions */}
            <div className="pt-2 space-y-3 border-t border-white/10">
              <div className="flex flex-col sm:flex-row gap-3">
                <button
                  type="button"
                  disabled={!selectedLecteur || selectedLecteur.statut !== 'actif'}
                  onClick={() => setIsPlaying(true)}
                  className="flex-1 bg-rose-600 hover:bg-rose-500 disabled:bg-zinc-800 disabled:text-zinc-500 text-white py-3.5 px-6 rounded-2xl font-bold flex items-center justify-center gap-2 shadow-lg shadow-rose-600/25 transition-all"
                >
                  <Play className="w-5 h-5 fill-current" />
                  <span>Lire en streaming</span>
                </button>

                <button
                  type="button"
                  disabled={isDownloaded || isQueuedOrActive || !selectedLecteur || selectedLecteur.statut !== 'actif'}
                  onClick={() => selectedLecteur && setPendingDownloadLecteur(selectedLecteur)}
                  className={`flex-1 py-3.5 px-6 rounded-2xl font-bold flex items-center justify-center gap-2 transition-all border ${
                    isDownloaded
                      ? 'bg-emerald-950/70 border-emerald-800 text-emerald-400 cursor-default'
                      : isQueuedOrActive
                      ? 'bg-amber-950/60 border-amber-800 text-amber-300 cursor-default'
                      : 'bg-zinc-800 hover:bg-zinc-700 border-zinc-700 text-white'
                  }`}
                >
                  {isDownloaded ? (
                    <>
                      <CheckCircle2 className="w-5 h-5" />
                      <span>Prêt hors-ligne</span>
                    </>
                  ) : isQueuedOrActive ? (
                    <>
                      <Loader2 className="w-5 h-5 animate-spin" />
                      <span>
                        {downloadItem?.status === 'queued'
                          ? 'En file d’attente'
                          : `Téléchargement ${downloadItem?.progress ?? 0}%`}
                      </span>
                    </>
                  ) : (
                    <>
                      <Download className="w-5 h-5" />
                      <span>Télécharger</span>
                    </>
                  )}
                </button>
              </div>

              {seasonEpisodes.length > 1 && (
                <button
                  type="button"
                  onClick={() => setShowBatchQualityModal(true)}
                  className="w-full py-2.5 px-4 rounded-xl bg-zinc-950 border border-zinc-800 hover:border-zinc-700 text-zinc-300 hover:text-white text-xs font-semibold flex items-center justify-center gap-2 transition-all cursor-pointer"
                >
                  <Layers className="w-4 h-4 text-rose-500" />
                  <span>
                    Télécharger des épisodes / la saison {episode.saison} ({seasonEpisodes.length})
                    {selectedLang ? ` · ${selectedLang}` : ''}
                  </span>
                </button>
              )}
            </div>

          </div>
        ) : (
          <div ref={playerContainerRef} className="flex flex-col bg-black">
            {failoverNotice && (
              <div
                role="status"
                className="px-5 py-2 bg-amber-950/80 border-b border-amber-800/60 text-amber-200 text-xs font-medium flex items-center justify-between"
              >
                <span>{failoverNotice}</span>
              </div>
            )}

            {resumeBannerPos !== null && !isPreparing && !isEmbedMode && (
              <div className="px-5 py-1.5 bg-zinc-900/90 border-b border-zinc-800 text-zinc-300 text-xs flex items-center justify-between">
                <span>
                  Reprise automatique à <strong>{formatPlaybackTime(resumeBannerPos)}</strong>
                </span>
                <button
                  type="button"
                  onClick={() => {
                    if (videoRef.current) videoRef.current.currentTime = 0;
                    setResumeBannerPos(null);
                  }}
                  className="text-red-400 hover:text-red-300 font-semibold"
                >
                  Recommencer au début
                </button>
              </div>
            )}

            <div
              {...swipeHandlers}
              className="relative aspect-video w-full bg-black flex items-center justify-center overflow-hidden touch-pan-y select-none"
            >
              {playbackError ? (
                <div className="flex flex-col items-center justify-center p-6 text-center space-y-3">
                  <AlertCircle className="w-10 h-10 text-rose-500" />
                  <p className="text-white font-bold text-base">{playbackError}</p>
                  <button
                    type="button"
                    onClick={() => setIsPlaying(false)}
                    className="px-4 py-2 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-white text-xs font-semibold"
                  >
                    Choisir un autre lecteur
                  </button>
                </div>
              ) : isPreparing ? (
                <div className="flex flex-col items-center justify-center p-6 text-center space-y-3">
                  <Loader2 className="w-12 h-12 text-red-600 animate-spin" />
                  <p className="text-white font-bold text-base">{preparationStatus}</p>
                  <p className="text-xs text-zinc-400">
                    {selectedLecteur?.langue} • {selectedLecteur?.qualite}
                  </p>
                </div>
              ) : isEmbedMode ? (
                <iframe
                  src={activeStreamUrl}
                  title={episode.episode_title}
                  allowFullScreen
                  allow="autoplay; fullscreen; picture-in-picture"
                  className="w-full h-full border-0 bg-black"
                />
              ) : (
                <>
                  <video
                    ref={videoRef}
                    controls
                    autoPlay
                    playsInline
                    onTimeUpdate={handleTimeUpdate}
                    className="w-full h-full object-contain bg-black"
                    poster={work.backdrop_url || undefined}
                  />
                  <SwipeSeekHud preview={swipePreview} />
                </>
              )}
            </div>

            <div className="px-5 py-3.5 bg-zinc-950 border-t border-zinc-800 flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2">
                {!isEmbedMode && (
                  <>
                    <button
                      type="button"
                      onClick={handleCycleSpeed}
                      aria-label="Changer la vitesse de lecture"
                      className="px-3 py-1.5 rounded-xl bg-zinc-900 border border-zinc-800 hover:border-zinc-700 text-zinc-200 text-xs font-bold flex items-center gap-1.5"
                    >
                      <Gauge className="w-3.5 h-3.5 text-red-500" />
                      <span>{playbackSpeed}x</span>
                    </button>

                    <div className="flex items-center gap-1 bg-zinc-900 border border-zinc-800 rounded-xl p-1">
                      <SlidersHorizontal className="w-3.5 h-3.5 text-zinc-400 ml-1.5 mr-1" />
                      {QUALITY_OPTIONS.map(q => (
                        <button
                          type="button"
                          key={q}
                          onClick={() => handleQualityChange(q)}
                          className={`px-2 py-0.5 rounded-lg text-[11px] font-bold transition-all ${
                            selectedQuality === q
                              ? 'bg-red-600 text-white'
                              : 'text-zinc-400 hover:text-white'
                          }`}
                        >
                          {q}
                        </button>
                      ))}
                    </div>
                  </>
                )}

                <button
                  type="button"
                  onClick={handleToggleFullscreen}
                  aria-label={isFullscreen ? 'Quitter le plein écran' : 'Plein écran'}
                  className="px-3 py-1.5 rounded-xl bg-zinc-900 border border-zinc-800 hover:border-zinc-700 text-zinc-200 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
                >
                  {isFullscreen ? <Minimize className="w-3.5 h-3.5" /> : <Maximize className="w-3.5 h-3.5" />}
                  <span className="hidden sm:inline">Plein écran</span>
                </button>

                <button
                  type="button"
                  onClick={() => void handleToggleOrientation()}
                  aria-label={isLandscapeMode ? 'Passer en mode portrait' : 'Passer en mode paysage'}
                  className="px-3 py-1.5 rounded-xl bg-zinc-900 border border-zinc-800 hover:border-zinc-700 text-zinc-200 text-xs font-semibold flex items-center gap-1.5 cursor-pointer"
                >
                  <Smartphone
                    className={`w-3.5 h-3.5 text-rose-400 transition-transform ${
                      isLandscapeMode ? '' : 'rotate-90'
                    }`}
                  />
                  <span>{isLandscapeMode ? 'Portrait' : 'Paysage'}</span>
                </button>
              </div>

              <div className="flex items-center gap-2">
                <button
                  type="button"
                  disabled={isDownloaded || isQueuedOrActive || !selectedLecteur}
                  onClick={() => selectedLecteur && setPendingDownloadLecteur(selectedLecteur)}
                  className={`px-3.5 py-1.5 rounded-xl text-xs font-bold flex items-center gap-1.5 border ${
                    isDownloaded
                      ? 'bg-emerald-950/80 text-emerald-400 border-emerald-800'
                      : 'bg-zinc-900 hover:bg-zinc-800 text-white border-zinc-800'
                  }`}
                >
                  {isDownloaded ? <CheckCircle2 className="w-3.5 h-3.5" /> : <Download className="w-3.5 h-3.5" />}
                  <span>{isDownloaded ? 'Hors-ligne' : isQueuedOrActive ? `${downloadItem?.progress ?? 0}%` : 'Télécharger'}</span>
                </button>

                {nextEpisode && (
                  <button
                    type="button"
                    onClick={() => onSelectEpisode(nextEpisode, true)}
                    className="px-4 py-1.5 rounded-xl bg-red-600 hover:bg-red-500 text-white text-xs font-bold flex items-center gap-1.5 shadow"
                  >
                    <span>Épisode suivant</span>
                    <SkipForward className="w-3.5 h-3.5" />
                  </button>
                )}
              </div>
            </div>
          </div>
        )}

      </div>

      {pendingDownloadLecteur && (
        <DownloadQualityModal
          title="Télécharger l’épisode"
          subtitle={`${work.titre_serie} • S${episode.saison} Ép.${episode.episode}`}
          availableLanguages={getEpisodeAvailableDownloadLanguages(episode)}
          initialLanguage={
            normalizeDownloadLanguage(pendingDownloadLecteur.langue) ||
            normalizeDownloadLanguage(selectedLang) ||
            getEpisodeAvailableDownloadLanguages(episode)[0] ||
            'VF'
          }
          episode={episode}
          preferredLecteurId={pendingDownloadLecteur.id}
          initialQualities={episodeDetectedQualities.qualities}
          onHydrateEpisodeLecteurs={
            onHydrateEpisodeLecteurs ? ep => onHydrateEpisodeLecteurs(work.id, ep) : undefined
          }
          onClose={() => setPendingDownloadLecteur(null)}
          onConfirm={(quality, chosenLang) => {
            const current = pendingDownloadLecteur;
            setPendingDownloadLecteur(null);
            const matchedLecteur =
              (lecteurMatchesDownloadLanguage(current.langue, chosenLang)
                ? current
                : null) ||
              episode.lecteurs.find(
                l => l.statut === 'actif' && lecteurMatchesDownloadLanguage(l.langue, chosenLang)
              ) ||
              episode.lecteurs.find(l => lecteurMatchesDownloadLanguage(l.langue, chosenLang)) ||
              current;
            onDownloadEpisode(episode, matchedLecteur, quality, chosenLang);
          }}
        />
      )}

      {showBatchQualityModal && (
        <DownloadSelectionModal
          work={work}
          season={episode.saison}
          episodes={seasonEpisodes}
          downloadedKeys={downloadedKeys}
          downloadedLanguageMap={downloadedLanguageMap}
          initialLanguage={normalizeDownloadLanguage(selectedLang)}
          onHydrateEpisodeLecteurs={
            onHydrateEpisodeLecteurs ? ep => onHydrateEpisodeLecteurs(work.id, ep) : undefined
          }
          onClose={() => setShowBatchQualityModal(false)}
          onConfirm={(chosenEpisodes, langFilter, quality) => {
            setShowBatchQualityModal(false);
            onDownloadSeasonBatch(work, episode.saison, chosenEpisodes, langFilter, quality);
          }}
        />
      )}
      {showReportModal && (
        <ReportModal
          workId={work.id}
          workTitle={work.titre_serie}
          episodeLabel={`S${episode.saison} Ép. ${episode.episode}`}
          onClose={() => setShowReportModal(false)}
          onSubmitted={() => {
            setShowReportModal(false);
            onNotify?.('Signalement envoyé. Vous recevrez une notification dès qu’il sera réglé.');
          }}
        />
      )}
    </div>
  );
};
