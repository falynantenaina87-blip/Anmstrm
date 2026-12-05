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
  buildTitleSearchCandidates
} from '../utils/catalogLogic';
import { sortWorksAtoZ, stripVisualAssetsForHome } from '../utils/catalogCache';

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p';

const LIGHTWEIGHT_FILM_FIELDS =
  'id,media_type,titre,titre_serie,saison,episode,code_episode,annee,cle_tri,tmdb_id,slug';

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
        detail: total ? `Connecté (${total.toLocaleString('fr-FR')} fiches)` : 'Connecté'
      };
    } catch {
      return { status: 'error', detail: 'Injoignable' };
    }
  })();

  const tmdbPromise: Promise<ServiceCheckResult> = (async () => {
    if (!cleanTmdbKey) {
      return { status: 'not_configured', detail: 'Clé absente (repli AniList)' };
    }
    const check = await tmdbFetchJson('/configuration', cleanTmdbKey);
    if (check.status >= 200 && check.status < 300) {
      return { status: 'connected', detail: 'Connecté' };
    }
    if (check.status === 401 || check.status === 403) {
      return { status: 'error', detail: `Clé invalide (${check.status})` };
    }
    return {
      status: 'error',
      detail: check.status > 0 ? `Erreur HTTP ${check.status}` : 'Injoignable'
    };
  })();

  const [supabase, tmdb] = await Promise.all([supabasePromise, tmdbPromise]);
  return { supabase, tmdb };
}

