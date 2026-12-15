import React, { useEffect, useState } from 'react';
import {
  GroupedWork,
  GroupedEpisode,
  DownloadLanguage,
  DownloadQuality,
  EpisodeQualityState,
  LanguageCode
} from '../types';
import { DownloadQualityModal } from './DownloadQualityModal';
import { DownloadSelectionModal } from './DownloadSelectionModal';
import {
  getEpisodeAvailableDownloadLanguages,
  probeEpisodesQualitiesPool
} from '../utils/streamExtractor';
import { X, Play, Download, CheckCircle2, Layers, Loader2, Flag, Heart } from 'lucide-react';
import { ReportModal } from './ReportModal';
import { WorkCommentsSection } from './WorkCommentsSection';

interface DetailModalProps {
  work: GroupedWork;
  isFavorite?: boolean;
  onToggleFavorite?: (work: GroupedWork) => void;
  onClose: () => void;
  onSelectEpisode: (episode: GroupedEpisode, seasonEpisodes: GroupedEpisode[]) => void;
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
  onNotify?: (msg: string) => void;
}

const EPISODES_PER_PAGE = 50;

export const DetailModal: React.FC<DetailModalProps> = ({
  work,
  isFavorite = false,
  onToggleFavorite,
  onClose,
  onSelectEpisode,
  onLoadSeasonLecteurs,
  onHydrateEpisodeLecteurs,
  onDownloadSeasonBatch,
  downloadedKeys,
  downloadedLanguageMap,
  onNotify
}) => {
  const [selectedSeason, setSelectedSeason] = useState<number>(work.seasons[0] || 1);
  const [episodePage, setEpisodePage] = useState<number>(0);
  const [showSelectionModal, setShowSelectionModal] = useState(false);
  const [quickDownloadEpisode, setQuickDownloadEpisode] = useState<GroupedEpisode | null>(null);
  const [episodeQualityMap, setEpisodeQualityMap] = useState<Record<string, EpisodeQualityState>>({});
  const [showReportModal, setShowReportModal] = useState(false);

  useEffect(() => {
    setSelectedSeason(work.seasons[0] || 1);
    setEpisodePage(0);
    setEpisodeQualityMap({});
    setQuickDownloadEpisode(null);
  }, [work.id, work.seasons]);

  useEffect(() => {
    setEpisodePage(0);
  }, [selectedSeason]);

  useEffect(() => {
    const handleKey = (e: KeyboardEvent) => {
      if (
        e.key === 'Escape' &&
        !showSelectionModal &&
        !quickDownloadEpisode &&
        !showReportModal
      ) {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [onClose, quickDownloadEpisode, showReportModal, showSelectionModal]);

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

        {/* Header Backdrop */}
        <div className="relative h-64 md:h-72 w-full overflow-hidden bg-[var(--as-backdrop-fade)] shrink-0">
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
                <span className="font-display text-2xl font-black text-[var(--as-surface-text)]/50">{monogram}</span>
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
                      onClick={() => onSelectEpisode(ep, seasonEpisodes)}
                      className="sm:w-auto flex-1 bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-4 py-2.5 rounded-full text-xs font-semibold flex items-center justify-center gap-2 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                    >
                      <Play className="w-3.5 h-3.5 fill-current" />
                      <span>Regarder</span>
                    </button>
                  </div>
                </div>
              );
            })}
          </div>

          <WorkCommentsSection
            workId={work.id}
            workTitle={work.titre_serie}
            onNotify={onNotify}
          />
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
