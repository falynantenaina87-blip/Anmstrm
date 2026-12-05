import React, { useEffect, useState } from 'react';
import { GroupedWork, GroupedEpisode, DownloadQuality } from '../types';
import { DownloadQualityModal } from './DownloadQualityModal';
import { X, Play, Download, Star, Calendar, Clock, CheckCircle2, Layers, Film } from 'lucide-react';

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

  const allSeasonDownloaded = seasonEpisodes.length > 0 && seasonEpisodes.every(ep => downloadedKeys.includes(ep.key));

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={`Détails de ${work.titre_serie}`}
      className="fixed inset-0 z-50 flex items-center justify-center p-3 md:p-6 bg-zinc-950/80 backdrop-blur-md overflow-y-auto"
    >
      <div className="relative w-full max-w-4xl bg-zinc-900 border border-zinc-800 rounded-3xl overflow-hidden shadow-2xl my-auto flex flex-col max-h-[90vh]">
        
        {/* Close Button */}
        <button
          type="button"
          onClick={onClose}
          aria-label="Fermer les détails"
          className="absolute top-4 right-4 z-30 w-10 h-10 rounded-full bg-zinc-950/80 border border-zinc-700/60 text-white flex items-center justify-center hover:bg-zinc-800 transition-colors shadow-lg"
        >
          <X className="w-5 h-5" />
        </button>

        {/* Header Backdrop */}
        <div className="relative h-64 md:h-80 w-full overflow-hidden bg-zinc-950 shrink-0">
          {work.backdrop_url ? (
            <img
              src={work.backdrop_url}
              alt={work.titre_serie}
              className="w-full h-full object-cover object-center"
            />
          ) : (
            <div className="w-full h-full bg-gradient-to-br from-zinc-900 via-zinc-950 to-red-950/30" />
          )}
          <div className="absolute inset-0 bg-gradient-to-t from-zinc-900 via-zinc-900/40 to-transparent" />
          <div className="absolute inset-0 bg-gradient-to-r from-zinc-900/90 via-transparent to-transparent" />

          <div className="absolute bottom-6 left-6 right-6 flex items-end gap-6">
            {work.poster_url ? (
              <img
                src={work.poster_url}
                alt={work.titre_serie}
                className="w-24 md:w-32 aspect-[2/3] object-cover rounded-2xl border-2 border-zinc-700/80 shadow-2xl hidden sm:block shrink-0"
              />
            ) : (
              <div className="w-24 md:w-32 aspect-[2/3] rounded-2xl border-2 border-zinc-800 bg-zinc-950 hidden sm:flex items-center justify-center shrink-0">
                <Film className="w-10 h-10 text-zinc-700" />
              </div>
            )}
            <div className="space-y-2">
              <div className="flex flex-wrap items-center gap-2">
                <span className="bg-red-600 text-white text-xs font-bold px-2.5 py-0.5 rounded-full uppercase">
                  {work.type === 'anime' ? 'Animé' : work.type === 'serie' ? 'Série' : 'Film'}
                </span>
                {work.rating > 0 && (
                  <span className="flex items-center gap-1 text-amber-400 text-xs font-bold bg-zinc-950/80 px-2.5 py-1 rounded-full border border-zinc-800">
                    <Star className="w-3.5 h-3.5 fill-current" /> {work.rating} / 5.0
                  </span>
                )}
                <span className="flex items-center gap-1 text-zinc-300 text-xs bg-zinc-950/80 px-2.5 py-1 rounded-full border border-zinc-800">
                  <Calendar className="w-3.5 h-3.5" /> {work.release_year}
                </span>
                {work.duration && (
                  <span className="flex items-center gap-1 text-zinc-300 text-xs bg-zinc-950/80 px-2.5 py-1 rounded-full border border-zinc-800">
                    <Clock className="w-3.5 h-3.5" /> {work.duration}
                  </span>
                )}
              </div>

              <h2 className="text-2xl md:text-4xl font-black text-white tracking-tight">
                {work.titre_serie}
              </h2>

              <div className="flex flex-wrap gap-1.5 pt-1">
                {work.genres.map(g => (
                  <span key={g} className="text-xs bg-zinc-950/80 border border-zinc-800 text-zinc-300 px-3 py-1 rounded-xl">
                    {g}
                  </span>
                ))}
              </div>
            </div>
          </div>
        </div>

        {/* Content Body */}
        <div className="p-6 md:p-8 space-y-6 overflow-y-auto flex-1">
          
          {/* Synopsis */}
          <div>
            <h3 className="text-sm font-bold text-zinc-400 uppercase tracking-wider mb-2">Synopsis</h3>
            <p className="text-zinc-200 text-sm md:text-base leading-relaxed">
              {work.synopsis || 'Aucun synopsis renseigné pour cette œuvre.'}
            </p>
          </div>

          {/* Season Selector & Batch Download */}
          <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <h3 className="text-sm font-bold text-zinc-400 uppercase tracking-wider flex items-center gap-2">
                <Layers className="w-4 h-4 text-red-500" />
                <span>
                  {work.type === 'film'
                    ? 'Visionnage & Téléchargement'
                    : `Saison ${selectedSeason} • ${seasonEpisodes.length} ${seasonEpisodes.length > 1 ? 'épisodes' : 'épisode'}`}
                </span>
              </h3>

              {seasonEpisodes.length > 1 && (
                <button
                  type="button"
                  onClick={() => setShowBatchQualityModal(true)}
                  disabled={allSeasonDownloaded}
                  className={`px-4 py-2 rounded-xl text-xs font-bold flex items-center gap-2 transition-all ${
                    allSeasonDownloaded
                      ? 'bg-emerald-950/80 border border-emerald-800 text-emerald-400 cursor-default'
                      : 'bg-zinc-800 hover:bg-zinc-700 text-white border border-zinc-700'
                  }`}
                >
                  {allSeasonDownloaded ? (
                    <>
                      <CheckCircle2 className="w-4 h-4 text-emerald-400" />
                      <span>Saison {selectedSeason} téléchargée</span>
                    </>
                  ) : (
                    <>
                      <Download className="w-4 h-4 text-red-500" />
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
                    className={`px-4 py-2 rounded-xl text-sm font-semibold transition-all whitespace-nowrap ${
                      selectedSeason === seasonNum
                        ? 'bg-red-600 text-white shadow-lg shadow-red-600/30'
                        : 'bg-zinc-800 text-zinc-300 hover:bg-zinc-700 border border-zinc-700/50'
                    }`}
                  >
                    Saison {seasonNum}
                  </button>
                ))}
              </div>
            )}
          </div>

          {/* Pagination controls for large anime seasons */}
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
                    className={`px-3 py-1.5 rounded-xl text-xs font-bold transition-all ${
                      safePage === pageIdx
                        ? 'bg-red-600 text-white'
                        : 'bg-zinc-950 border border-zinc-800 text-zinc-400 hover:text-white'
                    }`}
                  >
                    Ép. {startEp}–{endEp}
                  </button>
                );
              })}
            </div>
          )}

          {/* Sorted Episodes List with Merged Languages */}
          <div className="space-y-3">
            {visibleEpisodes.map(ep => {
              const isDownloaded = downloadedKeys.includes(ep.key);
              const activeCount = ep.lecteurs.filter(l => l.statut === 'actif').length;

              return (
                <div
                  key={ep.key}
                  className="bg-zinc-950/60 border border-zinc-800/80 hover:border-zinc-700 rounded-2xl p-4 flex flex-col md:flex-row items-start md:items-center justify-between gap-4 transition-all"
                >
                  <div className="space-y-1.5 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-xs font-bold text-red-500 bg-red-950/60 px-2.5 py-0.5 rounded-md border border-red-900/50">
                        {work.type === 'film' ? 'Complet' : ep.code_episode || `Ép. ${ep.episode}`}
                      </span>
                      <h4 className="font-bold text-white text-sm md:text-base">
                        {ep.episode_title}
                      </h4>
                      {isDownloaded && (
                        <span className="inline-flex items-center gap-1 text-[11px] font-bold text-emerald-400 bg-emerald-950/70 px-2 py-0.5 rounded-md border border-emerald-800/70">
                          <CheckCircle2 className="w-3 h-3" /> Hors-ligne
                        </span>
                      )}
                    </div>

                    <p className="text-xs text-zinc-400 line-clamp-2">
                      {ep.synopsis}
                    </p>

                    <div className="flex flex-wrap items-center gap-2 pt-1">
                      <span className="flex items-center gap-1 text-xs text-zinc-500">
                        <Clock className="w-3 h-3" /> {ep.duration}
                      </span>
                      <span className="text-zinc-600">•</span>
                      <div className="flex flex-wrap gap-1.5">
                        {ep.languages.map(lang => (
                          <span
                            key={lang}
                            className="text-[11px] font-bold bg-zinc-900 border border-zinc-700/80 text-zinc-200 px-2 py-0.5 rounded-md"
                          >
                            {lang}
                          </span>
                        ))}
                      </div>
                      {(ep.lecteursLoaded || activeCount > 0) && (
                        <span className="text-xs text-zinc-500">
                          ({activeCount} {activeCount > 1 ? 'sources prêtes' : 'source prête'})
                        </span>
                      )}
                    </div>
                  </div>

                  {/* Single clear CTA to open Server Selection / Player */}
                  <div className="flex items-center gap-2.5 w-full md:w-auto justify-end">
                    <button
                      type="button"
                      onClick={() => onSelectEpisode(ep, seasonEpisodes)}
                      className="flex-1 md:flex-initial bg-red-600 hover:bg-red-500 text-white px-5 py-2.5 rounded-xl text-sm font-bold flex items-center justify-center gap-2 shadow-md shadow-red-600/30 transition-all hover:scale-105 active:scale-95"
                    >
                      <Play className="w-4 h-4 fill-current" />
                      <span>Lire / Télécharger</span>
                    </button>
                  </div>
                </div>
              );
            })}
          </div>

        </div>

      </div>

      {showBatchQualityModal && (
        <DownloadQualityModal
          title={`Qualité pour la saison ${selectedSeason}`}
          subtitle={`${work.titre_serie} • ${seasonEpisodes.length} épisode(s)`}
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
