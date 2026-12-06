import {
  ConnectionStatus,
  GroupedWork,
  RawFilmRow,
  RawLecteurRow,
  ServiceCheckResult
} from '../types';
import {
  groupSupabaseCatalog,
  mergeGroupedWorks,
  cleanTitleForSearch,
  buildTitleSearchCandidates,
  smartSearchWorks
} from '../utils/catalogLogic';
import { sortWorksAtoZ, stripVisualAssetsForHome } from '../utils/catalogCache';
import { MOCK_CATALOG_WORKS } from '../data/mockCatalogData';

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p';

const LIGHTWEIGHT_FILM_FIELDS =
  'id,media_type,titre,titre_serie,saison,episode,code_episode,annee,cle_tri,tmdb_id,slug';

const LIGHTWEIGHT_LECTEUR_FIELDS =
  'id,film_id,nom_serveur,fournisseur,url_iframe,langue,statut,qualite';

const DISCOVERY_CACHE_KEY = 'animstream_discovery_cache_v1';
const DISCOVERY_TTL_MS = 6 * 60 * 60 * 1000;
const LECTEURS_MEM_CACHE = new Map<string, { fetchedAt: number; rows: RawLecteurRow[] }>();
const LECTEURS_TTL_MS = 30 * 60 * 1000;

function normalizeSupabaseUrl(rawUrl: string): string {
  return rawUrl.trim().replace(/\/+$/, '');
}

function buildSupabaseHeaders(anonKey: string, extra?: Record<string, string>): HeadersInit {
  return {
    apikey: anonKey,
    Authorization: `Bearer ${anonKey}`,
    Accept: 'application/json',
    ...extra
  };
}

function parseContentRangeTotal(header: string | null): number | undefined {
  if (!header) return undefined;
  const slashIdx = header.indexOf('/');
  if (slashIdx < 0) return undefined;
  const rawTotal = header.slice(slashIdx + 1).trim();
  const parsed = Number(rawTotal);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : undefined;
}

function formatInFilterList(ids: string[]): string {
  return ids
    .map(id => id.trim())
    .filter(Boolean)
    .map(id => (/^\d+$/.test(id) ? id : `"${id.replace(/"/g, '')}"`))
    .join(',');
}

function normalizeMatchKey(raw: string): string {
  return cleanTitleForSearch(raw)
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

async function tmdbFetchJson(
  pathWithParams: string,
  apiKey: string
): Promise<{ status: number; data: Record<string, unknown> | null }> {
  const isBearer = apiKey.length > 40 || apiKey.startsWith('eyJ');
  const url = isBearer
    ? `https://api.themoviedb.org/3${pathWithParams}`
    : `https://api.themoviedb.org/3${pathWithParams}${
        pathWithParams.includes('?') ? '&' : '?'
      }api_key=${encodeURIComponent(apiKey)}`;

  try {
    const res = await fetch(url, {
      headers: isBearer
        ? { Authorization: `Bearer ${apiKey}`, Accept: 'application/json' }
        : { Accept: 'application/json' }
    });
    if (!res.ok) return { status: res.status, data: null };
    return { status: res.status, data: (await res.json()) as Record<string, unknown> };
  } catch {
    return { status: 0, data: null };
  }
}

export async function checkConnectionStatus(
  supabaseUrl: string,
  supabaseAnonKey: string,
  tmdbApiKey?: string
): Promise<ConnectionStatus> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const cleanTmdbKey = (tmdbApiKey || '').trim();

  const supabasePromise: Promise<ServiceCheckResult> = (async () => {
    if (!baseUrl || !anonKey) {
      return { status: 'not_configured', detail: 'Non configuré' };
    }
    try {
      const res = await fetch(`${baseUrl}/rest/v1/films?select=id&limit=1`, {
        headers: buildSupabaseHeaders(anonKey, { Prefer: 'count=estimated' })
      });
      if (!res.ok) {
        return { status: 'error', detail: `Erreur HTTP ${res.status}` };
      }
      const total = parseContentRangeTotal(res.headers.get('content-range'));
      return {
        status: 'connected',
        detail: total ? `${total.toLocaleString('fr-FR')} fiches` : 'Connecté'
      };
    } catch {
      return { status: 'error', detail: 'Injoignable' };
    }
  })();

  const tmdbPromise: Promise<ServiceCheckResult> = (async () => {
    if (!cleanTmdbKey) {
      return { status: 'not_configured', detail: 'AniList actif' };
    }
    const check = await tmdbFetchJson('/configuration', cleanTmdbKey);
    if (check.status >= 200 && check.status < 300) {
      return { status: 'connected', detail: 'Connecté' };
    }
    return { status: 'error', detail: 'Indisponible' };
  })();

  const [supabase, tmdb] = await Promise.all([supabasePromise, tmdbPromise]);
  return { supabase, tmdb };
}

