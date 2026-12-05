import {
  ConnectionStatus,
  GroupedWork,
  RawFilmRow,
  RawLecteurRow,
  ServiceCheckResult
} from '../types';
import {
  groupSupabaseCatalog,
  cleanTitleForSearch,
  buildTitleSearchCandidates
} from '../utils/catalogLogic';

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p';

const MAX_METADATA_CACHE_ENTRIES = 500;
const metadataCache = new Map<
  string,
  { poster_url: string; backdrop_url: string; synopsis: string; tmdb_id?: number } | null
>();

function setBoundedMetadataCache(
  key: string,
  value: { poster_url: string; backdrop_url: string; synopsis: string; tmdb_id?: number } | null
) {
  if (metadataCache.size >= MAX_METADATA_CACHE_ENTRIES && !metadataCache.has(key)) {
    const oldestKey = metadataCache.keys().next().value;
    if (oldestKey !== undefined) metadataCache.delete(oldestKey);
  }
  metadataCache.set(key, value);
}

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

export async function enrichSingleWorkMetadata(
  work: GroupedWork,
  tmdbApiKey?: string,
  skipExternalMetadata = false
): Promise<GroupedWork> {
  if (skipExternalMetadata || (work.poster_url && work.backdrop_url && work.synopsis)) {
    return work;
  }

  if (metadataCache.has(work.id)) {
    const cached = metadataCache.get(work.id);
    if (!cached) return work;
    return {
      ...work,
      poster_url: work.poster_url || cached.poster_url,
      backdrop_url: work.backdrop_url || cached.backdrop_url || cached.poster_url,
      synopsis: work.synopsis || cached.synopsis,
      tmdb_id: work.tmdb_id || cached.tmdb_id
    };
  }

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

  const meta =
    poster || backdrop || synopsis
      ? { poster_url: poster, backdrop_url: backdrop || poster, synopsis, tmdb_id: tmdbId }
      : null;
  setBoundedMetadataCache(work.id, meta);

  if (!meta) return work;
  return {
    ...work,
    poster_url: meta.poster_url,
    backdrop_url: meta.backdrop_url,
    synopsis: meta.synopsis,
    tmdb_id: meta.tmdb_id
  };
}

export async function enrichWorksBatch(
  works: GroupedWork[],
  tmdbApiKey?: string,
  maxItems = 24,
  skipExternalMetadata = false
): Promise<GroupedWork[]> {
  if (skipExternalMetadata) return works;
  const cleanKey = (tmdbApiKey || '').trim();
  const slice = works.slice(0, maxItems);
  const concurrency = 4;
  const enrichedMap = new Map<string, GroupedWork>();

  for (let i = 0; i < slice.length; i += concurrency) {
    const chunk = slice.slice(i, i + concurrency);
    const resolved = await Promise.all(
      chunk.map(w => enrichSingleWorkMetadata(w, cleanKey, skipExternalMetadata))
    );
    for (const item of resolved) {
      enrichedMap.set(item.id, item);
    }
  }

  return works.map(w => enrichedMap.get(w.id) || w);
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
 * Charge une tranche par media_type triée par `cle_tri ASC` (sans jamais charger `lecteurs` au démarrage).
 */
export async function fetchSupabaseCatalogByType(
  supabaseUrl: string,
  supabaseAnonKey: string,
  mediaType: 'film' | 'serie' | 'anime',
  tmdbApiKey?: string,
  offset = 0,
  pageSize = 400,
  skipExternalMetadata = false
): Promise<CatalogPageResult> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();

  if (!baseUrl || !anonKey) {
    throw new Error('Veuillez configurer l’URL Supabase et la clé publique anon.');
  }

  const res = await fetch(
    `${baseUrl}/rest/v1/films?select=*&media_type=eq.${mediaType}&order=cle_tri.asc&offset=${offset}&limit=${pageSize}`,
    {
      headers: buildSupabaseHeaders(anonKey, { Prefer: 'count=estimated' })
    }
  );

  if (!res.ok) {
    throw new Error(`Erreur Supabase (films) : HTTP ${res.status}`);
  }

  const totalEstimate = parseContentRangeTotal(res.headers.get('content-range'));
  const filmRows = (await res.json()) as RawFilmRow[];
  const grouped = groupSupabaseCatalog(filmRows, []);
  const enriched = await enrichWorksBatch(grouped, tmdbApiKey, 12, skipExternalMetadata);

  return {
    works: enriched,
    hasMore: filmRows.length >= pageSize,
    nextOffset: offset + filmRows.length,
    totalEstimate
  };
}

/**
 * Charge un catalogue initial équilibré entre Films, Séries et Animés (car `cle_tri` trie `1_film|...` en premier).
 */