async function fetchTmdbMetadata(
  work: GroupedWork,
  apiKey: string
): Promise<{ poster_url: string; backdrop_url: string; synopsis: string; tmdb_id?: number } | null> {
  const preferredType = work.type === 'film' ? 'movie' : 'tv';
  const fallbackType = preferredType === 'movie' ? 'tv' : 'movie';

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
      ? preferredType === 'movie'
        ? `&year=${work.release_year}`
        : `&first_air_date_year=${work.release_year}`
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
): Promise<{ poster_url: string; backdrop_url: string; synopsis: string } | null> {
  const queryTitle = cleanTitleForSearch(work.original_title || work.titre_serie);
  if (!queryTitle) return null;

  const query = `
    query ($search: String) {
      Media(search: $search, type: ANIME, sort: POPULARITY_DESC) {
        coverImage { extraLarge large }
        bannerImage
        description(asHtml: false)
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
        };
      };
    };
    const media = json.data?.Media;
    if (!media) return null;
    const poster = media.coverImage?.extraLarge || media.coverImage?.large || '';
    if (!poster) return null;
    return {
      poster_url: poster,
      backdrop_url: media.bannerImage || poster,
      synopsis: (media.description || '').replace(/<[^>]*>/g, '').trim()
    };
  } catch {
    return null;
  }
}

/**
 * Récupère l'affiche TMDB (ou repli AniList) uniquement pour la série actuellement ouverte en détail.
 * Ne met rien en cache global et ne touche pas au catalogue d'accueil.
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
    }
  }

  if (!poster && !backdrop && !synopsis) return work;
  return {
    ...work,
    poster_url: poster,
    backdrop_url: backdrop || poster,
    synopsis,
    tmdb_id: tmdbId
  };
}

export interface CatalogPageResult {
  works: GroupedWork[];
  hasMore: boolean;
  nextOffset: number;
  totalEstimate?: number;
}

export interface BalancedCatalogResult {
  works: GroupedWork[];
  offsetsByType: Record<'film' | 'serie' | 'anime', number>;
  hasMoreByType: Record<'film' | 'serie' | 'anime', boolean>;
}

/**
 * Synchronise tous les titres disponibles de A jusqu'à Z depuis Supabase (zéro affiche TMDB).
 * Utilise en priorité la vue `catalogue_series` (1 ligne par titre), sinon `films` paginé.
 */
export async function fetchFullCatalogAtoZ(
  supabaseUrl: string,
  supabaseAnonKey: string,
  onProgress?: (loadedTitles: number) => void
): Promise<GroupedWork[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  if (!baseUrl || !anonKey) {
    throw new Error('Veuillez configurer l’URL Supabase et la clé publique anon.');
  }

  let accumulated: GroupedWork[] = [];
  const pageSize = 1000;
  let usedView = false;

  // 1. Tenter d'abord la vue optimisée `catalogue_series` (1 ligne par œuvre)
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
    const grouped = groupSupabaseCatalog(rows, []).map(stripVisualAssetsForHome);
    accumulated = mergeGroupedWorks(accumulated, grouped);
    onProgress?.(accumulated.length);
    if (rows.length < pageSize) break;
  }

  // 2. Repli sur `films` (colonnes légères uniquement, trié A–Z) si `catalogue_series` n'existe pas
  if (!usedView) {
    for (let page = 0; page < 60; page++) {
      const offset = page * pageSize;
      const res = await fetch(
        `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&offset=${offset}&limit=${pageSize}`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (!res.ok) {
        if (page === 0) {
          throw new Error(`Erreur Supabase (films) : HTTP ${res.status}`);
        }
        break;
      }
      const rows = (await res.json()) as RawFilmRow[];
      if (rows.length === 0) break;
      const grouped = groupSupabaseCatalog(rows, []).map(stripVisualAssetsForHome);
      accumulated = mergeGroupedWorks(accumulated, grouped);
      onProgress?.(accumulated.length);
      if (rows.length < pageSize) break;
    }
  }

  return sortWorksAtoZ(accumulated.map(stripVisualAssetsForHome));
}

/**
 * Charge une tranche par media_type sans affiches TMDB.
 */
export async function fetchSupabaseCatalogByType(
  supabaseUrl: string,
  supabaseAnonKey: string,
  mediaType: 'film' | 'serie' | 'anime',
  _tmdbApiKey?: string,
  offset = 0,
  pageSize = 400
): Promise<CatalogPageResult> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();

  if (!baseUrl || !anonKey) {
    throw new Error('Veuillez configurer l’URL Supabase et la clé publique anon.');
  }

  const res = await fetch(
    `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&media_type=eq.${mediaType}&order=titre_serie.asc.nullslast,titre.asc&offset=${offset}&limit=${pageSize}`,
    {
      headers: buildSupabaseHeaders(anonKey, { Prefer: 'count=estimated' })
    }
  );

  if (!res.ok) {
    throw new Error(`Erreur Supabase (films) : HTTP ${res.status}`);
  }

  const totalEstimate = parseContentRangeTotal(res.headers.get('content-range'));
  const filmRows = (await res.json()) as RawFilmRow[];
  const grouped = groupSupabaseCatalog(filmRows, []).map(stripVisualAssetsForHome);

  return {
    works: sortWorksAtoZ(grouped),
    hasMore: filmRows.length >= pageSize,
    nextOffset: offset + filmRows.length,
    totalEstimate
  };
}

export async function searchRemoteCatalog(
  supabaseUrl: string,
  supabaseAnonKey: string,
  query: string
): Promise<GroupedWork[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const clean = query.trim();
  if (!baseUrl || !anonKey || clean.length < 2) return [];

  const pattern = `*${clean.replace(/[(),*]/g, ' ').trim()}*`;
  const orExpr = encodeURIComponent(`(titre_serie.ilike.${pattern},titre.ilike.${pattern})`);

  const res = await fetch(
    `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&or=${orExpr}&order=titre_serie.asc.nullslast,titre.asc&limit=400`,
    {
      headers: buildSupabaseHeaders(anonKey)
    }
  );
  if (!res.ok) return [];

  const rows = (await res.json()) as RawFilmRow[];
  return sortWorksAtoZ(groupSupabaseCatalog(rows, []).map(stripVisualAssetsForHome));
}

/**
 * Charge les épisodes + les 30 premiers lecteurs d'une série depuis Supabase (sans affiches TMDB)
 * pour mise en cache locale définitive des épisodes et de leur nombre.
 */
export async function hydrateWorkEpisodesOnly(
  supabaseUrl: string,
  supabaseAnonKey: string,
  work: GroupedWork
): Promise<GroupedWork> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  if (!baseUrl || !anonKey) return work;

  let rows: RawFilmRow[] = [];

  if (work.type === 'film') {
    const filmIds = work.episodes.flatMap(ep => ep.sourceFilmIds);
    const inList = formatInFilterList(filmIds);
    if (inList) {
      const res = await fetch(
        `${baseUrl}/rest/v1/films?select=*&id=in.(${encodeURIComponent(inList)})&limit=50`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (res.ok) {
        rows = (await res.json()) as RawFilmRow[];
      }
    }
  } else {
    const encodedTitle = encodeURIComponent(work.titre_serie);
    for (let page = 0; page < 5; page++) {
      const offset = page * 1000;
      const res = await fetch(
        `${baseUrl}/rest/v1/films?select=*&titre_serie=eq.${encodedTitle}&media_type=eq.${work.type}&order=cle_tri.asc&offset=${offset}&limit=1000`,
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
        `${baseUrl}/rest/v1/films?select=*&media_type=eq.${work.type}&or=${orExpr}&order=cle_tri.asc&limit=1000`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (res.ok) {
        rows = (await res.json()) as RawFilmRow[];
      }
    }
  }

  let baseWork: GroupedWork = stripVisualAssetsForHome(work);
  if (rows.length > 0) {
    const matching = groupSupabaseCatalog(rows, []).find(
      w => w.id === work.id || w.titre_serie.toLowerCase() === work.titre_serie.toLowerCase()
    );
    if (matching) {
      baseWork = stripVisualAssetsForHome({
        ...matching,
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
  if (!baseUrl || !anonKey || cleanIds.length === 0) return [];

  const allLecteurs: RawLecteurRow[] = [];
  // Découper par paquets de 50 film_id pour éviter une URL trop longue et le plafond 1000 lignes PostgREST
  for (let i = 0; i < cleanIds.length; i += 50) {
    const chunk = cleanIds.slice(i, i + 50);
    const inList = formatInFilterList(chunk);
    if (!inList) continue;
    const res = await fetch(
      `${baseUrl}/rest/v1/lecteurs?select=*&film_id=in.(${encodeURIComponent(inList)})&limit=1000`,
      { headers: buildSupabaseHeaders(anonKey) }
    );
    if (res.ok) {
      const batch = (await res.json()) as RawLecteurRow[];
      allLecteurs.push(...batch);
    }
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
