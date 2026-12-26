import React, { useEffect, useMemo, useState } from 'react';
import { DownloadItem } from '../types';
import { groupDownloadsByAnimePlaylists } from '../utils/streamAndQueueLogic';
import {
  Download,
  Play,
  Pause,
  Trash2,
  CheckCircle2,
  Clock,
  Loader2,
  RotateCcw,
  ArrowLeft,
  ChevronRight,
  Share2
} from 'lucide-react';
import { TransferModal } from './TransferModal';

interface DownloadsViewProps {
  downloads: DownloadItem[];
  onPlayOffline: (item: DownloadItem) => void;
  onTogglePauseResume: (id: string) => void;
  onDeleteDownload: (id: string) => void;
  onResumeAll?: (onlyIds?: string[]) => void;
  transferEnabled?: boolean;
}

export const DownloadsView: React.FC<DownloadsViewProps> = ({
  downloads,
  onPlayOffline,
  onTogglePauseResume,
  onDeleteDownload,
  onResumeAll,
  transferEnabled = true
}) => {
  const [selectedPlaylistKey, setSelectedPlaylistKey] = useState<string | null>(null);
  const [showTransferModal, setShowTransferModal] = useState(false);

  const playlists = useMemo(() => groupDownloadsByAnimePlaylists(downloads), [downloads]);

  const activePlaylist = useMemo(
    () => playlists.find(p => p.key === selectedPlaylistKey) || null,
    [playlists, selectedPlaylistKey]
  );

  useEffect(() => {
    if (selectedPlaylistKey && !activePlaylist) {
      setSelectedPlaylistKey(null);
    }
  }, [selectedPlaylistKey, activePlaylist]);

  const completedCount = downloads.filter(d => d.status === 'completed').length;
  const activeCount = downloads.filter(
    d => d.status === 'downloading' || d.status === 'detecting'
  ).length;
  const queuedCount = downloads.filter(d => d.status === 'queued').length;
  const recoverableCount = downloads.filter(
    d => d.status === 'error' || d.status === 'paused'
  ).length;

  const progressRatio =
    downloads.length > 0 ? Math.round((completedCount / downloads.length) * 100) : 0;

  return (
    <div className="space-y-6 pb-24">
      {/* Clean Editorial Header with Inline Progress & Grouped Actions */}
      <div className="border-b border-white/[0.08] pb-5 space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4">
          <div className="space-y-1">
            <h1 className="font-display text-2xl sm:text-3xl font-extrabold text-white tracking-tight">
              Hors-ligne
            </h1>
            <p className="text-xs sm:text-sm text-white/60 tabular-nums">
              {playlists.length} {playlists.length > 1 ? 'playlists' : 'playlist'} ·{' '}
              {completedCount} {completedCount > 1 ? 'épisodes prêts' : 'épisode prêt'}
              {(activeCount > 0 || queuedCount > 0) &&
                ` · ${activeCount}/2 en cours · ${queuedCount} en attente`}
            </p>
          </div>

          <div className="flex items-center gap-2 self-start sm:self-end">
            {onResumeAll && recoverableCount > 0 && (
              <button
                type="button"
                onClick={() => onResumeAll()}
                className="min-h-[40px] px-4 rounded-xl bg-[var(--as-surface)] hover:bg-white/10 border border-white/[0.1] text-white text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer whitespace-nowrap"
              >
                <RotateCcw className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                <span>Reprendre · {recoverableCount}</span>
              </button>
            )}
            {transferEnabled && (
              <button
                type="button"
                onClick={() => setShowTransferModal(true)}
                className="min-h-[40px] px-4 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold inline-flex items-center gap-2 transition-colors cursor-pointer whitespace-nowrap"
              >
                <Share2 className="w-4 h-4" />
                <span>Transférer</span>
              </button>
            )}
          </div>
        </div>

        {downloads.length > 0 && (
          <div className="flex items-center gap-3 max-w-md">
            <div className="flex-1 h-1.5 bg-white/10 rounded-full overflow-hidden">
              <div
                className="h-full bg-[#FB7185] rounded-full transition-all duration-300"
                style={{ width: `${Math.max(4, progressRatio)}%` }}
              />
            </div>
            <span className="text-xs font-semibold text-white/65 tabular-nums shrink-0">
              {completedCount}/{downloads.length}
            </span>
          </div>
        )}
      </div>

      {transferEnabled && showTransferModal && (
        <TransferModal downloads={downloads} onClose={() => setShowTransferModal(false)} />
      )}

      {downloads.length === 0 ? (
        <div className="text-center py-20 bg-[var(--as-surface)]/70 rounded-2xl border border-white/[0.08] space-y-2">
          <Download className="w-9 h-9 text-white/40 mx-auto" />
          <p className="font-display text-white font-semibold text-lg">
            Aucune playlist hors-ligne
          </p>
          <p className="text-white/55 text-sm max-w-md mx-auto">
            Téléchargez un épisode ou une saison depuis le catalogue pour le regarder sans connexion.
          </p>
        </div>
      ) : !activePlaylist ? (
        <div
          data-testid="downloads-playlists"
          className="grid grid-cols-1 md:grid-cols-2 gap-4"
        >
          {playlists.map(playlist => {
            const firstCompleted = playlist.items.find(i => i.status === 'completed');
            const playlistRecoverable = playlist.errorCount + playlist.pausedCount;
            const monogram = playlist.title.trim().slice(0, 2).toUpperCase() || 'AN';

            return (
              <div
                key={playlist.key}
                role="button"
                tabIndex={0}
                onClick={() => setSelectedPlaylistKey(playlist.key)}
                onKeyDown={e => {
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    setSelectedPlaylistKey(playlist.key);
                  }
                }}
                className="group bg-[var(--as-surface)]/80 hover:border-white/25 border border-white/[0.08] rounded-2xl p-4 sm:p-5 flex items-center gap-4 transition-all cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)]"
              >
                <div className="w-14 h-16 rounded-xl bg-black/30 flex flex-col items-center justify-center shrink-0">
                  <span className="font-display font-bold text-base text-[#FB7185]">
                    {monogram}
                  </span>
                  <span className="text-[10px] font-medium text-white/55 tabular-nums">
                    {playlist.items.length} ép.
                  </span>
                </div>

                <div className="flex-1 min-w-0 space-y-1.5">
                  <h3 className="font-display font-bold text-white text-base sm:text-lg truncate">
                    {playlist.title}
                  </h3>
                  <div className="flex items-center gap-1.5 flex-wrap text-xs tabular-nums text-white/60">
                    <span className="text-emerald-400 font-medium">
                      {playlist.completedCount}/{playlist.items.length} prêts
                    </span>
                    {playlist.activeCount > 0 && (
                      <>
                        <span aria-hidden="true">·</span>
                        <span className="text-amber-300 inline-flex items-center gap-1">
                          <Loader2 className="w-3 h-3 animate-spin" />
                          {playlist.activeCount} en cours
                        </span>
                      </>
                    )}
                    {playlist.queuedCount > 0 && (
                      <>
                        <span aria-hidden="true">·</span>
                        <span className="text-sky-400">{playlist.queuedCount} en attente</span>
                      </>
                    )}
                    {playlist.errorCount > 0 && (
                      <>
                        <span aria-hidden="true">·</span>
                        <span className="text-rose-400">{playlist.errorCount} erreur</span>
                      </>
                    )}
                  </div>
                  <div className="w-full h-1 bg-white/10 rounded-full overflow-hidden">
                    <div
                      className="h-full bg-[#FB7185] rounded-full transition-all duration-300"
                      style={{
                        width: `${playlist.items.length === 0 ? 0 : Math.max(4, playlist.progressRatio)}%`
                      }}
                    />
                  </div>
                </div>

                {/* Single contextual action + chevron (reduced from 3 buttons to 1!) */}
                <div className="flex items-center gap-2 shrink-0">
                  {firstCompleted ? (
                    <button
                      type="button"
                      onClick={e => {
                        e.stopPropagation();
                        onPlayOffline(firstCompleted);
                      }}
                      aria-label={`Lire ${playlist.title}`}
                      className="min-h-[38px] px-3.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer"
                    >
                      <Play className="w-3.5 h-3.5 fill-current" />
                      <span>Lire</span>
                    </button>
                  ) : onResumeAll && playlistRecoverable > 0 ? (
                    <button
                      type="button"
                      onClick={e => {
                        e.stopPropagation();
                        onResumeAll(playlist.items.map(i => i.id));
                      }}
                      aria-label={`Reprendre ${playlist.title}`}
                      className="min-h-[38px] px-3.5 rounded-xl bg-white/10 hover:bg-white/15 text-white text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer"
                    >
                      <RotateCcw className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                      <span>Reprendre</span>
                    </button>
                  ) : null}
                  <ChevronRight className="w-4 h-4 text-white/40 group-hover:text-white transition-colors" />
                </div>
              </div>
            );
          })}
        </div>
      ) : (
        <div className="space-y-5">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
            <div className="flex items-center gap-3 min-w-0">
              <button
                type="button"
                onClick={() => setSelectedPlaylistKey(null)}
                className="w-10 h-10 rounded-xl bg-[var(--as-surface)]/80 hover:bg-white/10 border border-white/[0.08] text-white flex items-center justify-center transition-colors cursor-pointer shrink-0"
                aria-label="Retour aux playlists"
              >
                <ArrowLeft className="w-4 h-4" />
              </button>
              <div className="min-w-0">
                <h2 className="font-display text-xl font-bold text-white truncate">
                  {activePlaylist.title}
                </h2>
                <p className="text-xs text-white/55 tabular-nums">
                  {activePlaylist.completedCount} / {activePlaylist.items.length} épisode(s) prêt(s)
                </p>
              </div>
            </div>

            <div className="flex items-center gap-2 flex-wrap">
              {onResumeAll && activePlaylist.errorCount + activePlaylist.pausedCount > 0 && (
                <button
                  type="button"
                  onClick={() => onResumeAll(activePlaylist.items.map(i => i.id))}
                  className="bg-[var(--as-surface)] hover:bg-white/10 border border-white/[0.1] text-white px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer"
                >
                  <RotateCcw className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                  <span>
                    Reprendre ({activePlaylist.errorCount + activePlaylist.pausedCount})
                  </span>
                </button>
              )}
              {(() => {
                const firstReady = activePlaylist.items.find(i => i.status === 'completed');
                if (!firstReady) return null;
                return (
                  <button
                    type="button"
                    onClick={() => onPlayOffline(firstReady)}
                    className="bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer"
                  >
                    <Play className="w-3.5 h-3.5 fill-current" />
                    <span>Lire</span>
                  </button>
                );
              })()}
            </div>
          </div>

          <div
            data-testid="downloads-list"
            className="divide-y divide-white/[0.07] bg-[var(--as-surface)]/75 border border-white/[0.08] rounded-2xl overflow-hidden"
          >
            {activePlaylist.items.map(item => {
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
                ? 'Détection… (0%)'
                : isDownloading
                ? item.progress > 0
                  ? `Téléchargement ${item.progress}%`
                  : 'Connexion…'
                : isPreDetecting
                ? 'Pré-détection…'
                : isPreReady
                ? `Flux prêt${item.resolvedServerName ? ` (${item.resolvedServerName})` : ''}`
                : isQueued
                ? 'En attente'
                : isPaused
                ? `En pause · ${item.progress}%`
                : item.statusMessage || 'Échec';

              const statusColor = isCompleted
                ? 'text-emerald-400'
                : isError
                ? 'text-rose-400'
                : isPreReady
                ? 'text-sky-400'
                : isWaitingBytes || isQueued
                ? 'text-amber-300'
                : 'text-white/60';

              const displayLanguage = item.resolvedLanguage || item.language || null;
              const metaParts = [
                displayLanguage,
                item.quality || null,
                item.fileSize || null
              ].filter(Boolean);

              return (
                <div
                  key={item.id}
                  className="p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-4 hover:bg-white/[0.03] transition-colors"
                >
                  <div className="flex items-center gap-3.5 min-w-0 flex-1">
                    <div className="w-11 h-14 rounded-lg bg-black/30 flex items-center justify-center shrink-0">
                      <span className="font-display font-bold text-xs text-[#FB7185]">
                        {monogram}
                      </span>
                    </div>
                    <div className="space-y-1 flex-1 min-w-0">
                      <div
                        className={`flex items-center gap-1.5 text-xs font-medium tabular-nums flex-wrap ${statusColor}`}
                      >
                        {(isCompleted || isPreReady) && (
                          <CheckCircle2 className="w-3.5 h-3.5 shrink-0" />
                        )}
                        {(isDetecting || isDownloading || isPreDetecting) && (
                          <Loader2 className="w-3.5 h-3.5 animate-spin shrink-0" />
                        )}
                        {isQueued && !isPreDetecting && !isPreReady && (
                          <Clock className="w-3.5 h-3.5 shrink-0" />
                        )}
                        <span>{statusText}</span>
                        {metaParts.length > 0 && (
                          <span className="text-white/45 font-normal">
                            · {metaParts.join(' · ')}
                          </span>
                        )}
                      </div>

                      <h4 className="font-display font-semibold text-white text-sm sm:text-base truncate">
                        {item.seasonNumber && item.episodeNumber
                          ? `Saison ${item.seasonNumber} · Épisode ${item.episodeNumber}`
                          : item.title}
                      </h4>

                      {!isCompleted && (
                        <div className="w-full max-w-sm h-1 bg-white/10 rounded-full overflow-hidden mt-1">
                          {isWaitingBytes || isPreDetecting ? (
                            <div className="h-full w-1/3 bg-[#FB7185]/80 animate-pulse rounded-full" />
                          ) : (
                            <div
                              className={`h-full transition-all duration-300 ${
                                isPaused
                                  ? 'bg-zinc-500'
                                  : isPreReady
                                  ? 'bg-sky-500/80'
                                  : 'bg-[#E11D48]'
                              }`}
                              style={{
                                width: `${
                                  isPreReady && item.progress === 0 ? 8 : item.progress
                                }%`
                              }}
                            />
                          )}
                        </div>
                      )}
                    </div>
                  </div>

                  <div className="flex items-center gap-2 self-end sm:self-center shrink-0">
                    {isCompleted ? (
                      <button
                        type="button"
                        onClick={() => onPlayOffline(item)}
                        aria-label={`Regarder ${item.title} ${item.episodeTitle || ''}`}
                        className="bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-1.5 transition-colors cursor-pointer"
                      >
                        <Play className="w-3.5 h-3.5 fill-current" />
                        <span>Regarder</span>
                      </button>
                    ) : (
                      <button
                        type="button"
                        onClick={() => onTogglePauseResume(item.id)}
                        aria-label={
                          isPaused
                            ? `Reprendre ${item.episodeTitle}`
                            : `Mettre en pause ${item.episodeTitle}`
                        }
                        className="bg-white/[0.08] hover:bg-white/15 text-white px-4 py-2 rounded-xl text-xs font-semibold flex items-center gap-1.5 transition-colors cursor-pointer"
                      >
                        {isPaused ? (
                          <>
                            <Play className="w-3.5 h-3.5 fill-current" />
                            <span>Reprendre</span>
                          </>
                        ) : (
                          <>
                            <Pause className="w-3.5 h-3.5" />
                            <span>Pause</span>
                          </>
                        )}
                      </button>
                    )}

                    <button
                      type="button"
                      onClick={() => onDeleteDownload(item.id)}
                      aria-label={`Supprimer ${item.title} ${item.episodeTitle || ''}`}
                      className="w-9 h-9 rounded-xl text-white/50 hover:text-rose-300 hover:bg-white/[0.06] flex items-center justify-center transition-colors cursor-pointer"
                    >
                      <Trash2 className="w-4 h-4" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
};