export async function fetchBalancedCatalog(
  supabaseUrl: string,
  supabaseAnonKey: string,
  tmdbApiKey?: string,
  perTypeLimit = 400,
  skipExternalMetadata = false
): Promise<BalancedCatalogResult> {
  const types: Array<'film' | 'serie' | 'anime'> = ['film', 'serie', 'anime'];
  const pages = await Promise.all(
    types.map(t =>
      fetchSupabaseCatalogByType(
        supabaseUrl,
        supabaseAnonKey,
        t,
        tmdbApiKey,
        0,
        perTypeLimit,
        skipExternalMetadata
      )
    )
  );

  const combinedWorks: GroupedWork[] = [];
  const maxLen = Math.max(...pages.map(p => p.works.length), 0);
  for (let i = 0; i < maxLen; i++) {
    for (const p of pages) {
      if (i < p.works.length) {
        combinedWorks.push(p.works[i]);
      }
    }
  }

  return {
    works: combinedWorks,
    offsetsByType: {
      film: pages[0].nextOffset,
      serie: pages[1].nextOffset,
      anime: pages[2].nextOffset
    },
    hasMoreByType: {
      film: pages[0].hasMore,
      serie: pages[1].hasMore,
      anime: pages[2].hasMore
    }
  };
}

export async function fetchSupabaseCatalogPage(
  supabaseUrl: string,
  supabaseAnonKey: string,
  tmdbApiKey?: string,
  offset = 0,
  pageSize = 1000,
  skipExternalMetadata = false
): Promise<CatalogPageResult> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();

  if (!baseUrl || !anonKey) {
    throw new Error('Veuillez configurer l’URL Supabase et la clé publique anon.');
  }

  const res = await fetch(
    `${baseUrl}/rest/v1/films?select=*&order=cle_tri.asc&offset=${offset}&limit=${pageSize}`,
    {
      headers: buildSupabaseHeaders(anonKey, { Prefer: 'count=estimated' })
    }
  );

  if (!res.ok) {
    throw new Error(`Erreur Supabase (films) : HTTP ${res.status}`);
  }

  const totalEstimate = parseContentRangeTotal(res.headers.get('content-range'));
  const filmRows = (await res.json()) as RawFilmRow[];
  const grouped = groupSupabaseCatalog(filmRows, []);
  const enriched = await enrichWorksBatch(grouped, tmdbApiKey, 24, skipExternalMetadata);

  return {
    works: enriched,
    hasMore: filmRows.length >= pageSize,
    nextOffset: offset + filmRows.length,
    totalEstimate
  };
}

export async function searchRemoteCatalog(
  supabaseUrl: string,
  supabaseAnonKey: string,
  query: string,
  tmdbApiKey?: string,
  skipExternalMetadata = false
): Promise<GroupedWork[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const clean = query.trim();
  if (!baseUrl || !anonKey || clean.length < 2) return [];

  const pattern = `*${clean.replace(/[(),*]/g, ' ').trim()}*`;
  const orExpr = encodeURIComponent(`(titre_serie.ilike.${pattern},titre.ilike.${pattern})`);

  const res = await fetch(
    `${baseUrl}/rest/v1/films?select=*&or=${orExpr}&order=cle_tri.asc&limit=400`,
    {
      headers: buildSupabaseHeaders(anonKey)
    }
  );
  if (!res.ok) return [];

  const rows = (await res.json()) as RawFilmRow[];
  const grouped = groupSupabaseCatalog(rows, []);
  return enrichWorksBatch(grouped, tmdbApiKey, 18, skipExternalMetadata);
}

export async function hydrateWorkFromSupabase(
  supabaseUrl: string,
  supabaseAnonKey: string,
  work: GroupedWork,
  tmdbApiKey?: string,
  skipExternalMetadata = false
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
    // Requête exacte par titre_serie + media_type ordonnée par cle_tri ASC (avec pagination si >1000 épisodes)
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

  let baseWork = work;
  if (rows.length > 0) {
    const matching = groupSupabaseCatalog(rows, []).find(
      w => w.id === work.id || w.titre_serie.toLowerCase() === work.titre_serie.toLowerCase()
    );
    if (matching) {
      baseWork = {
        ...matching,
        poster_url: matching.poster_url || work.poster_url,
        backdrop_url: matching.backdrop_url || work.backdrop_url,
        synopsis: matching.synopsis || work.synopsis,
        tmdb_id: matching.tmdb_id ?? work.tmdb_id
      };
    }
  }

  // Précharger au maximum les 30 premiers épisodes de la saison 1 pour éviter de surcharger le réseau/RAM sur les animés de 500–1000+ épisodes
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
      baseWork = {
        ...regrouped,
        poster_url: regrouped.poster_url || baseWork.poster_url,
        backdrop_url: regrouped.backdrop_url || baseWork.backdrop_url,
        synopsis: regrouped.synopsis || baseWork.synopsis,
        tmdb_id: regrouped.tmdb_id ?? baseWork.tmdb_id,
        episodes: regrouped.episodes.map(ep =>
          preloadedEpisodeKeys.has(ep.key)
            ? { ...ep, lecteursLoaded: true }
            : { ...ep, lecteursLoaded: false }
        )
      };
    }
  }

  return enrichSingleWorkMetadata(baseWork, tmdbApiKey, skipExternalMetadata);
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
