import React, { useEffect, useMemo, useRef, useState } from 'react';
import Hls from 'hls.js';
import {
  GroupedWork,
  GroupedEpisode,
  DownloadLanguage,
  DownloadQuality,
  EpisodeQualityState,
  LanguageCode,
  MergedLecteur,
  PlaybackProgress
} from '../types';
import { DownloadQualityModal } from './DownloadQualityModal';
import { DownloadSelectionModal } from './DownloadSelectionModal';
import {
  getEpisodeAvailableDownloadLanguages,
  probeEpisodesQualitiesPool
} from '../utils/streamExtractor';
import {
  pickInitialLecteur,
  pickNextLecteur,
  shouldOfferResume
} from '../utils/streamAndQueueLogic';
import { isDirectMediaUrl } from '../services/supabaseService';
import {
  X,
  Play,
  Download,
  CheckCircle2,
  Layers,
  Loader2,
  Flag,
  Heart,
  Maximize2,
  RotateCw,
  AlertCircle
} from 'lucide-react';
import { ReportModal } from './ReportModal';
import { WorkCommentsSection } from './WorkCommentsSection';
import { SwipeSeekHud, useVideoSwipeSeek } from './VideoSwipeOverlay';

interface DetailModalProps {
  work: GroupedWork;
  isFavorite?: boolean;
  onToggleFavorite?: (work: GroupedWork) => void;
  onClose: () => void;
  onSelectEpisode: (episode: GroupedEpisode, seasonEpisodes: GroupedEpisode[]) => void;
  onExpandEpisodeFullscreen?: (
    episode: GroupedEpisode,
    seasonEpisodes: GroupedEpisode[],
    initialLecteurId?: string
  ) => void;
  onLoadSeasonLecteurs?: (work: GroupedWork, season: number, seasonEpisodes: GroupedEpisode[]) => void;
  onHydrateEpisodeLecteurs?: (workId: string, episode: GroupedEpisode) => Promise<GroupedEpisode>;
  onDownloadSeasonBatch: (
    work: GroupedWork,
    season: number,
    episodes: GroupedEpisode[],
    languageFilter: DownloadLanguage,
    quality?: DownloadQuality
  ) => void;
  downloadedKeys: string[];
  downloadedLanguageMap?: Record<string, LanguageCode | undefined>;
  savedProgressMap?: Record<string, PlaybackProgress>;
  onSaveProgress?: (episodeKey: string, positionSec: number, durationSec: number) => void;
  onNotify?: (msg: string) => void;
  commentsEnabled?: boolean;
}

const EPISODES_PER_PAGE = 50;