async function fetchTmdbMetadata(
  work: GroupedWork,
  apiKey: string
): Promise<{ poster_url: string; backdrop_url: string; synopsis: string; tmdb_id?: number } | null> {
  const preferredType = 'tv';
  const fallbackType = 'movie';

  const extract = (data: Record<string, unknown>) => {
    const posterPath = typeof data.poster_path === 'string' ? data.poster_path : '';
    const backdropPath = typeof data.backdrop_path === 'string' ? data.backdrop_path : '';
    const overview = typeof data.overview === 'string' ? data.overview : '';
    const id = typeof data.id === 'number' ? data.id : undefined;
    return {
      poster_url: posterPath ? `${TMDB_IMAGE_BASE}/w500${posterPath}` : '',
      backdrop_url: backdropPath ? `${TMDB_IMAGE_BASE}/w1280${backdropPath}` : '',
      synopsis: overview,
      tmdb_id: id
    };
  };

  if (work.tmdb_id) {
    const byPreferred = await tmdbFetchJson(`/${preferredType}/${work.tmdb_id}?language=fr-FR`, apiKey);
    const data =
      byPreferred.data ||
      (await tmdbFetchJson(`/${fallbackType}/${work.tmdb_id}?language=fr-FR`, apiKey)).data;
    if (data) return extract(data);
  }

  const candidates = buildTitleSearchCandidates(work.titre_serie, work.original_title);
  const yearParam =
    work.has_explicit_year && work.release_year > 1900
      ? `&first_air_date_year=${work.release_year}`
      : '';

  for (const title of candidates) {
    const encoded = encodeURIComponent(title);
    const endpoints: string[] = [];
    if (yearParam) {
      endpoints.push(`/search/${preferredType}?query=${encoded}${yearParam}&language=fr-FR&include_adult=false`);
    }
    endpoints.push(
      `/search/${preferredType}?query=${encoded}&language=fr-FR&include_adult=false`,
      `/search/multi?query=${encoded}&language=fr-FR&include_adult=false`,
      `/search/${preferredType}?query=${encoded}&include_adult=false`
    );

    for (const ep of endpoints) {
      const { data: res } = await tmdbFetchJson(ep, apiKey);
      const results = (
        Array.isArray(res?.results) ? (res?.results as Record<string, unknown>[]) : []
      ).filter(r => r.media_type !== 'person');
      const best =
        results.find(r => typeof r.poster_path === 'string' && r.poster_path) || results[0];
      if (best) return extract(best);
    }
  }

  return null;
}

async function fetchAniListMetadata(
  work: GroupedWork
): Promise<{ poster_url: string; backdrop_url: string; synopsis: string; rating?: number } | null> {
  const queryTitle = cleanTitleForSearch(work.original_title || work.titre_serie);
  if (!queryTitle) return null;

  const query = `
    query ($search: String) {
      Media(search: $search, type: ANIME, sort: POPULARITY_DESC) {
        coverImage { extraLarge large }
        bannerImage
        description(asHtml: false)
        averageScore
      }
    }
  `;

  try {
    const res = await fetch('https://graphql.anilist.co', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
      body: JSON.stringify({ query, variables: { search: queryTitle } })
    });
    if (!res.ok) return null;
    const json = (await res.json()) as {
      data?: {
        Media?: {
          coverImage?: { extraLarge?: string; large?: string };
          bannerImage?: string;
          description?: string;
          averageScore?: number;
        };
      };
    };
    const media = json.data?.Media;
    if (!media) return null;
    const poster = media.coverImage?.extraLarge || media.coverImage?.large || '';
    if (!poster) return null;
    const score =
      typeof media.averageScore === 'number' && media.averageScore > 0
        ? Math.round((media.averageScore / 10) * 10) / 10
        : undefined;
    return {
      poster_url: poster,
      backdrop_url: media.bannerImage || poster,
      synopsis: (media.description || '').replace(/<[^>]*>/g, '').trim(),
      rating: score
    };
  } catch {
    return null;
  }
}

