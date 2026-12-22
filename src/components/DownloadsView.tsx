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
  ListVideo,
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
}

export const DownloadsView: React.FC<DownloadsViewProps> = ({
  downloads,
  onPlayOffline,
  onTogglePauseResume,
  onDeleteDownload,
  onResumeAll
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
    <div className="space-y-8 pb-24">
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-6 md:p-8 flex flex-col md:flex-row items-start md:items-center justify-between gap-6 shadow-lg">
        <div className="space-y-2">
          <p className="text-xs font-semibold text-[var(--as-gold)] tracking-wide">
            Mode Hors-ligne
          </p>
          <h2 className="font-display text-2xl md:text-3xl font-extrabold text-[var(--as-surface-text)]">
            Mes Playlists Hors-ligne
          </h2>
          <p className="text-[var(--as-surface-text)]/80 text-sm max-w-xl">
            Chaque animé est classé dans sa propre playlist pour regarder vos épisodes sans connexion.
          </p>
          <p className="text-xs text-[var(--as-surface-text)]/75 tabular-nums pt-1">
            {playlists.length} {playlists.length > 1 ? 'playlists' : 'playlist'} ·{' '}
            {completedCount} {completedCount > 1 ? 'épisodes prêts' : 'épisode prêt'}
            {(activeCount > 0 || queuedCount > 0) &&
              ` · ${activeCount}/2 en cours · ${queuedCount} en attente`}
          </p>
          <div className="pt-2">
            <button
              type="button"
              onClick={() => setShowTransferModal(true)}
              className="min-h-[42px] px-5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
            >
              <Share2 className="w-4 h-4" />
              <span>Transférer</span>
            </button>
          </div>
        </div>

        <div className="bg-[var(--as-surface-muted)] border border-white/10 rounded-2xl p-4 w-full md:w-72 space-y-2.5">
          <div className="flex items-center justify-between text-xs">
            <span className="text-[var(--as-surface-text)]/75 font-medium">Progression hors-ligne</span>
            <span className="text-[var(--as-surface-text)] font-semibold tabular-nums">
              {completedCount} / {downloads.length}
            </span>
          </div>
          <div className="w-full h-2 bg-black/35 rounded-full overflow-hidden">
            <div
              className="h-full bg-[var(--as-gold)] rounded-full transition-all duration-300"
              style={{ width: `${downloads.length === 0 ? 0 : Math.max(4, progressRatio)}%` }}
            />
          </div>
        </div>
      </div>

      {showTransferModal && (
        <TransferModal downloads={downloads} onClose={() => setShowTransferModal(false)} />
      )}

      {downloads.length === 0 ? (
        <div className="text-center py-20 bg-[var(--as-surface)] text-[var(--as-surface-text)] rounded-[28px] border border-white/10 shadow-lg">
          <Download className="w-10 h-10 text-[var(--as-gold)] mx-auto mb-3" />
          <p className="font-display text-[var(--as-surface-text)] font-semibold text-lg">
            Aucune playlist hors-ligne pour le moment
          </p>
          <p className="text-[var(--as-surface-text)]/75 text-sm mt-1">
            Explorez le catalogue et téléchargez un épisode ou une saison entière pour créer sa playlist.
          </p>
        </div>
      ) : !activePlaylist ? (
        <div>
          <div className="flex items-center justify-between gap-4 mb-5 flex-wrap">
            <div className="flex items-center gap-2.5">
              <ListVideo className="w-5 h-5 text-[var(--as-gold)]" />
              <h3 className="font-display text-xl font-bold text-[var(--as-text)]">
                Playlists par animé ({playlists.length})
              </h3>
            </div>
            {onResumeAll && recoverableCount > 0 && (
              <button
                type="button"
                onClick={() => onResumeAll()}
                className="bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer"
              >
                <RotateCcw className="w-3.5 h-3.5" />
                <span>Tout reprendre ({recoverableCount})</span>
              </button>
            )}
          </div>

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
                  onClick={() => setSelectedPlaylistKey(playlist.key)}
                  className="bg-[var(--as-surface)] text-[var(--as-surface-text)] hover:border-[var(--as-gold)]/50 border border-white/10 rounded-[26px] p-5 flex flex-col justify-between gap-4 transition-colors cursor-pointer shadow-lg"
                >
                  <div className="flex items-start gap-4">
                    <div className="w-16 h-20 rounded-2xl border border-white/10 bg-[var(--as-surface-muted)] flex flex-col items-center justify-center shrink-0 gap-1">
                      <span className="font-display font-bold text-base text-[var(--as-gold)]">
                        {monogram}
                      </span>
                      <span className="text-[10px] font-semibold text-[var(--as-surface-text)]/75 tabular-nums">
                        {playlist.items.length} ép.
                      </span>
                    </div>

                    <div className="flex-1 min-w-0 space-y-1.5">
                      <div className="flex items-center gap-2 text-[11px] font-semibold text-[var(--as-gold)]">
                        <ListVideo className="w-3.5 h-3.5 shrink-0" />
                        <span>Playlist</span>
                      </div>
                      <h4 className="font-display font-bold text-[var(--as-surface-text)] text-lg truncate">
                        {playlist.title}
                      </h4>
                      <div className="flex items-center gap-2 flex-wrap text-xs tabular-nums">
                        <span className="text-emerald-400 font-medium">
                          {playlist.completedCount}/{playlist.items.length} prêt(s)
                        </span>
                        {playlist.activeCount > 0 && (
                          <span className="text-amber-300 font-medium flex items-center gap-1">
                            <Loader2 className="w-3 h-3 animate-spin" />
                            {playlist.activeCount} en cours
                          </span>
                        )}
                        {playlist.queuedCount > 0 && (
                          <span className="text-sky-400 font-medium">
                            {playlist.queuedCount} en attente
                          </span>
                        )}
                        {playlist.errorCount > 0 && (
                          <span className="text-rose-400 font-medium">
                            {playlist.errorCount} erreur(s)
                          </span>
                        )}
                      </div>

                      <div className="w-full h-1.5 bg-black/35 rounded-full overflow-hidden pt-0">
                        <div
                          className="h-full bg-[var(--as-gold)] rounded-full transition-all duration-300"
                          style={{
                            width: `${
                              playlist.items.length === 0
                                ? 0
                                : Math.max(4, playlist.progressRatio)
                            }%`
                          }}
                        />
                      </div>
                    </div>
                  </div>

                  <div className="flex items-center justify-end gap-2.5 pt-1">
                    {onResumeAll && playlistRecoverable > 0 && (
                      <button
                        type="button"
                        onClick={e => {
                          e.stopPropagation();
                          onResumeAll(playlist.items.map(i => i.id));
                        }}
                        className="bg-[var(--as-surface-muted)] hover:bg-white/10 border border-white/10 text-[var(--as-surface-text)] px-3.5 py-2 rounded-full text-xs font-semibold flex items-center gap-1.5 transition-colors cursor-pointer"
                      >
                        <RotateCcw className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                        <span>Reprendre ({playlistRecoverable})</span>
                      </button>
                    )}

                    {firstCompleted && (
                      <button
                        type="button"
                        onClick={e => {
                          e.stopPropagation();
                          onPlayOffline(firstCompleted);
                        }}
                        className="bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-1.5 transition-colors cursor-pointer"
                      >
                        <Play className="w-3.5 h-3.5 fill-current" />
                        <span>Lire</span>
                      </button>
                    )}

                    <button
                      type="button"
                      onClick={e => {
                        e.stopPropagation();
                        setSelectedPlaylistKey(playlist.key);
                      }}
                      className="bg-[var(--as-surface-muted)] hover:bg-white/10 border border-white/10 text-[var(--as-surface-text)]/90 px-3.5 py-2 rounded-full text-xs font-semibold flex items-center gap-1 transition-colors cursor-pointer"
                    >
                      <span>Ouvrir</span>
                      <ChevronRight className="w-3.5 h-3.5" />
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      ) : (
        <div className="space-y-5">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
            <div className="flex items-center gap-3 min-w-0">
              <button
                type="button"
                onClick={() => setSelectedPlaylistKey(null)}
                className="p-2.5 rounded-full bg-[var(--as-surface)] hover:bg-[var(--as-pill-hover)] border border-white/10 text-[var(--as-surface-text)] transition-colors cursor-pointer shrink-0"
                aria-label="Retour aux playlists"
              >
                <ArrowLeft className="w-4 h-4" />
              </button>
              <div className="min-w-0">
                <p className="text-[11px] font-semibold text-[var(--as-gold)]">
                  Playlist Hors-ligne
                </p>
                <h3 className="font-display text-xl font-bold text-[var(--as-text)] truncate">
                  {activePlaylist.title}
                </h3>
                <p className="text-xs text-[var(--as-text)]/75 tabular-nums">
                  {activePlaylist.completedCount} / {activePlaylist.items.length} épisode(s) prêt(s)
                </p>
              </div>
            </div>

            <div className="flex items-center gap-2.5 flex-wrap">
              {onResumeAll && activePlaylist.errorCount + activePlaylist.pausedCount > 0 && (
                <button
                  type="button"
                  onClick={() => onResumeAll(activePlaylist.items.map(i => i.id))}
                  className="bg-[var(--as-surface)] hover:bg-[var(--as-pill-hover)] border border-white/10 text-[var(--as-surface-text)] px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer"
                >
                  <RotateCcw className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                  <span>
                    Tout reprendre ({activePlaylist.errorCount + activePlaylist.pausedCount})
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
                    className="bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-4 py-2 rounded-full text-xs font-semibold flex items-center gap-2 transition-colors cursor-pointer"
                  >
                    <Play className="w-3.5 h-3.5 fill-current" />
                    <span>Lire la playlist</span>
                  </button>
                );
              })()}
            </div>
          </div>

          <div data-testid="downloads-list" className="space-y-3">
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

              const displayLanguage = item.resolvedLanguage || item.language || null;
              const metaParts = [
                displayLanguage,
                item.quality || null,
                item.fileSize || null
              ].filter(Boolean);

              return (
                <div
                  key={item.id}
                  className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[24px] p-4 md:p-5 flex flex-col md:flex-row items-start md:items-center justify-between gap-4 shadow"
                >
                  <div className="flex items-center gap-4 w-full md:w-auto flex-1 min-w-0">
                    <div className="w-14 h-20 rounded-2xl border border-white/10 bg-[var(--as-surface-muted)] flex items-center justify-center shrink-0">
                      <span className="font-display font-bold text-sm text-[var(--as-gold)]">
                        {monogram}
                      </span>
                    </div>
                    <div className="space-y-1 flex-1 min-w-0">
                      <div
                        className={`flex items-center gap-2 text-xs font-semibold tabular-nums flex-wrap ${statusColor}`}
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
                          <span className="text-zinc-400 font-normal">
                            · {metaParts.join(' · ')}
                          </span>
                        )}
                        {item.detectedQualities && item.detectedQualities.length > 0 && (
                          <span className="inline-flex items-center gap-1 ml-1">
                            {item.detectedQualities.map(q => (
                              <span
                                key={`${item.id}-dq-${q}`}
                                className="px-1.5 py-0.5 rounded bg-[var(--as-surface-muted)] border border-white/10 text-[10px] font-bold text-[var(--as-surface-text)]"
                              >
                                {q}
                              </span>
                            ))}
                          </span>
                        )}
                      </div>

                      <h4 className="font-display font-bold text-[var(--as-surface-text)] text-base truncate">
                        {item.seasonNumber && item.episodeNumber
                          ? `Saison ${item.seasonNumber} · Épisode ${item.episodeNumber}`
                          : item.title}
                      </h4>
                      <p className="text-xs text-[var(--as-surface-text)]/70 truncate tabular-nums">
                        {item.episodeTitle || item.title}
                      </p>

                      {!isCompleted && (
                        <div className="w-full max-w-md h-1.5 bg-zinc-900 rounded-full overflow-hidden mt-1.5">
                          {isWaitingBytes || isPreDetecting ? (
                            <div className="h-full w-1/3 bg-rose-600/80 animate-pulse rounded-full" />
                          ) : (
                            <div
                              className={`h-full transition-all duration-300 ${
                                isPaused
                                  ? 'bg-zinc-500'
                                  : isPreReady
                                  ? 'bg-sky-500/70'
                                  : 'bg-rose-600'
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

                  <div className="flex items-center gap-2.5 w-full md:w-auto justify-end shrink-0">
                    {isCompleted ? (
                      <button
                        type="button"
                        onClick={() => onPlayOffline(item)}
                        aria-label={`Regarder ${item.title} ${item.episodeTitle || ''}`}
                        className="flex-1 md:flex-initial bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] px-5 py-2.5 rounded-full text-xs font-semibold flex items-center justify-center gap-2 transition-colors cursor-pointer"
                      >
                        <Play className="w-4 h-4 fill-current" />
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
                        className="flex-1 md:flex-initial bg-[var(--as-surface-muted)] hover:bg-white/10 border border-white/15 text-[var(--as-surface-text)] px-4 py-2.5 rounded-full text-xs font-semibold flex items-center justify-center gap-2 transition-colors cursor-pointer"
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
                      className="p-2.5 rounded-full bg-[var(--as-surface-muted)] border border-white/10 text-[var(--as-surface-text)]/70 hover:text-rose-300 transition-colors cursor-pointer"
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
