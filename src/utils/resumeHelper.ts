import { GroupedEpisode, GroupedWork, PlaybackProgress } from '../types';

export interface ResumeWorkItem {
  work: GroupedWork;
  episode?: GroupedEpisode;
  seasonNumber: number;
  episodeNumber: number;
  progress: PlaybackProgress;
  percent: number;
}

export function parseEpisodeKeyParts(
  episodeKey: string
): { workGroupPrefix: string; inferredWorkId: string; season: number; episode: number } | null {
  const match = episodeKey.match(/^(.*)::S(\d+)E(\d+)$/i);
  if (!match) return null;
  const workGroupPrefix = match[1];
  const season = parseInt(match[2], 10);
  const episode = parseInt(match[3], 10);
  if (!Number.isFinite(season) || !Number.isFinite(episode)) return null;
  const inferredWorkId = `work-${workGroupPrefix.replace(/[^a-z0-9]+/g, '-')}`;
  return { workGroupPrefix, inferredWorkId, season, episode };
}

export function resolveResumeItems(
  progressMap: Record<string, PlaybackProgress>,
  catalogWorks: GroupedWork[],
  enrichedLookup: Map<string, GroupedWork>,
  maxItems = 12
): ResumeWorkItem[] {
  const entries = Object.values(progressMap || {})
    .filter(p => p && typeof p.episodeKey === 'string' && p.positionSec > 3)
    .sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));

  if (entries.length === 0 || catalogWorks.length === 0) return [];

  const workById = new Map<string, GroupedWork>();
  const epLookup = new Map<string, { work: GroupedWork; ep: GroupedEpisode }>();

  for (const w of catalogWorks) {
    const merged = enrichedLookup.get(w.id);
    const work = merged
      ? {
          ...w,
          poster_url: merged.poster_url || w.poster_url,
          backdrop_url: merged.backdrop_url || w.backdrop_url
        }
      : w;
    workById.set(work.id, work);
    for (const ep of work.episodes) {
      epLookup.set(ep.key, { work, ep });
    }
  }

  const seenWorkIds = new Set<string>();
  const results: ResumeWorkItem[] = [];

  for (const progress of entries) {
    if (results.length >= maxItems) break;

    const directHit = epLookup.get(progress.episodeKey);
    const parsed = parseEpisodeKeyParts(progress.episodeKey);

    let matchedWork: GroupedWork | undefined = directHit?.work;
    let matchedEp: GroupedEpisode | undefined = directHit?.ep;

    if (!matchedWork && parsed) {
      matchedWork = workById.get(parsed.inferredWorkId);
      if (!matchedWork) {
        const titleSlug = parsed.workGroupPrefix.split('::')[1]?.trim().toLowerCase();
        if (titleSlug) {
          const foundRaw = catalogWorks.find(
            w => w.titre_serie.trim().toLowerCase() === titleSlug
          );
          if (foundRaw) {
            matchedWork = workById.get(foundRaw.id) || foundRaw;
          }
        }
      }
      if (matchedWork && !matchedEp) {
        matchedEp = matchedWork.episodes.find(
          e => e.saison === parsed.season && e.episode === parsed.episode
        );
      }
    }

    if (!matchedWork || seenWorkIds.has(matchedWork.id)) continue;

    seenWorkIds.add(matchedWork.id);
    const duration = progress.durationSec > 0 ? progress.durationSec : 0;
    const percent =
      duration > 0 ? Math.min(100, Math.max(2, Math.round((progress.positionSec / duration) * 100))) : 15;

    results.push({
      work: matchedWork,
      episode: matchedEp,
      seasonNumber: matchedEp?.saison ?? parsed?.season ?? 1,
      episodeNumber: matchedEp?.episode ?? parsed?.episode ?? 1,
      progress,
      percent
    });
  }

  return results;
}
