import { DownloadItem, GroupedEpisode, MergedLecteur } from '../types';
import { getLanguagePriority } from './catalogLogic';

/**
 * Construit la chaîne de bascule automatique (failover) pour un épisode :
 * 1. Le lecteur sélectionné en premier (s'il est actif)
 * 2. Les autres lecteurs actifs de la MÊME langue
 * 3. Les autres lecteurs actifs triés par priorité de langue puis nom_serveur
 */
export function resolveFallbackChain(
  episode: GroupedEpisode,
  primaryLecteur: MergedLecteur
): MergedLecteur[] {
  const activeLecteurs = episode.lecteurs.filter(l => l.statut === 'actif');
  const others = activeLecteurs.filter(l => l.id !== primaryLecteur.id);

  const sameLanguage = others.filter(l => l.langue === primaryLecteur.langue);
  const otherLanguages = others
    .filter(l => l.langue !== primaryLecteur.langue)
    .sort((a, b) => {
      const langDiff = getLanguagePriority(a.langue) - getLanguagePriority(b.langue);
      if (langDiff !== 0) return langDiff;
      return a.nom_serveur.localeCompare(b.nom_serveur, 'fr', { sensitivity: 'base' });
    });

  const chain: MergedLecteur[] = [];
  if (primaryLecteur.statut === 'actif') {
    chain.push(primaryLecteur);
  }
  chain.push(...sameLanguage, ...otherLanguages);
  return chain;
}

/**
 * Sélectionne immédiatement le 1er lecteur disponible pour un épisode
 * (en priorité un lecteur actif avec une URL valide).
 */
export function pickInitialLecteur(episode: GroupedEpisode): MergedLecteur | null {
  const activeWithUrl = episode.lecteurs.find(
    l => l.statut === 'actif' && l.url_iframe.trim().length > 0
  );
  if (activeWithUrl) return activeWithUrl;
  const active = episode.lecteurs.find(l => l.statut === 'actif');
  if (active) return active;
  return episode.lecteurs.find(l => l.url_iframe.trim().length > 0) || episode.lecteurs[0] || null;
}

/**
 * Retourne le lecteur actif suivant dans la liste lorsqu'un lecteur échoue.
 */
export function pickNextLecteur(
  episode: GroupedEpisode,
  currentLecteurId?: string | null
): MergedLecteur | null {
  const candidates = episode.lecteurs.filter(
    l => l.statut === 'actif' && l.url_iframe.trim().length > 0
  );
  if (candidates.length === 0) return null;
  if (!currentLecteurId) return candidates[0];
  const idx = candidates.findIndex(l => l.id === currentLecteurId);
  if (idx < 0) return candidates[0];
  if (candidates.length === 1) return null;
  return candidates[(idx + 1) % candidates.length];
}

/**
 * Fait progresser la file d'attente de téléchargements en respectant
 * la limite stricte de téléchargements simultanés (par défaut 2 max).
 */
export function advanceDownloadQueue(
  items: DownloadItem[],
  maxConcurrent: number = 2,
  progressStep: number = 25
): DownloadItem[] {
  let activeCount = items.filter(item => item.status === 'downloading').length;

  // 1. Avancer les téléchargements actifs
  const updated = items.map(item => {
    if (item.status !== 'downloading') return item;
    const nextProgress = Math.min(100, item.progress + progressStep);
    if (nextProgress >= 100) {
      activeCount = Math.max(0, activeCount - 1);
      return {
        ...item,
        progress: 100,
        status: 'completed' as const
      };
    }
    return {
      ...item,
      progress: nextProgress
    };
  });

  // 2. Promouvoir les éléments 'queued' jusqu'à atteindre maxConcurrent
  return updated.map(item => {
    if (item.status === 'queued' && activeCount < maxConcurrent) {
      activeCount++;
      return {
        ...item,
        status: 'downloading' as const,
        progress: Math.max(5, item.progress)
      };
    }
    return item;
  });
}