export const DetailModal: React.FC<DetailModalProps> = ({
  work,
  isFavorite = false,
  onToggleFavorite,
  onClose,
  onSelectEpisode,
  onExpandEpisodeFullscreen,
  onLoadSeasonLecteurs,
  onHydrateEpisodeLecteurs,
  onDownloadSeasonBatch,
  downloadedKeys,
  downloadedLanguageMap,
  savedProgressMap,
  onSaveProgress,
  onNotify,
  commentsEnabled = true
}) => {
  const [selectedSeason, setSelectedSeason] = useState<number>(work.seasons[0] || 1);
  const [episodePage, setEpisodePage] = useState<number>(0);
  const [showSelectionModal, setShowSelectionModal] = useState(false);
  const [quickDownloadEpisode, setQuickDownloadEpisode] = useState<GroupedEpisode | null>(null);
  const [episodeQualityMap, setEpisodeQualityMap] = useState<Record<string, EpisodeQualityState>>({});
  const [showReportModal, setShowReportModal] = useState(false);

  // Lecteur vidéo intégré à la place des affiches
  const [inlineEpisodeKey, setInlineEpisodeKey] = useState<string | null>(null);
  const [inlineLecteurId, setInlineLecteurId] = useState<string>('');
  const [inlineHydrating, setInlineHydrating] = useState(false);
  const [inlineStreamUrl, setInlineStreamUrl] = useState<string>('');
  const [inlineIsEmbed, setInlineIsEmbed] = useState(false);
  const [inlineError, setInlineError] = useState<string | null>(null);
  const [inlineReloadNonce, setInlineReloadNonce] = useState(0);

  const heroContainerRef = useRef<HTMLDivElement>(null);
  const inlineVideoRef = useRef<HTMLVideoElement>(null);
  const inlineHlsRef = useRef<Hls | null>(null);
  const inlineLastSavedRef = useRef<number>(0);
  const inlinePlayRequestRef = useRef<number>(0);

  const inlineEpisode = useMemo(
    () => (inlineEpisodeKey ? work.episodes.find(e => e.key === inlineEpisodeKey) || null : null),
    [inlineEpisodeKey, work.episodes]
  );

  const { swipePreview: inlineSwipePreview, swipeHandlers: inlineSwipeHandlers } =
    useVideoSwipeSeek({
      videoRef: inlineVideoRef,
      enabled: Boolean(inlineEpisode && !inlineHydrating && !inlineIsEmbed && !inlineError && inlineStreamUrl),
      onSeekCommitted: (targetSec, durationSec) => {
        if (inlineEpisode && onSaveProgress) {
          onSaveProgress(inlineEpisode.key, targetSec, durationSec);
        }
      }
    });

  const inlineActiveServers = useMemo(
    () =>
      inlineEpisode
        ? inlineEpisode.lecteurs.filter(
            l => l.statut === 'actif' && l.url_iframe.trim().length > 0
          )
        : [],
    [inlineEpisode]
  );

  const inlineCurrentLecteur: MergedLecteur | null = useMemo(() => {
    if (!inlineEpisode) return null;
    return (
      inlineEpisode.lecteurs.find(l => l.id === inlineLecteurId) ||
      pickInitialLecteur(inlineEpisode)
    );
  }, [inlineEpisode, inlineLecteurId]);

  const stopInlinePlayer = () => {
    inlinePlayRequestRef.current += 1;
    if (inlineHlsRef.current) {
      inlineHlsRef.current.destroy();
      inlineHlsRef.current = null;
    }
    setInlineEpisodeKey(null);
    setInlineLecteurId('');
    setInlineHydrating(false);
    setInlineStreamUrl('');
    setInlineIsEmbed(false);
    setInlineError(null);
  };

  const startInlineEpisode = async (ep: GroupedEpisode, preferredLecteurId?: string) => {
    const reqId = ++inlinePlayRequestRef.current;
    setInlineEpisodeKey(ep.key);
    setInlineError(null);
    setInlineStreamUrl('');
    setInlineIsEmbed(false);
    heroContainerRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });

    let resolvedEp = ep;
    if (!ep.lecteursLoaded && ep.sourceFilmIds.length > 0 && onHydrateEpisodeLecteurs) {
      setInlineHydrating(true);
      try {
        resolvedEp = await onHydrateEpisodeLecteurs(work.id, ep);
      } catch {
        // Conserver l'épisode actuel si l'hydratation échoue
      }
      if (inlinePlayRequestRef.current !== reqId) return;
      setInlineHydrating(false);
    }

    const picked =
      (preferredLecteurId
        ? resolvedEp.lecteurs.find(l => l.id === preferredLecteurId)
        : null) || pickInitialLecteur(resolvedEp);

    setInlineLecteurId(picked?.id || '');
    if (!picked || !picked.url_iframe.trim()) {
      setInlineError('Aucune source vidéo disponible pour cet épisode.');
    }
  };

  useEffect(() => {
    setSelectedSeason(work.seasons[0] || 1);
    setEpisodePage(0);
    setEpisodeQualityMap({});
    setQuickDownloadEpisode(null);
    stopInlinePlayer();
  }, [work.id, work.seasons]);

  useEffect(() => {
    setEpisodePage(0);
  }, [selectedSeason]);

  useEffect(() => {
    if (!inlineEpisode || inlineHydrating) {
      if (inlineHlsRef.current) {
        inlineHlsRef.current.destroy();
        inlineHlsRef.current = null;
      }
      return;
    }

    const chosen =
      inlineEpisode.lecteurs.find(l => l.id === inlineLecteurId) ||
      pickInitialLecteur(inlineEpisode);
    if (!chosen || !chosen.url_iframe.trim()) {
      setInlineStreamUrl('');
      setInlineError('Aucune source vidéo disponible pour cet épisode.');
      return;
    }

    if (chosen.id !== inlineLecteurId) {
      setInlineLecteurId(chosen.id);
    }

    const url = chosen.url_iframe.trim();
    setInlineError(null);
    setInlineIsEmbed(!isDirectMediaUrl(url));
    setInlineStreamUrl(url);
  }, [inlineEpisode?.key, inlineEpisode?.lecteurs, inlineLecteurId, inlineHydrating, inlineReloadNonce]);

  useEffect(() => {
    if (!inlineEpisode || inlineHydrating || inlineIsEmbed || !inlineStreamUrl || !inlineVideoRef.current) {
      return;
    }
    const video = inlineVideoRef.current;
    const saved = savedProgressMap?.[inlineEpisode.key];

    const applySavedPosition = () => {
      if (
        saved &&
        shouldOfferResume(saved.positionSec, video.duration || saved.durationSec)
      ) {
        video.currentTime = saved.positionSec;
      }
    };

    const handleFailure = () => {
      setInlineError(
        `Le lecteur ${inlineCurrentLecteur?.nom_serveur || ''} ne répond pas. Essayez un autre lecteur ci-dessous.`
      );
    };

    if (inlineStreamUrl.toLowerCase().includes('.m3u8')) {
      if (Hls.isSupported()) {
        if (inlineHlsRef.current) {
          inlineHlsRef.current.destroy();
        }
        const hls = new Hls();
        hls.loadSource(inlineStreamUrl);
        hls.attachMedia(video);
        inlineHlsRef.current = hls;
        hls.on(Hls.Events.MANIFEST_PARSED, () => {
          applySavedPosition();
          video.play().catch(() => {});
        });
        hls.on(Hls.Events.ERROR, (_evt, data) => {
          if (data.fatal) {
            hls.destroy();
            handleFailure();
          }
        });
      } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
        video.src = inlineStreamUrl;
        video.addEventListener(
          'loadedmetadata',
          () => {
            applySavedPosition();
            video.play().catch(() => {});
          },
          { once: true }
        );
        video.addEventListener('error', handleFailure, { once: true });
      }
    } else {
      video.src = inlineStreamUrl;
      video.addEventListener(
        'loadedmetadata',
        () => {
          applySavedPosition();
          video.play().catch(() => {});
        },
        { once: true }
      );
      video.addEventListener('error', handleFailure, { once: true });
    }

    return () => {
      if (inlineHlsRef.current) {
        inlineHlsRef.current.destroy();
        inlineHlsRef.current = null;
      }
    };
  }, [inlineEpisode?.key, inlineHydrating, inlineIsEmbed, inlineStreamUrl, inlineReloadNonce]);

  useEffect(() => {
    const handleKey = (e: KeyboardEvent) => {
      if (
        e.key === 'Escape' &&
        !showSelectionModal &&
        !quickDownloadEpisode &&
        !showReportModal
      ) {
        if (inlineEpisodeKey) {
          stopInlinePlayer();
        } else {
          onClose();
        }
      }
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [onClose, quickDownloadEpisode, showReportModal, showSelectionModal, inlineEpisodeKey]);

  const seasonEpisodes = work.episodes.filter(ep => ep.saison === selectedSeason);
  const totalEpisodePages = Math.max(1, Math.ceil(seasonEpisodes.length / EPISODES_PER_PAGE));
  const safePage = Math.min(episodePage, totalEpisodePages - 1);
  const visibleEpisodes = seasonEpisodes.slice(
    safePage * EPISODES_PER_PAGE,
    (safePage + 1) * EPISODES_PER_PAGE
  );

  useEffect(() => {
    if (!onLoadSeasonLecteurs || visibleEpisodes.length === 0) return;
    const unloaded = visibleEpisodes.filter(ep => !ep.lecteursLoaded && ep.sourceFilmIds.length > 0);
    if (unloaded.length > 0) {
      onLoadSeasonLecteurs(work, selectedSeason, unloaded);
    }
  }, [work.id, selectedSeason, safePage, visibleEpisodes.length]);

  useEffect(() => {
    if (visibleEpisodes.length === 0) return;
    const controller = new AbortController();
    const toProbe = visibleEpisodes.filter(ep => {
      const existing = episodeQualityMap[ep.key];
      const hasSources = ep.lecteurs.length > 0 || ep.sourceFilmIds.length > 0;
      return hasSources && (!existing || existing.status === 'idle');
    });

    if (toProbe.length > 0) {
      void probeEpisodesQualitiesPool(toProbe, {
        concurrency: 4,
        signal: controller.signal,
        hydrateLecteurs: onHydrateEpisodeLecteurs
          ? ep => onHydrateEpisodeLecteurs(work.id, ep)
          : undefined,
        onEpisodeUpdate: (epKey, state) => {
          setEpisodeQualityMap(prev => ({ ...prev, [epKey]: state }));
        }
      });
    }

    return () => controller.abort();
  }, [work.id, selectedSeason, safePage, visibleEpisodes.map(e => `${e.key}:${e.lecteurs.length}`).join(',')]);

  const allSeasonDownloaded =
    seasonEpisodes.length > 0 && seasonEpisodes.every(ep => downloadedKeys.includes(ep.key));
  const monogram = work.titre_serie.trim().slice(0, 2).toUpperCase() || 'AN';

  const metaParts = [
    work.rating > 0 ? `★ ${work.rating}` : null,
    work.release_year > 1900 ? String(work.release_year) : null,
    work.duration || null,
    work.genres.length > 0 ? work.genres.slice(0, 3).join(' · ') : null
  ].filter(Boolean);

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={`Détails de ${work.titre_serie}`}
      className="fixed inset-0 z-50 flex items-center justify-center p-3 md:p-6 bg-black/80 backdrop-blur-md overflow-y-auto"
    >
      <div className="relative w-full max-w-4xl bg-[var(--as-surface-muted)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl overflow-hidden shadow-2xl my-auto flex flex-col max-h-[90vh]">
        {!inlineEpisode && (
          <div className="absolute top-4 right-4 z-30 flex items-center gap-2">
            {onToggleFavorite && (
              <button
                type="button"
                onClick={() => onToggleFavorite(work)}
                aria-label={
                  isFavorite
                    ? `Retirer ${work.titre_serie} des favoris`
                    : `Ajouter ${work.titre_serie} aux favoris`
                }
                className="w-11 h-11 rounded-full bg-black/60 border border-white/15 text-white flex items-center justify-center hover:bg-black/80 transition-colors cursor-pointer"
              >
                <Heart
                  className={`w-5 h-5 ${
                    isFavorite ? 'fill-[#DC2626] text-[#DC2626]' : 'text-white'
                  }`}
                />
              </button>
            )}
            <button
              type="button"
              onClick={onClose}
              aria-label="Fermer les détails"
              className="w-11 h-11 rounded-full bg-black/60 border border-white/15 text-white flex items-center justify-center hover:bg-black/80 transition-colors cursor-pointer"
            >
              <X className="w-5 h-5" />
            </button>
          </div>
        )}

        {/* Header Backdrop OU Lecteur vidéo intégré à la place des affiches */}
        <div ref={heroContainerRef} className="shrink-0">
          {inlineEpisode ? (
            <div
              data-testid="inline-hero-player"
              className="w-full bg-black border-b border-white/15"
            >
              {/* Barre supérieure du lecteur intégré */}
              <div className="flex items-center justify-between gap-3 px-4 py-2.5 bg-zinc-950 border-b border-white/10">
                <div className="min-w-0">
                  <p className="text-xs font-bold text-white truncate">
                    {inlineEpisode.code_episode || `Ép. ${inlineEpisode.episode}`} ·{' '}
                    {inlineEpisode.episode_title}
                  </p>
                  <p className="text-[11px] font-semibold text-[var(--as-gold)] truncate">
                    {inlineCurrentLecteur
                      ? `${inlineCurrentLecteur.nom_serveur} · ${inlineCurrentLecteur.langue}`
                      : work.titre_serie}
                  </p>
                </div>

                <div className="flex items-center gap-2 shrink-0">
                  {inlineIsEmbed && !inlineHydrating && (
                    <button
                      type="button"
                      onClick={() => setInlineReloadNonce(n => n + 1)}
                      aria-label="Recharger ce lecteur"
                      title="Recharger ce lecteur"
                      className="h-9 px-2.5 rounded-lg bg-zinc-900 border border-white/15 text-zinc-200 hover:text-white flex items-center justify-center transition-colors cursor-pointer"
                    >
                      <RotateCw className="w-4 h-4" />
                    </button>
                  )}

                  <button
                    type="button"
                    onClick={() => {
                      const target = inlineEpisode;
                      const currentLecteurId = inlineCurrentLecteur?.id;
                      stopInlinePlayer();
                      if (onExpandEpisodeFullscreen) {
                        onExpandEpisodeFullscreen(target, seasonEpisodes, currentLecteurId);
                      } else {
                        onSelectEpisode(target, seasonEpisodes);
                      }
                    }}
                    className="h-9 px-3 rounded-lg bg-zinc-900 border border-white/15 text-zinc-100 hover:bg-zinc-800 text-xs font-semibold flex items-center gap-1.5 transition-colors cursor-pointer"
                  >
                    <Maximize2 className="w-3.5 h-3.5" />
                    <span className="hidden sm:inline">Plein écran</span>
                  </button>

                  <button
                    type="button"
                    onClick={stopInlinePlayer}
                    aria-label="Fermer la lecture vidéo"
                    title="Revenir à l'affiche"
                    className="w-9 h-9 rounded-lg bg-zinc-900 border border-white/15 text-zinc-200 hover:text-white flex items-center justify-center transition-colors cursor-pointer"
                  >
                    <X className="w-4 h-4" />
                  </button>
                </div>
              </div>

              {/* Fenêtre vidéo 16:9 */}
              <div
                {...inlineSwipeHandlers}
                className="relative aspect-video max-h-[320px] md:max-h-[360px] w-full bg-black flex items-center justify-center overflow-hidden touch-pan-y select-none"
              >
                {inlineHydrating ? (
                  <div className="flex flex-col items-center justify-center gap-2.5 p-4 text-center">
                    <Loader2 className="w-9 h-9 text-[var(--as-accent)] animate-spin" />
                    <p className="text-xs sm:text-sm font-semibold text-white">
                      Ouverture du 1er lecteur disponible…
                    </p>
                  </div>
                ) : inlineError ? (
                  <div className="flex flex-col items-center justify-center gap-3 p-5 text-center">
                    <AlertCircle className="w-8 h-8 text-rose-400" />
                    <p className="text-xs sm:text-sm font-semibold text-rose-200 max-w-md">
                      {inlineError}
                    </p>
                    {inlineActiveServers.length > 1 && (
                      <button
                        type="button"
                        onClick={() => {
                          const next = pickNextLecteur(inlineEpisode, inlineCurrentLecteur?.id);
                          if (next) setInlineLecteurId(next.id);
                        }}
                        className="px-4 py-2 rounded-lg bg-[var(--as-accent)] text-[var(--as-accent-text)] text-xs font-bold cursor-pointer"
                      >
                        Essayer le lecteur suivant
                      </button>
                    )}
                  </div>
                ) : inlineIsEmbed && inlineStreamUrl ? (
                  <iframe
                    key={`${inlineEpisode.key}-${inlineCurrentLecteur?.id}-${inlineReloadNonce}`}
                    src={inlineStreamUrl}
                    title={`${inlineEpisode.episode_title} - ${inlineCurrentLecteur?.nom_serveur || 'Lecteur'}`}
                    allowFullScreen
                    allow="autoplay; fullscreen; picture-in-picture"
                    className="w-full h-full border-0 bg-black"
                  />
                ) : inlineStreamUrl ? (
                  <>
                    <video
                      ref={inlineVideoRef}
                      controls
                      autoPlay
                      playsInline
                      onTimeUpdate={() => {
                        const v = inlineVideoRef.current;
                        if (!v || !v.duration || Number.isNaN(v.duration) || !onSaveProgress) return;
                        const now = Date.now();
                        if (now - inlineLastSavedRef.current >= 2000) {
                          inlineLastSavedRef.current = now;
                          onSaveProgress(inlineEpisode.key, v.currentTime, v.duration);
                        }
                      }}
                      className="w-full h-full object-contain bg-black"
                      poster={work.backdrop_url || undefined}
                    />
                    <SwipeSeekHud preview={inlineSwipePreview} />
                  </>
                ) : null}
              </div>

              {/* Barre de changement de lecteur si le 1er ne fonctionne pas */}
              {inlineActiveServers.length > 0 && (
                <div className="bg-[var(--as-surface)] px-4 py-2.5 space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[11px] font-semibold text-[var(--as-surface-text)]/75">
                      Changer de lecteur si ça ne marche pas :
                    </span>
                    {inlineActiveServers.length > 1 && !inlineHydrating && (
                      <button
                        type="button"
                        onClick={() => {
                          const next = pickNextLecteur(inlineEpisode, inlineCurrentLecteur?.id);
                          if (next) {
                            setInlineLecteurId(next.id);
                          }
                        }}
                        className="text-[11px] font-bold text-[var(--as-gold)] hover:underline cursor-pointer shrink-0"
                      >
                        Lecteur suivant →
                      </button>
                    )}
                  </div>

                  <div className="flex items-center gap-2 overflow-x-auto pb-0.5">
                    {inlineActiveServers.map((srv, idx) => {
                      const isActive = inlineCurrentLecteur?.id === srv.id;
                      return (
                        <button
                          key={srv.id}
                          type="button"
                          onClick={() => {
                            setInlineError(null);
                            setInlineLecteurId(srv.id);
                          }}
                          className={`px-3 py-1.5 rounded-lg text-xs font-semibold whitespace-nowrap shrink-0 flex items-center gap-1.5 border transition-colors cursor-pointer ${
                            isActive
                              ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] border-transparent'
                              : 'bg-[var(--as-surface-muted)] text-[var(--as-surface-text)]/85 hover:text-[var(--as-surface-text)] border-white/15'
                          }`}
                        >
                          {isActive && <Play className="w-3 h-3 fill-current" />}
                          <span>
                            {idx + 1}. {srv.nom_serveur} · {srv.langue}
                          </span>
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}
            </div>
          ) : (
            <div className="relative h-64 md:h-72 w-full overflow-hidden bg-[var(--as-backdrop-fade)]">
              {work.backdrop_url ? (
                <img
                  src={work.backdrop_url}
                  alt={work.titre_serie}
                  referrerPolicy="no-referrer"
                  className="w-full h-full object-cover object-center opacity-75"
                />
              ) : (
                <div
                  className="w-full h-full"
                  style={{
                    background:
                      'linear-gradient(135deg, var(--as-bg) 0%, var(--as-surface) 55%, var(--as-accent) 100%)'
                  }}
                />
              )}
              <div
                className="absolute inset-0"
                style={{
                  background:
                    'linear-gradient(to top, var(--as-surface-muted) 0%, color-mix(in srgb, var(--as-surface-muted) 50%, transparent) 55%, transparent 100%)'
                }}
              />
              <div
                className="absolute inset-0"
                style={{
                  background:
                    'linear-gradient(to right, color-mix(in srgb, var(--as-surface-muted) 90%, transparent) 0%, transparent 65%)'
                }}
              />

              <div className="absolute bottom-6 left-6 right-6 flex items-end gap-5">
                {work.poster_url ? (
                  <img
                    src={work.poster_url}
                    alt={work.titre_serie}
                    referrerPolicy="no-referrer"
                    className="w-24 md:w-28 aspect-[2/3] object-cover rounded-2xl border border-white/15 shadow-2xl hidden sm:block shrink-0"
                  />
                ) : (
                  <div className="w-24 md:w-28 aspect-[2/3] rounded-2xl border border-white/15 bg-[var(--as-surface)] hidden sm:flex items-center justify-center shrink-0">
                    <span className="font-display text-2xl font-black text-[var(--as-surface-text)]/50">
                      {monogram}
                    </span>
                  </div>
                )}

                <div className="space-y-1.5 min-w-0">
                  <p className="text-xs font-semibold text-[var(--as-gold)] tracking-wide">
                    Animé
                  </p>
                  <h2 className="font-display text-2xl md:text-3xl font-extrabold text-[var(--as-surface-text)] tracking-tight text-balance">
                    {work.titre_serie}
                  </h2>
                  {metaParts.length > 0 && (
                    <p className="text-xs sm:text-sm text-zinc-300 tabular-nums">
                      {metaParts.join(' · ')}
                    </p>
                  )}
                </div>
              </div>
            </div>
          )}
        </div>

        {/* Content Body */}
        <div className="p-6 md:p-8 space-y-6 overflow-y-auto flex-1">
          {work.synopsis && (
            <div className="space-y-1.5">
              <h3 className="text-xs font-semibold text-zinc-400 tracking-wide">Synopsis</h3>
              <p className="text-zinc-200 text-sm leading-relaxed">{work.synopsis}</p>
            </div>
          )}

          {/* Season Selector & Episode Range Download */}
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <h3 className="font-display text-sm font-semibold text-[var(--as-surface-text)]/90 flex items-center gap-2">
                <Layers className="w-4 h-4 text-[var(--as-gold)]" />
                <span className="tabular-nums">
                  Saison {selectedSeason} · {seasonEpisodes.length}{' '}
                  {seasonEpisodes.length > 1 ? 'épisodes' : 'épisode'}
                </span>
              </h3>

              <div className="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  onClick={() => setShowReportModal(true)}
                  className="px-3.5 py-2 rounded-full text-xs font-semibold flex items-center gap-1.5 bg-[var(--as-surface)] hover:bg-[var(--as-pill-hover)] text-[var(--as-surface-text)]/90 hover:text-[var(--as-surface-text)] border border-white/15 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                >
                  <Flag className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                  <span>Signaler</span>
                </button>

                {seasonEpisodes.length >= 1 && (
                  <button
                    type="button"
                    onClick={() => setShowSelectionModal(true)}
                    disabled={allSeasonDownloaded}
                    className={`px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-2 transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                      allSeasonDownloaded
                        ? 'bg-emerald-950/60 border border-emerald-700/70 text-emerald-300 cursor-default'
                        : 'bg-[var(--as-surface)] hover:bg-[var(--as-pill-hover)] text-[var(--as-surface-text)] border border-white/15'
                    }`}
                  >
                    {allSeasonDownloaded ? (
                      <>
                        <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                        <span>Saison {selectedSeason} prête hors-ligne</span>
                      </>
                    ) : (
                      <>
                        <Download className="w-4 h-4 text-[var(--as-gold)]" />
                        <span>
                          {seasonEpisodes.length > 1
                            ? `Télécharger des épisodes (${seasonEpisodes.length})`
                            : 'Télécharger l’épisode'}
                        </span>
                      </>
                    )}
                  </button>
                )}
              </div>
            </div>

            {work.seasons.length > 1 && (
              <div className="flex items-center gap-2 overflow-x-auto pb-1">
                {work.seasons.map(seasonNum => (
                  <button
                    type="button"
                    key={seasonNum}
                    onClick={() => setSelectedSeason(seasonNum)}
                    className={`px-4 py-2 rounded-full text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                      selectedSeason === seasonNum
                        ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                        : 'bg-[var(--as-surface)] text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)] border border-white/10'
                    }`}
                  >
                    Saison {seasonNum}
                  </button>
                ))}
              </div>
            )}
          </div>

          {totalEpisodePages > 1 && (
            <div className="flex flex-wrap items-center gap-1.5">
              {Array.from({ length: totalEpisodePages }, (_, pageIdx) => {
                const startEp = pageIdx * EPISODES_PER_PAGE + 1;
                const endEp = Math.min((pageIdx + 1) * EPISODES_PER_PAGE, seasonEpisodes.length);
                return (
                  <button
                    key={pageIdx}
                    type="button"
                    onClick={() => setEpisodePage(pageIdx)}
                    className={`px-3 py-1.5 rounded-full text-xs font-semibold tabular-nums transition-colors cursor-pointer ${
                      safePage === pageIdx
                        ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                        : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
                    }`}
                  >
                    Ép. {startEp}–{endEp}
                  </button>
                );
              })}
            </div>
          )}

          {/* Episodes List with Live Quality Badges / Detecting Spinner */}
          <div className="divide-y divide-white/10 bg-[var(--as-surface)] border border-white/10 rounded-2xl overflow-hidden">
            {visibleEpisodes.map(ep => {
              const isDownloaded = downloadedKeys.includes(ep.key);
              const activeCount = ep.lecteurs.filter(l => l.statut === 'actif').length;
              const qState = episodeQualityMap[ep.key];
              const isDetectingQualities =
                !qState || qState.status === 'detecting' || qState.status === 'idle';
              const detectedQualities = qState?.qualities || [];

              const epMeta = [
                ep.duration,
                ep.languages.length > 0 ? ep.languages.join(' · ') : null,
                ep.lecteursLoaded || activeCount > 0
                  ? `${activeCount} ${activeCount > 1 ? 'sources' : 'source'}`
                  : null
              ]
                .filter(Boolean)
                .join(' · ');

              return (
                <div
                  key={ep.key}
                  className="p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-3 hover:bg-white/[0.02] transition-colors"
                >
                  <div className="space-y-1 min-w-0 flex-1">
                    <div className="flex items-center gap-2.5 min-w-0 flex-wrap">
                      <span className="font-mono text-xs font-semibold text-[var(--as-gold)] shrink-0 tabular-nums">
                        {ep.code_episode || `Ép. ${ep.episode}`}
                      </span>
                      <h4 className="font-display font-semibold text-[var(--as-surface-text)] text-sm md:text-base truncate max-w-full sm:max-w-[260px] md:max-w-[340px]">
                        {ep.episode_title}
                      </h4>

                      {/* Available detected qualities next to episode name/number */}
                      {isDetectingQualities ? (
                        <span
                          className="inline-flex items-center gap-1 text-[11px] text-amber-300 shrink-0"
                          title="Détection des qualités disponibles…"
                          aria-label="Détection des qualités en cours"
                        >
                          <Loader2 className="w-3.5 h-3.5 animate-spin" />
                        </span>
                      ) : (
                        detectedQualities.length > 0 && (
                          <span className="inline-flex items-center gap-1 flex-wrap shrink-0">
                            {detectedQualities.map(q => (
                              <span
                                key={`${ep.key}-q-${q}`}
                                className="px-1.5 py-0.5 rounded bg-[var(--as-surface-muted)] border border-white/15 text-[10px] font-bold text-[var(--as-surface-text)] tabular-nums"
                              >
                                {q}
                              </span>
                            ))}
                          </span>
                        )
                      )}

                      {isDownloaded && (
                        <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" aria-label="Prêt hors-ligne" />
                      )}
                    </div>
                    {epMeta && (
                      <p className="text-xs text-[var(--as-surface-text)]/70 tabular-nums truncate">{epMeta}</p>
                    )}
                  </div>

                  <div className="flex items-center gap-2 shrink-0">
                    {!isDownloaded && (
                      <button
                        type="button"
                        onClick={() => setQuickDownloadEpisode(ep)}
                        aria-label={`Télécharger ${ep.episode_title}`}
                        title={`Télécharger ${ep.code_episode || `Ép. ${ep.episode}`}`}
                        className="p-2.5 rounded-full bg-[var(--as-surface-muted)] hover:bg-white/10 border border-white/15 text-[var(--as-surface-text)]/85 hover:text-[var(--as-surface-text)] transition-colors cursor-pointer"
                      >
                        <Download className="w-3.5 h-3.5" />
                      </button>
                    )}

                    <button
                      type="button"
                      onClick={() => void startInlineEpisode(ep)}
                      className={`sm:w-auto flex-1 px-4 py-2.5 rounded-full text-xs font-semibold flex items-center justify-center gap-2 transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                        inlineEpisode?.key === ep.key
                          ? 'bg-[var(--as-gold)] text-black'
                          : 'bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)]'
                      }`}
                    >
                      <Play className="w-3.5 h-3.5 fill-current" />
                      <span>{inlineEpisode?.key === ep.key ? 'En lecture' : 'Regarder'}</span>
                    </button>
                  </div>
                </div>
              );
            })}
          </div>

          {commentsEnabled ? (
            <WorkCommentsSection
              workId={work.id}
              workTitle={work.titre_serie}
              onNotify={onNotify}
            />
          ) : (
            <p className="text-xs text-white/50 text-center py-4 border-t border-white/10">
              Les commentaires sont temporairement désactivés par l’administrateur.
            </p>
          )}
        </div>
      </div>

      {quickDownloadEpisode && (
        <DownloadQualityModal
          title="Télécharger l’épisode"
          subtitle={`${work.titre_serie} • S${quickDownloadEpisode.saison} Ép.${quickDownloadEpisode.episode}`}
          availableLanguages={getEpisodeAvailableDownloadLanguages(quickDownloadEpisode)}
          episode={quickDownloadEpisode}
          initialQualities={episodeQualityMap[quickDownloadEpisode.key]?.qualities}
          onHydrateEpisodeLecteurs={
            onHydrateEpisodeLecteurs ? ep => onHydrateEpisodeLecteurs(work.id, ep) : undefined
          }
          onClose={() => setQuickDownloadEpisode(null)}
          onConfirm={(quality, chosenLang) => {
            const targetEp = quickDownloadEpisode;
            setQuickDownloadEpisode(null);
            onDownloadSeasonBatch(work, selectedSeason, [targetEp], chosenLang, quality);
          }}
        />
      )}

      {showSelectionModal && (
        <DownloadSelectionModal
          work={work}
          season={selectedSeason}
          episodes={seasonEpisodes}
          downloadedKeys={downloadedKeys}
          downloadedLanguageMap={downloadedLanguageMap}
          externalQualityMap={episodeQualityMap}
          onUpdateQualityMap={(epKey, state) =>
            setEpisodeQualityMap(prev => ({ ...prev, [epKey]: state }))
          }
          onHydrateEpisodeLecteurs={
            onHydrateEpisodeLecteurs ? ep => onHydrateEpisodeLecteurs(work.id, ep) : undefined
          }
          onClose={() => setShowSelectionModal(false)}
          onConfirm={(chosenEpisodes, langFilter, quality) => {
            setShowSelectionModal(false);
            onDownloadSeasonBatch(work, selectedSeason, chosenEpisodes, langFilter, quality);
          }}
        />
      )}

      {showReportModal && (
        <ReportModal
          workId={work.id}
          workTitle={work.titre_serie}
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