/**
 * Récupère l'affiche uniquement pour l'animé actuellement ouvert en détail (éphémère).
 */
export async function fetchSingleWorkTmdbPoster(
  work: GroupedWork,
  tmdbApiKey?: string
): Promise<GroupedWork> {
  const cleanTmdbKey = (tmdbApiKey || '').trim();
  let poster = work.poster_url;
  let backdrop = work.backdrop_url;
  let synopsis = work.synopsis;
  let tmdbId = work.tmdb_id;
  let rating = work.rating;

  if (cleanTmdbKey) {
    const tmdb = await fetchTmdbMetadata(work, cleanTmdbKey);
    if (tmdb) {
      poster = poster || tmdb.poster_url;
      backdrop = backdrop || tmdb.backdrop_url;
      synopsis = synopsis || tmdb.synopsis;
      tmdbId = tmdbId || tmdb.tmdb_id;
    }
  }

  if (!poster) {
    const aniList = await fetchAniListMetadata(work);
    if (aniList) {
      poster = poster || aniList.poster_url;
      backdrop = backdrop || aniList.backdrop_url;
      synopsis = synopsis || aniList.synopsis;
      if (!rating && aniList.rating) rating = aniList.rating;
    }
  }

  if (!poster || !backdrop) {
    const mockMatch = MOCK_CATALOG_WORKS.find(
      m => m.id === work.id || m.titre_serie.toLowerCase() === work.titre_serie.toLowerCase()
    );
    if (mockMatch) {
      poster = poster || mockMatch.poster_url;
      backdrop = backdrop || mockMatch.backdrop_url;
      synopsis = synopsis || mockMatch.synopsis;
      rating = rating || mockMatch.rating;
    }
  }

  if (!poster && !backdrop && !synopsis) return work;
  return {
    ...work,
    poster_url: poster,
    backdrop_url: backdrop || poster,
    synopsis,
    tmdb_id: tmdbId,
    rating
  };
}

interface AniListDiscoveryMedia {
  title?: { romaji?: string; english?: string; native?: string };
  synonyms?: string[];
  coverImage?: { extraLarge?: string; large?: string };
  bannerImage?: string;
  averageScore?: number;
  seasonYear?: number;
}

export interface DiscoverySpotlight {
  popular: GroupedWork[];
  newest: GroupedWork[];
}

