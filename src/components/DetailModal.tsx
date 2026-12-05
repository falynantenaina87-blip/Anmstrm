import React, { useEffect, useState } from 'react';
import { GroupedWork, GroupedEpisode, DownloadQuality } from '../types';
import { DownloadQualityModal } from './DownloadQualityModal';
import { X, Play, Download, CheckCircle2, Layers } from 'lucide-react';

interface DetailModalProps {
  work: GroupedWork;
  onClose: () => void;
  onSelectEpisode: (episode: GroupedEpisode, seasonEpisodes: GroupedEpisode[]) => void;
  onLoadSeasonLecteurs?: (work: GroupedWork, season: number, seasonEpisodes: GroupedEpisode[]) => void;
  onDownloadSeasonBatch: (
    work: GroupedWork,
    season: number,
    episodes: GroupedEpisode[],
    languageFilter?: null,
    quality?: DownloadQuality
  ) => void;
  downloadedKeys: string[];
}

const EPISODES_PER_PAGE = 50;

export const DetailModal: React.FC<DetailModalProps> = ({
  work,
  onClose,
  onSelectEpisode,
  onLoadSeasonLecteurs,
  onDownloadSeasonBatch,
  downloadedKeys
}) => {
  const [selectedSeason, setSelectedSeason] = useState<number>(work.seasons[0] || 1);
  const [episodePage, setEpisodePage] = useState<number>(0);
  const [showBatchQualityModal, setShowBatchQualityModal] = useState(false);

  useEffect(() => {
    setSelectedSeason(work.seasons[0] || 1);
    setEpisodePage(0);
  }, [work.id, work.seasons]);

  useEffect(() => {
    setEpisodePage(0);
  }, [selectedSeason]);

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
      <div className="relative w-full max-w-4xl bg-[#11131B] border border-white/[0.08] rounded-3xl overflow-hidden shadow-2xl my-auto flex flex-col max-h-[90vh]">
        <button
          type="button"
          onClick={onClose}
          aria-label="Fermer les détails"
          className="absolute top-4 right-4 z-30 w-11 h-11 rounded-full bg-black/75 border border-white/10 text-white flex items-center justify-center hover:bg-zinc-800 transition-colors cursor-pointer"
        >
          <X className="w-5 h-5" />
        </button>

        {/* Header Backdrop */}
        <div className="relative h-64 md:h-72 w-full overflow-hidden bg-[#0A0B10] shrink-0">
          {work.backdrop_url ? (
            <img
              src={work.backdrop_url}
              alt={work.titre_serie}
              referrerPolicy="no-referrer"
              className="w-full h-full object-cover object-center opacity-70"
            />
          ) : (
            <div className="w-full h-full bg-gradient-to-br from-[#171A26] via-[#0E1017] to-rose-950/35" />
          )}
          <div className="absolute inset-0 bg-gradient-to-t from-[#11131B] via-[#11131B]/50 to-transparent" />
          <div className="absolute inset-0 bg-gradient-to-r from-[#11131B]/90 via-transparent to-transparent" />

          <div className="absolute bottom-6 left-6 right-6 flex items-end gap-5">
            {work.poster_url ? (
              <img
                src={work.poster_url}
                alt={work.titre_serie}
                referrerPolicy="no-referrer"
                className="w-24 md:w-28 aspect-[2/3] object-cover rounded-2xl border border-white/15 shadow-2xl hidden sm:block shrink-0"
              />
            ) : (
              <div className="w-24 md:w-28 aspect-[2/3] rounded-2xl border border-white/10 bg-[#171A24] hidden sm:flex items-center justify-center shrink-0">
                <span className="font-display text-2xl font-black text-zinc-600">{monogram}</span>
              </div>
            )}

            <div className="space-y-1.5 min-w-0">
              <p className="text-xs font-semibold text-rose-400 tracking-wide">
                Animé
              </p>
              <h2 className="font-display text-2xl md:text-3xl font-extrabold text-white tracking-tight text-balance">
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

          {/* Season Selector & Batch Download */}
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <h3 className="font-display text-sm font-semibold text-zinc-300 flex items-center gap-2">
                <Layers className="w-4 h-4 text-rose-500" />
                <span className="tabular-nums">
                  Saison {selectedSeason} · {seasonEpisodes.length}{' '}
                  {seasonEpisodes.length > 1 ? 'épisodes' : 'épisode'}
                </span>
              </h3>

              {seasonEpisodes.length > 1 && (
                <button
                  type="button"
                  onClick={() => setShowBatchQualityModal(true)}
                  disabled={allSeasonDownloaded}
                  className={`px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                    allSeasonDownloaded
                      ? 'bg-emerald-950/60 border border-emerald-800/70 text-emerald-400 cursor-default'
                      : 'bg-[#1A1D29] hover:bg-zinc-800 text-white border border-white/[0.08]'
                  }`}
                >
                  {allSeasonDownloaded ? (
                    <>
                      <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                      <span>Saison {selectedSeason} prête hors-ligne</span>
                    </>
                  ) : (
                    <>
                      <Download className="w-4 h-4 text-rose-400" />
                      <span>Télécharger la saison ({seasonEpisodes.length})</span>
                    </>
                  )}
                </button>
              )}
            </div>

            {work.seasons.length > 1 && (
              <div className="flex items-center gap-2 overflow-x-auto pb-1">
                {work.seasons.map(seasonNum => (
                  <button
                    type="button"
                    key={seasonNum}
                    onClick={() => setSelectedSeason(seasonNum)}
                    className={`px-4 py-2 rounded-xl text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                      selectedSeason === seasonNum
                        ? 'bg-rose-600 text-white'
                        : 'bg-[#171A24] text-zinc-300 hover:text-white border border-white/[0.06]'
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
                    className={`px-3 py-1.5 rounded-lg text-xs font-semibold tabular-nums transition-colors cursor-pointer ${
                      safePage === pageIdx
                        ? 'bg-rose-600 text-white'
                        : 'bg-[#0C0E14] border border-white/[0.07] text-zinc-400 hover:text-white'
                    }`}
                  >
                    Ép. {startEp}–{endEp}
                  </button>
                );
              })}
            </div>
          )}

          {/* Episodes List */}
          <div className="divide-y divide-white/[0.06] bg-[#0C0E14] border border-white/[0.07] rounded-2xl overflow-hidden">
            {visibleEpisodes.map(ep => {
              const isDownloaded = downloadedKeys.includes(ep.key);
              const activeCount = ep.lecteurs.filter(l => l.statut === 'actif').length;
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
                    <div className="flex items-center gap-2.5 min-w-0">
                      <span className="font-mono text-xs font-semibold text-rose-400 shrink-0 tabular-nums">
                        {ep.code_episode || `Ép. ${ep.episode}`}
                      </span>
                      <h4 className="font-display font-semibold text-white text-sm md:text-base truncate">
                        {ep.episode_title}
                      </h4>
                      {isDownloaded && (
                        <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" aria-label="Prêt hors-ligne" />
                      )}
                    </div>
                    {epMeta && (
                      <p className="text-xs text-zinc-400 tabular-nums truncate">{epMeta}</p>
                    )}
                  </div>

                  <button
                    type="button"
                    onClick={() => onSelectEpisode(ep, seasonEpisodes)}
                    className="sm:w-auto w-full bg-rose-600 hover:bg-rose-500 text-white px-4 py-2.5 rounded-xl text-xs font-semibold flex items-center justify-center gap-2 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                  >
                    <Play className="w-3.5 h-3.5 fill-current" />
                    <span>Regarder</span>
                  </button>
                </div>
              );
            })}
          </div>
        </div>
      </div>

      {showBatchQualityModal && (
        <DownloadQualityModal
          title={`Qualité pour la saison ${selectedSeason}`}
          subtitle={`${work.titre_serie} · ${seasonEpisodes.length} épisode(s)`}
          onClose={() => setShowBatchQualityModal(false)}
          onConfirm={quality => {
            setShowBatchQualityModal(false);
            onDownloadSeasonBatch(work, selectedSeason, seasonEpisodes, null, quality);
          }}
        />
      )}
    </div>
  );
};