export function togglePauseResumeDownload(
  items: DownloadItem[],
  id: string,
  maxConcurrent: number = 2
): DownloadItem[] {
  const activeCount = items.filter(
    i => (i.status === 'downloading' || i.status === 'detecting') && i.id !== id
  ).length;

  return items.map(item => {
    if (item.id !== id) return item;
    if (item.status === 'detecting' || item.status === 'downloading' || item.status === 'queued') {
      return {
        ...item,
        status: 'paused' as const,
        statusMessage: undefined,
        preDetectStatus: item.preDetectStatus === 'detecting' ? 'idle' : item.preDetectStatus
      };
    }
    if (item.status === 'paused' || item.status === 'error') {
      const hasReadyStream =
        item.status === 'paused' &&
        item.preDetectStatus === 'ready' &&
        Boolean(item.resolvedStreamUrl);
      const nextActiveStatus = hasReadyStream ? ('downloading' as const) : ('detecting' as const);
      return {
        ...item,
        statusMessage: undefined,
        preDetectStatus: item.status === 'error' ? ('idle' as const) : item.preDetectStatus,
        resolvedStreamUrl: item.status === 'error' ? undefined : item.resolvedStreamUrl,
        preDetectedAt: item.status === 'error' ? undefined : item.preDetectedAt,
        status: activeCount < maxConcurrent ? nextActiveStatus : ('queued' as const)
      };
    }
    return item;
  });
}

export function resumeAllFailedOrPaused(
  items: DownloadItem[],
  maxConcurrent: number = 2,
  onlyIds?: Set<string>
): DownloadItem[] {
  let activeCount = items.filter(
    i => i.status === 'downloading' || i.status === 'detecting'
  ).length;

  return items.map(item => {
    if (onlyIds && !onlyIds.has(item.id)) {
      return item;
    }
    if (item.status !== 'error' && item.status !== 'paused') {
      return item;
    }
    const nextStatus = activeCount < maxConcurrent ? ('detecting' as const) : ('queued' as const);
    if (nextStatus === 'detecting') {
      activeCount++;
    }
    return {
      ...item,
      status: nextStatus,
      statusMessage: undefined,
      preDetectStatus: 'idle' as const,
      preDetectedAt: undefined,
      resolvedStreamUrl: undefined
    };
  });
}

export interface AnimePlaylistGroup {
  key: string;
  title: string;
  items: DownloadItem[];
  completedCount: number;
  activeCount: number;
  queuedCount: number;
  errorCount: number;
  pausedCount: number;
  progressRatio: number;
}

export function normalizePlaylistKey(title?: string | null): string {
  const cleaned = (title || '').trim().replace(/\s+/g, ' ').toLowerCase();
  return cleaned || 'anime';
}

export function groupDownloadsByAnimePlaylists(items: DownloadItem[]): AnimePlaylistGroup[] {
  const buckets = new Map<string, { title: string; items: DownloadItem[] }>();

  for (const item of items) {
    const displayTitle = item.title.trim() || 'Animé';
    const key = normalizePlaylistKey(displayTitle);
    const existing = buckets.get(key);
    if (existing) {
      existing.items.push(item);
    } else {
      buckets.set(key, { title: displayTitle, items: [item] });
    }
  }

  return Array.from(buckets.entries())
    .map(([key, bucket]) => {
      const sortedItems = [...bucket.items].sort((a, b) => {
        const sDiff = (a.seasonNumber ?? 1) - (b.seasonNumber ?? 1);
        if (sDiff !== 0) return sDiff;
        const eDiff = (a.episodeNumber ?? 0) - (b.episodeNumber ?? 0);
        if (eDiff !== 0) return eDiff;
        return (a.episodeTitle || a.id).localeCompare(b.episodeTitle || b.id, 'fr', {
          sensitivity: 'base'
        });
      });

      const completedCount = sortedItems.filter(i => i.status === 'completed').length;
      const activeCount = sortedItems.filter(
        i => i.status === 'downloading' || i.status === 'detecting'
      ).length;
      const queuedCount = sortedItems.filter(i => i.status === 'queued').length;
      const errorCount = sortedItems.filter(i => i.status === 'error').length;
      const pausedCount = sortedItems.filter(i => i.status === 'paused').length;
      const progressRatio =
        sortedItems.length > 0 ? Math.round((completedCount / sortedItems.length) * 100) : 0;

      return {
        key,
        title: bucket.title,
        items: sortedItems,
        completedCount,
        activeCount,
        queuedCount,
        errorCount,
        pausedCount,
        progressRatio
      };
    })
    .sort((a, b) => a.title.localeCompare(b.title, 'fr', { sensitivity: 'base' }));
}

