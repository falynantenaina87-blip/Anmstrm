import { GroupedWork } from '../types';

export const FAVORITES_STORAGE_KEY = 'animstream_favorites_v1';

export interface FavoriteWorkEntry {
  id: string;
  titre_serie: string;
  poster_url: string;
  backdrop_url: string;
  release_year: number;
  seasonsCount: number;
  addedAt: number;
}

export function loadFavoritesMap(storage?: Pick<Storage, 'getItem'>): Record<string, FavoriteWorkEntry> {
  try {
    const store = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
    if (!store) return {};
    const raw = store.getItem(FAVORITES_STORAGE_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw) as unknown;
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    const result: Record<string, FavoriteWorkEntry> = {};
    for (const [key, val] of Object.entries(parsed as Record<string, unknown>)) {
      if (!val || typeof val !== 'object') continue;
      const entry = val as Partial<FavoriteWorkEntry>;
      if (typeof entry.id !== 'string' || !entry.id) continue;
      result[key] = {
        id: entry.id,
        titre_serie: typeof entry.titre_serie === 'string' ? entry.titre_serie : 'Animé',
        poster_url: typeof entry.poster_url === 'string' ? entry.poster_url : '',
        backdrop_url: typeof entry.backdrop_url === 'string' ? entry.backdrop_url : '',
        release_year: typeof entry.release_year === 'number' ? entry.release_year : 0,
        seasonsCount: typeof entry.seasonsCount === 'number' ? entry.seasonsCount : 1,
        addedAt: typeof entry.addedAt === 'number' ? entry.addedAt : 0
      };
    }
    return result;
  } catch {
    return {};
  }
}

export function saveFavoritesMap(
  map: Record<string, FavoriteWorkEntry>,
  storage?: Pick<Storage, 'setItem'>
): void {
  try {
    const store = storage ?? (typeof localStorage !== 'undefined' ? localStorage : undefined);
    if (!store) return;
    store.setItem(FAVORITES_STORAGE_KEY, JSON.stringify(map));
  } catch {
    // Ignorer quota storage
  }
}

export function toggleFavoriteEntry(
  currentMap: Record<string, FavoriteWorkEntry>,
  work: Pick<GroupedWork, 'id' | 'titre_serie' | 'poster_url' | 'backdrop_url' | 'release_year' | 'seasons'>,
  now = Date.now()
): { nextMap: Record<string, FavoriteWorkEntry>; isFavorite: boolean } {
  if (currentMap[work.id]) {
    const nextMap = { ...currentMap };
    delete nextMap[work.id];
    return { nextMap, isFavorite: false };
  }
  const nextMap: Record<string, FavoriteWorkEntry> = {
    ...currentMap,
    [work.id]: {
      id: work.id,
      titre_serie: work.titre_serie,
      poster_url: work.poster_url || '',
      backdrop_url: work.backdrop_url || work.poster_url || '',
      release_year: work.release_year || 0,
      seasonsCount: Math.max(1, work.seasons?.length || 1),
      addedAt: now
    }
  };
  return { nextMap, isFavorite: true };
}

export function resolveFavoriteWorks(
  favoritesMap: Record<string, FavoriteWorkEntry>,
  catalogWorks: GroupedWork[],
  enrichedLookup: Map<string, GroupedWork>
): GroupedWork[] {
  const catalogById = new Map(catalogWorks.map(w => [w.id, w]));
  return Object.values(favoritesMap)
    .sort((a, b) => b.addedAt - a.addedAt)
    .map(fav => {
      const enriched = enrichedLookup.get(fav.id);
      const fromCatalog = catalogById.get(fav.id);
      const base = enriched || fromCatalog;
      if (base) {
        return {
          ...base,
          poster_url: base.poster_url || fav.poster_url,
          backdrop_url: base.backdrop_url || fav.backdrop_url || fav.poster_url
        };
      }
      return {
        id: fav.id,
        titre_serie: fav.titre_serie,
        type: 'anime',
        poster_url: fav.poster_url,
        backdrop_url: fav.backdrop_url || fav.poster_url,
        synopsis: '',
        release_year: fav.release_year || new Date().getFullYear(),
        rating: 0,
        genres: [],
        seasons: Array.from({ length: Math.max(1, fav.seasonsCount) }, (_, i) => i + 1),
        episodes: [],
        availableLanguages: []
      };
    });
}