function matchDiscoveryItems(
  mediaList: AniListDiscoveryMedia[],
  works: GroupedWork[],
  limit: number,
  tag: 'popular' | 'new'
): GroupedWork[] {
  if (works.length === 0 || mediaList.length === 0) return [];

  const exactLookup = new Map<string, GroupedWork>();
  const indexedWorks = works.map(w => {
    const keys = [w.titre_serie, w.original_title || '']
      .map(normalizeMatchKey)
      .filter(Boolean);
    for (const k of keys) {
      if (!exactLookup.has(k)) exactLookup.set(k, w);
    }
    return { work: w, keys };
  });

  const matchedIds = new Set<string>();
  const results: GroupedWork[] = [];

  for (let i = 0; i < mediaList.length && results.length < limit; i++) {
    const item = mediaList[i];
    const candidates = [
      item.title?.english,
      item.title?.romaji,
      ...(item.synonyms || [])
    ]
      .filter((s): s is string => Boolean(s && s.trim()))
      .map(normalizeMatchKey)
      .filter(k => k.length >= 3);

    let found: GroupedWork | undefined;
    for (const cand of candidates) {
      const exact = exactLookup.get(cand);
      if (exact && !matchedIds.has(exact.id)) {
        found = exact;
        break;
      }
    }

    if (!found) {
      for (const cand of candidates) {
        if (cand.length < 5) continue;
        const partial = indexedWorks.find(
          entry =>
            !matchedIds.has(entry.work.id) &&
            entry.keys.some(k => k.length >= 5 && (k.includes(cand) || cand.includes(k)))
        );
        if (partial) {
          found = partial.work;
          break;
        }
      }
    }

    if (found) {
      matchedIds.add(found.id);
      const poster = item.coverImage?.extraLarge || item.coverImage?.large || '';
      const score =
        typeof item.averageScore === 'number' && item.averageScore > 0
          ? Math.round((item.averageScore / 10) * 10) / 10
          : found.rating;
      results.push({
        ...found,
        poster_url: poster,
        backdrop_url: item.bannerImage || poster,
        rating: score,
        release_year: item.seasonYear || found.release_year,
        isPopular: tag === 'popular',
        isNew: tag === 'new',
        popularRank: results.length + 1
      });
    }
  }

  return results;
}

/**
 * Récupère les sections « Populaires » et « Nouveautés » en 1 seule requête AniList (0 octet Supabase)
 * avec mise en cache de 6h, puis croise avec le catalogue local A–Z.
 */
export async function fetchAnimeDiscoverySpotlight(
  works: GroupedWork[]
): Promise<DiscoverySpotlight> {
  if (works.length === 0) return { popular: [], newest: [] };

  let popularFeed: AniListDiscoveryMedia[] = [];
  let newestFeed: AniListDiscoveryMedia[] = [];

  try {
    const rawCache = localStorage.getItem(DISCOVERY_CACHE_KEY);
    if (rawCache) {
      const parsed = JSON.parse(rawCache) as {
        savedAt: number;
        popular: AniListDiscoveryMedia[];
        newest: AniListDiscoveryMedia[];
      };
      if (
        Date.now() - parsed.savedAt < DISCOVERY_TTL_MS &&
        Array.isArray(parsed.popular) &&
        Array.isArray(parsed.newest)
      ) {
        popularFeed = parsed.popular;
        newestFeed = parsed.newest;
      }
    }
  } catch {
    // Ignorer cache invalide
  }

  if (popularFeed.length === 0 && newestFeed.length === 0) {
    const query = `
      query {
        popular: Page(page: 1, perPage: 30) {
          media(type: ANIME, sort: TRENDING_DESC) {
            title { romaji english native }
            synonyms
            coverImage { extraLarge large }
            bannerImage
            averageScore
            seasonYear
          }
        }
        newest: Page(page: 1, perPage: 30) {
          media(type: ANIME, status: RELEASING, sort: POPULARITY_DESC) {
            title { romaji english native }
            synonyms
            coverImage { extraLarge large }
            bannerImage
            averageScore
            seasonYear
          }
        }
      }
    `;
    try {
      const res = await fetch('https://graphql.anilist.co', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
        body: JSON.stringify({ query })
      });
      if (res.ok) {
        const json = (await res.json()) as {
          data?: {
            popular?: { media?: AniListDiscoveryMedia[] };
            newest?: { media?: AniListDiscoveryMedia[] };
          };
        };
        popularFeed = json.data?.popular?.media || [];
        newestFeed = json.data?.newest?.media || [];
        try {
          localStorage.setItem(
            DISCOVERY_CACHE_KEY,
            JSON.stringify({ savedAt: Date.now(), popular: popularFeed, newest: newestFeed })
          );
        } catch {
          // Ignorer quota storage
        }
      }
    } catch {
      // Hors-ligne ou AniList bloqué : repli local
    }
  }

  let popular = matchDiscoveryItems(popularFeed, works, 16, 'popular');
  let newest = matchDiscoveryItems(newestFeed, works, 16, 'new');

  if (popular.length < 8) {
    const used = new Set(popular.map(w => w.id));
    const fallbackPop = [...works]
      .filter(w => !used.has(w.id))
      .sort((a, b) => b.seasons.length - a.seasons.length || b.rating - a.rating)
      .slice(0, 16 - popular.length)
      .map((w, idx) => ({ ...stripVisualAssetsForHome(w), isPopular: true, popularRank: popular.length + idx + 1 }));
    popular = [...popular, ...fallbackPop];
  }

  if (newest.length < 8) {
    const used = new Set(newest.map(w => w.id));
    const fallbackNew = [...works]
      .filter(w => !used.has(w.id))
      .sort((a, b) => b.release_year - a.release_year)
      .slice(0, 16 - newest.length)
      .map(w => ({ ...stripVisualAssetsForHome(w), isNew: true }));
    newest = [...newest, ...fallbackNew];
  }

  return { popular, newest };
}

