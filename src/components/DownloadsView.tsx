import React from 'react';
import { DownloadItem } from '../types';
import { Download, Play, Pause, Trash2, CheckCircle2, Clock, Loader2, RotateCcw } from 'lucide-react';

interface DownloadsViewProps {
  downloads: DownloadItem[];
  onPlayOffline: (item: DownloadItem) => void;
  onTogglePauseResume: (id: string) => void;
  onDeleteDownload: (id: string) => void;
  onResumeAll?: () => void;
}

export const DownloadsView: React.FC<DownloadsViewProps> = ({
  downloads,
  onPlayOffline,
  onTogglePauseResume,
  onDeleteDownload,
  onResumeAll
}) => {
  const completedCount = downloads.filter(d => d.status === 'completed').length;
  const activeCount = downloads.filter(d => d.status === 'downloading' || d.status === 'detecting').length;
  const queuedCount = downloads.filter(d => d.status === 'queued').length;
  const recoverableCount = downloads.filter(d => d.status === 'error' || d.status === 'paused').length;

  const progressRatio = downloads.length > 0
    ? Math.round((completedCount / downloads.length) * 100)
    : 0;

  return (
    <div className="space-y-8 pb-16">
      <div className="bg-[#11131B] border border-white/[0.07] rounded-3xl p-6 md:p-8 flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <p className="text-xs font-semibold text-rose-400 tracking-wide">
            Mode Hors-ligne
          </p>
          <h2 className="font-display text-2xl md:text-3xl font-extrabold text-white">
            Mes Téléchargements
          </h2>
          <p className="text-zinc-400 text-sm max-w-xl">
            Regardez vos animés à tout moment sans connexion internet.
          </p>
          <p className="text-xs text-zinc-400 tabular-nums pt-1">
            {completedCount} {completedCount > 1 ? 'épisodes prêts' : 'épisode prêt'}
            {(activeCount > 0 || queuedCount > 0) && ` · ${activeCount}/2 en cours · ${queuedCount} en attente`}
          </p>
        </div>

        <div className="bg-[#0C0E14] border border-white/[0.07] rounded-2xl p-4 w-full md:w-72 space-y-2.5">
          <div className="flex items-center justify-between text-xs">
            <span className="text-zinc-400 font-medium">Progression hors-ligne</span>
            <span className="text-white font-semibold tabular-nums">
              {completedCount} / {downloads.length}
            </span>
          </div>
          <div className="w-full h-2 bg-zinc-900 rounded-full overflow-hidden">
            <div
              className="h-full bg-rose-600 rounded-full transition-all duration-300"
              style={{ width: `${downloads.length === 0 ? 0 : Math.max(4, progressRatio)}%` }}
            />
          </div>
        </div>
      </div>

      <div>
        <div className="flex items-center justify-between gap-4 mb-5 flex-wrap">
          <h3 className="font-display text-xl font-bold text-white">
            Épisodes enregistrés
          </h3>
          {onResumeAll && recoverableCount > 0 && (
            <button
              type="button"
              onClick={onResumeAll}
              className="bg-rose-600 hover:bg-rose-500 text-white px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer"
            >
              <RotateCcw className="w-3.5 h-3.5" />
              <span>Tout reprendre ({recoverableCount})</span>
            </button>
          )}
        </div>

        {downloads.length === 0 ? (
          <div className="text-center py-20 bg-[#11131B] rounded-3xl border border-white/[0.06]">
            <Download className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
            <p className="font-display text-zinc-200 font-semibold text-lg">
              Aucun téléchargement pour le moment
            </p>
            <p className="text-zinc-500 text-sm mt-1">
              Explorez le catalogue et téléchargez un épisode ou une saison entière.
            </p>
          </div>
        ) : (
          <div data-testid="downloads-list" className="space-y-3">
            {downloads.map(item => {
              const isCompleted = item.status === 'completed';
              const isDetecting = item.status === 'detecting';
              const isDownloading = item.status === 'downloading';
              const isQueued = item.status === 'queued';
              const isPreDetecting = isQueued && item.preDetectStatus === 'detecting';
              const isPreReady = isQueued && item.preDetectStatus === 'ready';
              const isPaused = item.status === 'paused';
              const isError = item.status === 'error';
              const isWaitingBytes = isDetecting || (isDownloading && item.progress <= 0);
              const monogram = item.title.trim().slice(0, 2).toUpperCase() || 'AN';

              const statusText = isCompleted
                ? 'Prêt hors-ligne'
                : isDetecting
                ? 'Détection multi-robots… (0%)'
                : isDownloading
                ? item.progress > 0
                  ? `Téléchargement ${item.progress}%`
                  : 'Connexion au flux… (0%)'
                : isPreDetecting
                ? 'Pré-détection du flux… (0%)'
                : isPreReady
                ? `En attente · Flux prêt${item.resolvedServerName ? ` (${item.resolvedServerName})` : ''}`
                : isQueued
                ? 'En attente (0%)'
                : isPaused
                ? `En pause (${item.progress}%)`
                : item.statusMessage || 'Échec du téléchargement';

              const statusColor = isCompleted
                ? 'text-emerald-400'
                : isError
                ? 'text-rose-400'
                : isPreReady
                ? 'text-sky-400'
                : isWaitingBytes || isQueued
                ? 'text-amber-300'
                : 'text-zinc-300';

              const metaParts = [
                item.language || null,
                item.quality || null,
                item.fileSize || null
              ].filter(Boolean);

              return (
                <div
                  key={item.id}
                  className="bg-[#11131B] border border-white/[0.07] rounded-2xl p-4 md:p-5 flex flex-col md:flex-row items-start md:items-center justify-between gap-4"
                >
                  <div className="flex items-center gap-4 w-full md:w-auto flex-1 min-w-0">
                    <div className="w-14 h-20 rounded-xl border border-white/[0.07] bg-[#181B26] flex items-center justify-center shrink-0">
                      <span className="font-display font-bold text-sm text-rose-400">{monogram}</span>
                    </div>
                    <div className="space-y-1 flex-1 min-w-0">
                      <div className={`flex items-center gap-2 text-xs font-semibold tabular-nums flex-wrap ${statusColor}`}>
                        {(isCompleted || isPreReady) && <CheckCircle2 className="w-3.5 h-3.5 shrink-0" />}
                        {(isDetecting || isDownloading || isPreDetecting) && (
                          <Loader2 className="w-3.5 h-3.5 animate-spin shrink-0" />
                        )}
                        {isQueued && !isPreDetecting && !isPreReady && <Clock className="w-3.5 h-3.5 shrink-0" />}
                        <span>{statusText}</span>
                        {metaParts.length > 0 && (
                          <span className="text-zinc-400 font-normal">
                            · {metaParts.join(' · ')}
                          </span>
                        )}
                        {item.detectedQualities && item.detectedQualities.length > 0 && (
                          <span className="inline-flex items-center gap-1 ml-1">
                            {item.detectedQualities.map(q => (
                              <span
                                key={`${item.id}-dq-${q}`}
                                className="px-1.5 py-0.5 rounded bg-[#181B26] border border-white/10 text-[10px] font-bold text-zinc-200"
                              >
                                {q}
                              </span>
                            ))}
                          </span>
                        )}
                      </div>

                      <h4 className="font-display font-bold text-white text-base truncate">
                        {item.title}
                      </h4>
                      <p className="text-xs text-zinc-400 truncate tabular-nums">
                        {item.seasonNumber && item.episodeNumber
                          ? `Saison ${item.seasonNumber} · Ép. ${item.episodeNumber} — `
                          : ''}
                        {item.episodeTitle || 'Épisode'}
                      </p>

                      {!isCompleted && (
                        <div className="w-full max-w-md h-1.5 bg-zinc-900 rounded-full overflow-hidden mt-1.5">
                          {isWaitingBytes || isPreDetecting ? (
                            <div className="h-full w-1/3 bg-rose-600/80 animate-pulse rounded-full" />
                          ) : (
                            <div
                              className={`h-full transition-all duration-300 ${
                                isPaused ? 'bg-zinc-500' : isPreReady ? 'bg-sky-500/70' : 'bg-rose-600'
                              }`}
                              style={{ width: `${isPreReady && item.progress === 0 ? 8 : item.progress}%` }}
                            />
                          )}
                        </div>
                      )}
                    </div>
                  </div>

                  <div className="flex items-center gap-2.5 w-full md:w-auto justify-end shrink-0">
                    {isCompleted ? (
                      <button
                        type="button"
                        onClick={() => onPlayOffline(item)}
                        aria-label={`Regarder ${item.title} ${item.episodeTitle || ''}`}
                        className="flex-1 md:flex-initial bg-rose-600 hover:bg-rose-500 text-white px-5 py-2.5 rounded-xl text-xs font-semibold flex items-center justify-center gap-2 transition-colors cursor-pointer"
                      >
                        <Play className="w-4 h-4 fill-current" />
                        <span>Regarder</span>
                      </button>
                    ) : (
                      <button
                        type="button"
                        onClick={() => onTogglePauseResume(item.id)}
                        aria-label={isPaused ? `Reprendre ${item.episodeTitle}` : `Mettre en pause ${item.episodeTitle}`}
                        className="flex-1 md:flex-initial bg-[#1A1D29] hover:bg-zinc-800 border border-white/[0.08] text-white px-4 py-2.5 rounded-xl text-xs font-semibold flex items-center justify-center gap-2 transition-colors cursor-pointer"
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
                      className="p-2.5 rounded-xl bg-[#0C0E14] border border-white/[0.07] text-zinc-400 hover:text-rose-400 transition-colors cursor-pointer"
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
