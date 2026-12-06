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
  maxConcurrent: number = 2
): DownloadItem[] {
  let activeCount = items.filter(
    i => i.status === 'downloading' || i.status === 'detecting'
  ).length;

  return items.map(item => {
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