export interface CatalogPageResult {
  works: GroupedWork[];
  hasMore: boolean;
  nextOffset: number;
  totalEstimate?: number;
}

/**
 * Synchronise tous les animés disponibles de A à Z depuis Supabase (zéro affiche sur l'accueil).
 * Si Supabase n'est pas configuré ou indisponible, bascule de manière transparente sur le catalogue mock local.
 */
export async function fetchFullCatalogAtoZ(
  supabaseUrl: string,
  supabaseAnonKey: string,
  onProgress?: (loadedTitles: number) => void
): Promise<GroupedWork[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  if (!baseUrl || !anonKey) {
    return sortWorksAtoZ(MOCK_CATALOG_WORKS.map(stripVisualAssetsForHome));
  }

  let accumulated: GroupedWork[] = [];
  const pageSize = 1000;
  let usedView = false;

  try {
    for (let page = 0; page < 50; page++) {
      const offset = page * pageSize;
      const viewRes = await fetch(
        `${baseUrl}/rest/v1/catalogue_series?select=*&order=titre_serie.asc.nullslast,titre.asc&offset=${offset}&limit=${pageSize}`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (!viewRes.ok) break;
      const rows = (await viewRes.json()) as RawFilmRow[];
      if (page === 0 && rows.length === 0) break;
      usedView = true;
      const grouped = groupSupabaseCatalog(rows, []).map(w =>
        stripVisualAssetsForHome({ ...w, type: 'anime' })
      );
      accumulated = mergeGroupedWorks(accumulated, grouped);
      onProgress?.(accumulated.length);
      if (rows.length < pageSize) break;
    }

    if (!usedView) {
      for (let page = 0; page < 60; page++) {
        const offset = page * pageSize;
        const res = await fetch(
          `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&offset=${offset}&limit=${pageSize}`,
          { headers: buildSupabaseHeaders(anonKey) }
        );
        if (!res.ok) {
          if (page === 0 && accumulated.length === 0) {
            return sortWorksAtoZ(MOCK_CATALOG_WORKS.map(stripVisualAssetsForHome));
          }
          break;
        }
        const rows = (await res.json()) as RawFilmRow[];
        if (rows.length === 0) break;
        const grouped = groupSupabaseCatalog(rows, []).map(w =>
          stripVisualAssetsForHome({ ...w, type: 'anime' })
        );
        accumulated = mergeGroupedWorks(accumulated, grouped);
        onProgress?.(accumulated.length);
        if (rows.length < pageSize) break;
      }
    }
  } catch {
    if (accumulated.length === 0) {
      return sortWorksAtoZ(MOCK_CATALOG_WORKS.map(stripVisualAssetsForHome));
    }
  }

  if (accumulated.length === 0) {
    return sortWorksAtoZ(MOCK_CATALOG_WORKS.map(stripVisualAssetsForHome));
  }

  return sortWorksAtoZ(accumulated.map(stripVisualAssetsForHome));
}

export async function searchRemoteCatalog(
  supabaseUrl: string,
  supabaseAnonKey: string,
  query: string
): Promise<GroupedWork[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const clean = query.trim();
  if (clean.length < 2) return [];

  if (!baseUrl || !anonKey) {
    return sortWorksAtoZ(
      smartSearchWorks(MOCK_CATALOG_WORKS, clean).map(w =>
        stripVisualAssetsForHome({ ...w, type: 'anime' })
      )
    );
  }

  try {
    const pattern = `*${clean.replace(/[(),*]/g, ' ').trim()}*`;
    const orExpr = encodeURIComponent(`(titre_serie.ilike.${pattern},titre.ilike.${pattern})`);

    const res = await fetch(
      `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&or=${orExpr}&order=titre_serie.asc.nullslast,titre.asc&limit=400`,
      {
        headers: buildSupabaseHeaders(anonKey)
      }
    );
    if (!res.ok) {
      return sortWorksAtoZ(
        smartSearchWorks(MOCK_CATALOG_WORKS, clean).map(w =>
          stripVisualAssetsForHome({ ...w, type: 'anime' })
        )
      );
    }

    const rows = (await res.json()) as RawFilmRow[];
    return sortWorksAtoZ(
      groupSupabaseCatalog(rows, []).map(w => stripVisualAssetsForHome({ ...w, type: 'anime' }))
    );
  } catch {
    return sortWorksAtoZ(
      smartSearchWorks(MOCK_CATALOG_WORKS, clean).map(w =>
        stripVisualAssetsForHome({ ...w, type: 'anime' })
      )
    );
  }
}

export async function hydrateWorkEpisodesOnly(
  supabaseUrl: string,
  supabaseAnonKey: string,
  work: GroupedWork
): Promise<GroupedWork> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const mockMatch = MOCK_CATALOG_WORKS.find(
    m => m.id === work.id || m.titre_serie.toLowerCase() === work.titre_serie.toLowerCase()
  );

  if (!baseUrl || !anonKey) {
    if (mockMatch) {
      return {
        ...work,
        ...mockMatch,
        poster_url: work.poster_url || mockMatch.poster_url,
        backdrop_url: work.backdrop_url || mockMatch.backdrop_url,
        episodesCached: true
      };
    }
    return work;
  }

  let rows: RawFilmRow[] = [];
  const encodedTitle = encodeURIComponent(work.titre_serie);

  try {
    for (let page = 0; page < 5; page++) {
      const offset = page * 1000;
      const res = await fetch(
        `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&titre_serie=eq.${encodedTitle}&order=cle_tri.asc&offset=${offset}&limit=${1000}`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (!res.ok) break;
      const batch = (await res.json()) as RawFilmRow[];
      rows.push(...batch);
      if (batch.length < 1000) break;
    }

    if (rows.length === 0) {
      const cleanTitle = work.titre_serie.replace(/[(),*]/g, ' ').trim();
      const orExpr = encodeURIComponent(
        `(titre_serie.ilike.*${cleanTitle}*,titre.ilike.*${cleanTitle}*)`
      );
      const res = await fetch(
        `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&or=${orExpr}&order=cle_tri.asc&limit=1000`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (res.ok) {
        rows = (await res.json()) as RawFilmRow[];
      }
    }
  } catch {
    // Échec réseau
  }

  if (rows.length === 0 && mockMatch) {
    return {
      ...work,
      ...mockMatch,
      poster_url: work.poster_url || mockMatch.poster_url,
      backdrop_url: work.backdrop_url || mockMatch.backdrop_url,
      episodesCached: true
    };
  }

  let baseWork: GroupedWork = stripVisualAssetsForHome({ ...work, type: 'anime' });
  if (rows.length > 0) {
    const matching = groupSupabaseCatalog(rows, []).find(
      w => w.id === work.id || w.titre_serie.toLowerCase() === work.titre_serie.toLowerCase()
    );
    if (matching) {
      baseWork = stripVisualAssetsForHome({
        ...matching,
        type: 'anime',
        synopsis: matching.synopsis || work.synopsis,
        tmdb_id: matching.tmdb_id ?? work.tmdb_id,
        episodesCached: true
      });
    }
  }

  const firstSeason = baseWork.seasons[0] || 1;
  const firstSeasonHead = baseWork.episodes
    .filter(ep => ep.saison === firstSeason)
    .slice(0, 30);
  const preloadedEpisodeKeys = new Set(firstSeasonHead.map(ep => ep.key));
  const targetFilmIds = Array.from(
    new Set(firstSeasonHead.flatMap(ep => ep.sourceFilmIds))
  );

  let lecteurRows: RawLecteurRow[] = [];
  if (targetFilmIds.length > 0) {
    lecteurRows = await fetchLecteursForFilmIds(baseUrl, anonKey, targetFilmIds);
  }

  if (lecteurRows.length > 0 && rows.length > 0) {
    const regrouped = groupSupabaseCatalog(rows, lecteurRows).find(
      w => w.id === baseWork.id || w.titre_serie.toLowerCase() === baseWork.titre_serie.toLowerCase()
    );
    if (regrouped) {
      baseWork = stripVisualAssetsForHome({
        ...regrouped,
        type: 'anime',
        synopsis: regrouped.synopsis || baseWork.synopsis,
        tmdb_id: regrouped.tmdb_id ?? baseWork.tmdb_id,
        episodesCached: true,
        episodes: regrouped.episodes.map(ep =>
          preloadedEpisodeKeys.has(ep.key)
            ? { ...ep, lecteursLoaded: true }
            : { ...ep, lecteursLoaded: false }
        )
      });
    }
  }

  return {
    ...baseWork,
    type: 'anime',
    episodesCached: true
  };
}

export async function fetchLecteursForFilmIds(
  supabaseUrl: string,
  supabaseAnonKey: string,
  filmIds: string[]
): Promise<RawLecteurRow[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const cleanIds = Array.from(new Set(filmIds.map(id => id.trim()).filter(Boolean)));
  if (cleanIds.length === 0) return [];

  if (!baseUrl || !anonKey) {
    const idSet = new Set(cleanIds);
    const mockLecteurs: RawLecteurRow[] = [];
    for (const mw of MOCK_CATALOG_WORKS) {
      for (const ep of mw.episodes) {
        if (ep.sourceFilmIds.some(fid => idSet.has(fid))) {
          for (const lec of ep.lecteurs) {
            mockLecteurs.push({
              id: lec.id,
              film_id: lec.film_id,
              nom_serveur: lec.nom_serveur,
              fournisseur: lec.fournisseur,
              url_iframe: lec.url_iframe,
              langue: lec.langue,
              statut: lec.statut,
              qualite: lec.qualite
            });
          }
        }
      }
    }
    return mockLecteurs;
  }

  const cacheKey = [...cleanIds].sort().join(',');
  const cached = LECTEURS_MEM_CACHE.get(cacheKey);
  if (cached && Date.now() - cached.fetchedAt < LECTEURS_TTL_MS) {
    return cached.rows;
  }

  const allLecteurs: RawLecteurRow[] = [];
  try {
    for (let i = 0; i < cleanIds.length; i += 50) {
      const chunk = cleanIds.slice(i, i + 50);
      const inList = formatInFilterList(chunk);
      if (!inList) continue;
      const res = await fetch(
        `${baseUrl}/rest/v1/lecteurs?select=${LIGHTWEIGHT_LECTEUR_FIELDS}&film_id=in.(${encodeURIComponent(inList)})&limit=1000`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (res.ok) {
        const batch = (await res.json()) as RawLecteurRow[];
        allLecteurs.push(...batch);
      }
    }
  } catch {
    // Ignorer
  }

  if (allLecteurs.length > 0) {
    LECTEURS_MEM_CACHE.set(cacheKey, { fetchedAt: Date.now(), rows: allLecteurs });
  }
  return allLecteurs;
}

export function isDirectMediaUrl(url: string): boolean {
  const lower = url.trim().toLowerCase();
  return (
    lower.startsWith('blob:') ||
    /\.(m3u8|mpd|mp4|webm|m4v)(\?.*)?$/i.test(lower) ||
    lower.includes('.m3u8') ||
    lower.includes('.mpd') ||
    lower.includes('.mp4')
  );
}