/**
 * Retourne les prochains épisodes en file d'attente ('queued') devant être pré-détectés
 * (par défaut les 2 prochains épisodes en attente pendant le téléchargement des 2 premiers).
 */
export function getNextPreDetectCandidates(
  items: DownloadItem[],
  lookaheadCount: number = 2
): DownloadItem[] {
  const queuedWindow = items.filter(item => item.status === 'queued').slice(0, lookaheadCount);
  return queuedWindow.filter(
    item => !item.preDetectStatus || item.preDetectStatus === 'idle'
  );
}

/**
 * Sélectionne une plage continue d'épisodes (de l'épisode A à l'épisode B inclus),
 * triée par numéro d'épisode croissant et en ignorant les clés déjà téléchargées si fourni.
 */
export function selectEpisodeRange(
  episodes: GroupedEpisode[],
  fromEpisodeNum: number,
  toEpisodeNum: number,
  excludeKeys?: Set<string>
): GroupedEpisode[] {
  const minEp = Math.min(fromEpisodeNum, toEpisodeNum);
  const maxEp = Math.max(fromEpisodeNum, toEpisodeNum);
  return [...episodes]
    .filter(ep => ep.episode >= minEp && ep.episode <= maxEp && !excludeKeys?.has(ep.key))
    .sort((a, b) => a.episode - b.episode);
}

export function shouldOfferResume(positionSec: number, durationSec: number): boolean {
  if (!Number.isFinite(positionSec) || !Number.isFinite(durationSec) || durationSec <= 0) {
    return false;
  }
  return positionSec >= 5 && positionSec < durationSec - 10;
}

export function formatPlaybackTime(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  const hrs = Math.floor(safe / 3600);
  const mins = Math.floor((safe % 3600) / 60);
  const secs = safe % 60;
  const pad = (n: number) => n.toString().padStart(2, '0');
  if (hrs > 0) return `${hrs}:${pad(mins)}:${pad(secs)}`;
  return `${mins}:${pad(secs)}`;
}

export interface SwipeSeekPreview {
  deltaSec: number;
  targetSec: number;
  progressRatio: number;
}

export function computeSwipeSeekTarget(
  startSec: number,
  durationSec: number,
  deltaX: number,
  containerWidth: number,
  fullSweepSec: number = 90
): SwipeSeekPreview {
  const safeDuration = Number.isFinite(durationSec) && durationSec > 0 ? durationSec : 0;
  const safeStart = Number.isFinite(startSec) ? Math.max(0, startSec) : 0;
  const safeWidth = Math.max(1, Number.isFinite(containerWidth) ? containerWidth : 1);
  const rawDelta = (deltaX / safeWidth) * fullSweepSec;
  const maxTarget = safeDuration > 1 ? safeDuration - 1 : safeDuration;
  const unclampedTarget = safeStart + rawDelta;
  const targetSec = Math.max(0, safeDuration > 0 ? Math.min(maxTarget, unclampedTarget) : 0);
  const deltaSec = Math.round(targetSec - safeStart);
  const progressRatio = safeDuration > 0 ? Math.max(0, Math.min(1, targetSec / safeDuration)) : 0;
  return {
    deltaSec,
    targetSec,
    progressRatio
  };
}

