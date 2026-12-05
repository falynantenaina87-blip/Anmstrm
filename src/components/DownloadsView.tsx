import React from 'react';
import { DownloadItem } from '../types';
import { Download, Play, Pause, Trash2, HardDrive, CheckCircle2, Clock, Loader2, Film } from 'lucide-react';

interface DownloadsViewProps {
  downloads: DownloadItem[];
  onPlayOffline: (item: DownloadItem) => void;
  onTogglePauseResume: (id: string) => void;
  onDeleteDownload: (id: string) => void;
}

export const DownloadsView: React.FC<DownloadsViewProps> = ({
  downloads,
  onPlayOffline,
  onTogglePauseResume,
  onDeleteDownload
}) => {
  const completedCount = downloads.filter(d => d.status === 'completed').length;
  const activeCount = downloads.filter(d => d.status === 'downloading' || d.status === 'detecting').length;
  const queuedCount = downloads.filter(d => d.status === 'queued').length;

  const progressRatio = downloads.length > 0
    ? Math.round((completedCount / downloads.length) * 100)
    : 0;

  return (
    <div className="space-y-8 pb-16">
      
      {/* Header & Storage Card */}
      <div className="bg-gradient-to-r from-zinc-900 to-zinc-950 border border-zinc-800 rounded-3xl p-6 md:p-8 shadow-xl flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="flex flex-wrap items-center gap-2">
            <span className="bg-red-600 text-white text-xs font-bold px-2.5 py-1 rounded-full uppercase flex items-center gap-1 shadow">
              <Download className="w-3.5 h-3.5" /> Mode Hors-ligne
            </span>
            <span className="bg-zinc-800 text-zinc-300 text-xs font-semibold px-2.5 py-1 rounded-full border border-zinc-700">
              {completedCount} {completedCount > 1 ? 'vidéos prêtes' : 'vidéo prête'}
            </span>
            {(activeCount > 0 || queuedCount > 0) && (
              <span className="bg-amber-950/70 text-amber-300 text-xs font-semibold px-2.5 py-1 rounded-full border border-amber-800/70">
                {activeCount}/2 en cours • {queuedCount} en attente
              </span>
            )}
          </div>
          <h2 className="text-2xl md:text-3xl font-black text-white">
            Mes Téléchargements
          </h2>
          <p className="text-zinc-400 text-sm max-w-xl">
            Regardez vos films, séries et animés à tout moment, même sans connexion Internet, et gérez votre file d’attente.
          </p>
        </div>

        {/* Storage Bar Widget */}
        <div className="bg-zinc-950 border border-zinc-800 rounded-2xl p-4 w-full md:w-72 space-y-3">
          <div className="flex items-center justify-between text-xs">
            <span className="text-zinc-400 flex items-center gap-1.5 font-medium">
              <HardDrive className="w-4 h-4 text-red-500" /> Progression hors-ligne
            </span>
            <span className="text-white font-bold">
              {completedCount} / {downloads.length}
            </span>
          </div>
          <div className="w-full h-2.5 bg-zinc-900 rounded-full overflow-hidden border border-zinc-800">
            <div
              className="h-full bg-gradient-to-r from-red-600 to-rose-500 rounded-full transition-all duration-300"
              style={{ width: `${downloads.length === 0 ? 0 : Math.max(4, progressRatio)}%` }}
            />
          </div>
          <p className="text-[10px] text-zinc-500 text-right">
            File d’attente optimisée : 2 téléchargements simultanés max
          </p>
        </div>
      </div>

      {/* Downloads List */}
      <div>
        <h3 className="text-xl font-bold text-white mb-6">
          Épisodes & Films enregistrés
        </h3>

        {downloads.length === 0 ? (
          <div className="text-center py-20 bg-zinc-900/40 rounded-3xl border border-zinc-800/80">
            <Download className="w-12 h-12 text-zinc-600 mx-auto mb-3" />
            <p className="text-zinc-300 font-semibold text-lg">Aucun téléchargement pour le moment</p>
            <p className="text-zinc-500 text-sm mt-1">Explorez le catalogue et téléchargez un épisode ou une saison entière.</p>
          </div>
        ) : (
          <div data-testid="downloads-list" className="space-y-4">
            {downloads.map(item => {
              const isCompleted = item.status === 'completed';
              const isDetecting = item.status === 'detecting';
              const isDownloading = item.status === 'downloading';
              const isQueued = item.status === 'queued';
              const isPaused = item.status === 'paused';
              const isError = item.status === 'error';
              const isWaitingBytes = isDetecting || (isDownloading && item.progress <= 0);

              return (
                <div
                  key={item.id}
                  className="bg-zinc-900 border border-zinc-800/80 hover:border-zinc-700 rounded-2xl p-4 md:p-5 flex flex-col md:flex-row items-start md:items-center justify-between gap-4 transition-all shadow-lg"
                >
                  <div className="flex items-center gap-4 w-full md:w-auto flex-1">
                    <div className="w-16 md:w-20 aspect-[2/3] rounded-xl border border-zinc-800 bg-zinc-950 flex items-center justify-center shrink-0">
                      <Film className="w-6 h-6 text-zinc-700" />
                    </div>
                    <div className="space-y-1.5 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        {isCompleted && (
                          <span className="bg-emerald-950/80 border border-emerald-800 text-emerald-400 text-xs font-bold px-2 py-0.5 rounded-md flex items-center gap-1">
                            <CheckCircle2 className="w-3 h-3" /> Prêt hors-ligne
                          </span>
                        )}
                        {isDetecting && (
                          <span className="bg-amber-950/80 border border-amber-800 text-amber-300 text-xs font-bold px-2 py-0.5 rounded-md flex items-center gap-1">
                            <Loader2 className="w-3 h-3 animate-spin" /> Détection du flux vidéo… (0%)
                          </span>
                        )}
                        {isDownloading && (
                          <span className="bg-red-950/80 border border-red-800 text-red-400 text-xs font-bold px-2 py-0.5 rounded-md flex items-center gap-1">
                            <Loader2 className="w-3 h-3 animate-spin" />
                            {item.progress > 0
                              ? `Téléchargement ${item.progress}%`
                              : 'Connexion au flux… (0%)'}
                          </span>
                        )}
                        {isQueued && (
                          <span className="bg-amber-950/70 border border-amber-800 text-amber-300 text-xs font-bold px-2 py-0.5 rounded-md flex items-center gap-1">
                            <Clock className="w-3 h-3" /> En attente (0%)
                          </span>
                        )}
                        {isPaused && (
                          <span className="bg-zinc-800 border border-zinc-700 text-zinc-300 text-xs font-bold px-2 py-0.5 rounded-md">
                            En pause ({item.progress}%)
                          </span>
                        )}
                        {isError && (
                          <span className="bg-rose-950/80 border border-rose-800 text-rose-300 text-xs font-bold px-2 py-0.5 rounded-md">
                            {item.statusMessage || 'Échec du téléchargement'}
                          </span>
                        )}
                        {item.language && (
                          <span className="bg-zinc-800 text-zinc-200 text-[11px] font-bold px-2 py-0.5 rounded-md">
                            {item.language}
                          </span>
                        )}
                        {item.quality && (
                          <span className="bg-zinc-950 border border-zinc-700 text-zinc-200 text-[11px] font-bold px-2 py-0.5 rounded-md">
                            {item.quality}
                          </span>
                        )}
                        {item.fileSize && (
                          <span className="text-xs text-zinc-400">{item.fileSize}</span>
                        )}
                      </div>

                      <h4 className="font-bold text-white text-base md:text-lg">
                        {item.title}
                      </h4>
                      <p className="text-xs text-zinc-300 font-medium">
                        {item.seasonNumber && item.episodeNumber
                          ? `Saison ${item.seasonNumber} • Ép. ${item.episodeNumber} — `
                          : ''}
                        {item.episodeTitle || 'Film Complet'}
                      </p>

                      {!isCompleted && (
                        <div className="w-full max-w-md h-1.5 bg-zinc-950 rounded-full overflow-hidden border border-zinc-800">
                          {isWaitingBytes ? (
                            <div className="h-full w-1/3 bg-red-600/80 animate-pulse rounded-full" />
                          ) : (
                            <div
                              className={`h-full transition-all duration-300 ${
                                isPaused ? 'bg-zinc-500' : 'bg-red-600'
                              }`}
                              style={{ width: `${item.progress}%` }}
                            />
                          )}
                        </div>
                      )}
                    </div>
                  </div>

                  {/* Actions: Lire hors-ligne, Pause / Reprendre, Supprimer */}
                  <div className="flex items-center gap-2.5 w-full md:w-auto justify-end">
                    {isCompleted ? (
                      <button
                        type="button"
                        onClick={() => onPlayOffline(item)}
                        aria-label={`Regarder ${item.title} ${item.episodeTitle || ''}`}
                        className="flex-1 md:flex-initial bg-red-600 hover:bg-red-500 text-white px-5 py-2.5 rounded-xl text-sm font-bold flex items-center justify-center gap-2 shadow-md shadow-red-600/30 transition-all hover:scale-105 active:scale-95"
                      >
                        <Play className="w-4 h-4 fill-current" />
                        <span>Regarder</span>
                      </button>
                    ) : (
                      <button
                        type="button"
                        onClick={() => onTogglePauseResume(item.id)}
                        aria-label={isPaused ? `Reprendre ${item.episodeTitle}` : `Mettre en pause ${item.episodeTitle}`}
                        className="flex-1 md:flex-initial bg-zinc-800 hover:bg-zinc-700 border border-zinc-700 text-white px-4 py-2.5 rounded-xl text-sm font-bold flex items-center justify-center gap-2 transition-all"
                      >
                        {isPaused ? (
                          <>
                            <Play className="w-4 h-4 fill-current" />
                            <span>Reprendre</span>
                          </>
                        ) : (
                          <>
                            <Pause className="w-4 h-4" />
                            <span>Pause</span>
                          </>
                        )}
                      </button>
                    )}

                    <button
                      type="button"
                      onClick={() => onDeleteDownload(item.id)}
                      aria-label={`Supprimer ${item.title} ${item.episodeTitle || ''}`}
                      className="p-2.5 rounded-xl bg-zinc-950 border border-zinc-800 text-zinc-400 hover:text-rose-400 hover:border-rose-900/60 transition-colors"
                    >
                      <Trash2 className="w-4 h-4" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>

    </div>
  );
};
