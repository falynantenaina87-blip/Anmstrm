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
  smartSearchWorks,
  normalizeSeriesGroupingKey,
  normalizeTextForSearch,
  stripTrailingSeasonNumber,
  buildSupabaseIlikeWildcardPattern,
  extractSeriesTitleAndImpliedSeason,
  isTmdbAnimationCandidate,
  selectBestTmdbAnimeCandidate
} from '../utils/catalogLogic';
import { sortWorksAtoZ, stripVisualAssetsForHome } from '../utils/catalogCache';

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p';

const LIGHTWEIGHT_FILM_FIELDS =
  'id,media_type,titre,titre_serie,original_title,aliases,saison,episode,code_episode,annee,cle_tri,tmdb_id,slug';

const LIGHTWEIGHT_FILM_FIELDS_WITH_DATE = `${LIGHTWEIGHT_FILM_FIELDS},date_ajout`;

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
  return normalizeSeriesGroupingKey(cleanTitleForSearch(raw));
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

export async function fetchTmdbMetadataWithFallback(
  work: Pick<GroupedWork, 'titre_serie' | 'original_title' | 'type' | 'tmdb_id' | 'has_explicit_year' | 'release_year'> & {
    episodes?: unknown[];
  },
  apiKey: string,
  fetcher: typeof tmdbFetchJson = tmdbFetchJson
): Promise<{
  poster_url: string;
  backdrop_url: string;
  synopsis: string;
  tmdb_id?: number;
  impliedSeason?: number;
} | null> {
  const preferredType = work.type === 'film' ? 'movie' : 'tv';
  const fallbackType = preferredType === 'movie' ? 'tv' : 'movie';
  const allowMovieFallback =
    preferredType === 'tv' && Array.isArray(work.episodes) && work.episodes.length <= 1;

  const extract = (data: Record<string, unknown>, impliedSeason?: number) => {
    const posterPath = typeof data.poster_path === 'string' ? data.poster_path : '';
    const backdropPath = typeof data.backdrop_path === 'string' ? data.backdrop_path : '';
    const overview = typeof data.overview === 'string' ? data.overview : '';
    const id = typeof data.id === 'number' ? data.id : undefined;
    return {
      poster_url: posterPath ? `${TMDB_IMAGE_BASE}/w500${posterPath}` : '',
      backdrop_url: backdropPath ? `${TMDB_IMAGE_BASE}/w1280${backdropPath}` : '',
      synopsis: overview,
      tmdb_id: id,
      impliedSeason
    };
  };

  if (work.tmdb_id) {
    const byPreferred = await fetcher(`/${preferredType}/${work.tmdb_id}?language=fr-FR`, apiKey);
    const preferredData = byPreferred.data;
    if (preferredData && (!Array.isArray(preferredData.genres) || isTmdbAnimationCandidate(preferredData))) {
      return extract(preferredData);
    }
    if (preferredType === 'movie' || allowMovieFallback) {
      const byFallback = (await fetcher(`/${fallbackType}/${work.tmdb_id}?language=fr-FR`, apiKey)).data;
      if (byFallback && (!Array.isArray(byFallback.genres) || isTmdbAnimationCandidate(byFallback))) {
        return extract(byFallback);
      }
    }
  }

  const cleanedPrimary = cleanTitleForSearch(work.titre_serie);
  const trailingInfo =
    work.type === 'film'
      ? { baseTitle: cleanedPrimary, seasonNumber: null }
      : stripTrailingSeasonNumber(cleanedPrimary);
  const impliedSeason = trailingInfo.seasonNumber ?? undefined;

  const searchOneTitle = async (
    queryTitle: string,
    allowYearFilter: boolean,
    searchType: 'tv' | 'movie' = preferredType
  ): Promise<Record<string, unknown> | null> => {
    const encoded = encodeURIComponent(queryTitle);
    const yearParam =
      allowYearFilter && work.has_explicit_year && work.release_year > 1900
        ? searchType === 'movie'
          ? `&year=${work.release_year}`
          : `&first_air_date_year=${work.release_year}`
        : '';

    const endpoints: string[] = [];
    if (yearParam) {
      endpoints.push(`/search/${searchType}?query=${encoded}${yearParam}&language=fr-FR&include_adult=false`);
    }
    endpoints.push(
      `/search/${searchType}?query=${encoded}&language=fr-FR&include_adult=false`,
      `/search/${searchType}?query=${encoded}&include_adult=false`
    );

    for (const ep of endpoints) {
      const { data: res } = await fetcher(ep, apiKey);
      const results = Array.isArray(res?.results) ? (res?.results as Record<string, unknown>[]) : [];
      const best = selectBestTmdbAnimeCandidate(
        results,
        searchType,
        queryTitle,
        allowYearFilter && work.has_explicit_year,
        work.release_year
      );
      if (best) return best;
    }
    return null;
  };

  const candidates = buildTitleSearchCandidates(work.titre_serie, work.original_title);
  let fallbackResult: { item: Record<string, unknown>; impliedSeason?: number } | null = null;

  for (const title of candidates) {
    const { seasonNumber: candSeason } =
      work.type === 'film' ? { seasonNumber: null } : stripTrailingSeasonNumber(title);
    const isStrippedBase =
      Boolean(impliedSeason) &&
      normalizeSeriesGroupingKey(title) === normalizeSeriesGroupingKey(trailingInfo.baseTitle);

    // Si on teste le titre SANS chiffre de saison final (fallback), ne pas filtrer par l'année de la saison 2
    const best = await searchOneTitle(title, candSeason === null && !isStrippedBase, preferredType);
    if (!best) continue;

    // Si le titre contenait un chiffre de saison final (ex: "... 2") et que le résultat semble être un doublon/film/autre fiche,
    // on continue vers le candidat sans chiffre final pour privilégier la série parente !
    const resultName = normalizeSeriesGroupingKey(
      String(best.name || best.original_name || best.title || best.original_title || '')
    );
    const resultMediaType = String(best.media_type || preferredType);
    const looksLikeSeparateSequelOrWrongType =
      candSeason !== null &&
      (resultMediaType === 'movie' ||
        resultName.endsWith(` ${candSeason}`) ||
        !best.poster_path);

    if (looksLikeSeparateSequelOrWrongType && trailingInfo.baseTitle.length >= 3) {
      if (!fallbackResult) {
        fallbackResult = { item: best, impliedSeason: candSeason ?? impliedSeason };
      }
      continue;
    }

    return extract(best, impliedSeason ?? candSeason ?? undefined);
  }

  // Repli explicite sans le chiffre de saison final si tous les essais complets ont échoué ou créé une seconde fiche
  if (impliedSeason && trailingInfo.baseTitle.length >= 3) {
    const retried = await searchOneTitle(trailingInfo.baseTitle, false, preferredType);
    if (retried) {
      return extract(retried, impliedSeason);
    }
  }

  if (fallbackResult) {
    return extract(fallbackResult.item, fallbackResult.impliedSeason);
  }

  // Cas des films d'animation classés en "ANIMÉ" avec 1 seul épisode (ex: Kimi no Na wa., Kimi no Suizou wo Tabetai) :
  // repli vers /search/movie sans filtre d'année, en exigeant STRICTEMENT le genre 16 (Animation).
  if (allowMovieFallback) {
    for (const title of candidates) {
      const movieMatch = await searchOneTitle(title, false, 'movie');
      if (movieMatch) {
        return extract(movieMatch);
      }
    }
  }

  return null;
}

async function fetchTmdbMetadata(
  work: GroupedWork,
  apiKey: string
): Promise<{
  poster_url: string;
  backdrop_url: string;
  synopsis: string;
  tmdb_id?: number;
  impliedSeason?: number;
} | null> {
  return fetchTmdbMetadataWithFallback(work, apiKey, tmdbFetchJson);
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
  let impliedSeason: number | undefined;

  if (cleanTmdbKey) {
    const tmdb = await fetchTmdbMetadata(work, cleanTmdbKey);
    if (tmdb) {
      poster = poster || tmdb.poster_url;
      backdrop = backdrop || tmdb.backdrop_url;
      synopsis = synopsis || tmdb.synopsis;
      tmdbId = tmdbId || tmdb.tmdb_id;
      impliedSeason = tmdb.impliedSeason;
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

  let updatedWork = work;
  if (impliedSeason && impliedSeason >= 2 && work.type !== 'film') {
    const info = extractSeriesTitleAndImpliedSeason(work.titre_serie, null, work.type);
    const hasTrailingSeasonOnTitle = info.impliedSeason === impliedSeason;
    const updatedEpisodes = hasTrailingSeasonOnTitle
      ? work.episodes.map(ep =>
          ep.saison > 1
            ? ep
            : {
                ...ep,
                saison: impliedSeason!,
                code_episode:
                  ep.code_episode && !/^S01/i.test(ep.code_episode)
                    ? ep.code_episode
                    : `S${String(impliedSeason).padStart(2, '0')}E${String(ep.episode).padStart(2, '0')}`
              }
        )
      : work.episodes;
    const updatedSeasons = Array.from(
      new Set([...work.seasons, ...updatedEpisodes.map(e => e.saison)])
    )
      .filter(s => s > 0)
      .sort((a, b) => a - b);
    updatedWork = {
      ...work,
      titre_serie: info.canonicalTitle || work.titre_serie,
      episodes: updatedEpisodes,
      seasons: updatedSeasons.length > 0 ? updatedSeasons : work.seasons
    };
  }

  if (!poster && !backdrop && !synopsis && updatedWork === work) return work;
  return {
    ...updatedWork,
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
        popular: Page(page: 1, perPage: 50) {
          media(type: ANIME, sort: TRENDING_DESC) {
            title { romaji english native }
            synonyms
            coverImage { extraLarge large }
            bannerImage
            averageScore
            seasonYear
          }
        }
        newest: Page(page: 1, perPage: 50) {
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

export interface FullCatalogSyncResult {
  works: GroupedWork[];
  lastFilmId?: number;
  lastDateAjout?: string;
}

export interface IncrementalCatalogSyncResult {
  works: GroupedWork[];
  maxFilmId?: number;
  maxDateAjout?: string;
  rawRowCount: number;
}

export function extractMaxWatermarkFromRows(rows: RawFilmRow[]): {
  maxFilmId?: number;
  maxDateAjout?: string;
} {
  let maxFilmId: number | undefined;
  let maxDateAjout: string | undefined;

  for (const row of rows) {
    const numId = typeof row.id === 'number' ? row.id : Number(String(row.id ?? '').trim());
    if (Number.isFinite(numId) && numId > 0) {
      maxFilmId = maxFilmId === undefined ? Math.floor(numId) : Math.max(maxFilmId, Math.floor(numId));
    }
    const rawDate = (row.date_ajout || '').trim();
    if (rawDate && (!maxDateAjout || rawDate > maxDateAjout)) {
      maxDateAjout = rawDate;
    }
  }
  return { maxFilmId, maxDateAjout };
}

export function buildIncrementalFilmsQueryUrl(
  supabaseUrl: string,
  opts: {
    lastFilmId?: number;
    lastDateAjout?: string;
    includeDateAjout?: boolean;
    offset?: number;
    limit?: number;
  }
): string {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const useDate = Boolean(opts.includeDateAjout !== false && opts.lastDateAjout?.trim());
  const hasId = typeof opts.lastFilmId === 'number' && Number.isFinite(opts.lastFilmId) && opts.lastFilmId > 0;
  const selectFields = opts.includeDateAjout === false ? LIGHTWEIGHT_FILM_FIELDS : LIGHTWEIGHT_FILM_FIELDS_WITH_DATE;
  const offset = opts.offset ?? 0;
  const limit = opts.limit ?? 1000;

  let filterPart = '';
  let orderPart = 'id.asc';

  if (useDate && hasId) {
    const cleanDate = opts.lastDateAjout!.trim();
    filterPart = `or=${encodeURIComponent(`(date_ajout.gt.${cleanDate},id.gt.${Math.floor(opts.lastFilmId!)})`)}`;
    orderPart = 'date_ajout.asc.nullslast,id.asc';
  } else if (useDate) {
    filterPart = `date_ajout=gt.${encodeURIComponent(opts.lastDateAjout!.trim())}`;
    orderPart = 'date_ajout.asc,id.asc';
  } else if (hasId) {
    filterPart = `id=gt.${Math.floor(opts.lastFilmId!)}`;
    orderPart = 'id.asc';
  }

  const filterSegment = filterPart ? `&${filterPart}` : '';
  return `${baseUrl}/rest/v1/films?select=${selectFields}${filterSegment}&order=${orderPart}&offset=${offset}&limit=${limit}`;
}

export async function fetchLatestFilmsWatermark(
  supabaseUrl: string,
  supabaseAnonKey: string
): Promise<{ lastFilmId?: number; lastDateAjout?: string }> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  if (!baseUrl || !anonKey) return {};

  let lastFilmId: number | undefined;
  let lastDateAjout: string | undefined;

  try {
    const idRes = await fetch(
      `${baseUrl}/rest/v1/films?select=id,date_ajout&order=id.desc&limit=1`,
      { headers: buildSupabaseHeaders(anonKey) }
    );
    if (idRes.ok) {
      const rows = (await idRes.json()) as RawFilmRow[];
      const wm = extractMaxWatermarkFromRows(rows);
      lastFilmId = wm.maxFilmId;
      lastDateAjout = wm.maxDateAjout;
    } else {
      const fallbackRes = await fetch(
        `${baseUrl}/rest/v1/films?select=id&order=id.desc&limit=1`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (fallbackRes.ok) {
        const rows = (await fallbackRes.json()) as RawFilmRow[];
        lastFilmId = extractMaxWatermarkFromRows(rows).maxFilmId;
      }
    }

    const dateRes = await fetch(
      `${baseUrl}/rest/v1/films?select=date_ajout&order=date_ajout.desc.nullslast&limit=1`,
      { headers: buildSupabaseHeaders(anonKey) }
    );
    if (dateRes.ok) {
      const rows = (await dateRes.json()) as RawFilmRow[];
      const d = extractMaxWatermarkFromRows(rows).maxDateAjout;
      if (d && (!lastDateAjout || d > lastDateAjout)) {
        lastDateAjout = d;
      }
    }
  } catch {
    // Ignorer erreur réseau ponctuelle
  }

  return { lastFilmId, lastDateAjout };
}

/**
 * Synchronise tous les animés disponibles de A à Z depuis Supabase (zéro affiche sur l'accueil)
 * et retourne aussi le curseur (`lastFilmId`, `lastDateAjout`) pour les futures synchros incrémentales.
 */
export async function fetchFullCatalogWithWatermark(
  supabaseUrl: string,
  supabaseAnonKey: string,
  onProgress?: (loadedTitles: number) => void
): Promise<FullCatalogSyncResult> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  if (!baseUrl || !anonKey) {
    return { works: [] };
  }

  let accumulated: GroupedWork[] = [];
  const pageSize = 1000;
  let usedView = false;
  let maxFilmId: number | undefined;
  let maxDateAjout: string | undefined;

  const trackWatermark = (rows: RawFilmRow[]) => {
    const wm = extractMaxWatermarkFromRows(rows);
    if (wm.maxFilmId && (!maxFilmId || wm.maxFilmId > maxFilmId)) maxFilmId = wm.maxFilmId;
    if (wm.maxDateAjout && (!maxDateAjout || wm.maxDateAjout > maxDateAjout)) maxDateAjout = wm.maxDateAjout;
  };

  try {
    for (let page = 0; page < 250; page++) {
      const offset = page * pageSize;
      const viewRes = await fetch(
        `${baseUrl}/rest/v1/catalogue_series?select=*&order=titre_serie.asc.nullslast,titre.asc&offset=${offset}&limit=${pageSize}`,
        { headers: buildSupabaseHeaders(anonKey) }
      );
      if (!viewRes.ok) break;
      const rows = (await viewRes.json()) as RawFilmRow[];
      if (page === 0 && rows.length === 0) break;
      usedView = true;
      trackWatermark(rows);
      const grouped = groupSupabaseCatalog(rows, []).map(w =>
        stripVisualAssetsForHome({ ...w, type: 'anime' })
      );
      accumulated = mergeGroupedWorks(accumulated, grouped);
      onProgress?.(accumulated.length);
      if (rows.length < pageSize) break;
    }

    if (!usedView) {
      for (let page = 0; page < 250; page++) {
        const offset = page * pageSize;
        const res = await fetch(
          `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&order=titre_serie.asc.nullslast,titre.asc,cle_tri.asc&offset=${offset}&limit=${pageSize}`,
          { headers: buildSupabaseHeaders(anonKey) }
        );
        if (!res.ok) {
          break;
        }
        const rows = (await res.json()) as RawFilmRow[];
        if (rows.length === 0) break;
        trackWatermark(rows);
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
      return { works: [] };
    }
  }

  if (accumulated.length === 0) {
    return { works: [] };
  }

  const latestWm = await fetchLatestFilmsWatermark(baseUrl, anonKey);
  const finalMaxId =
    latestWm.lastFilmId && (!maxFilmId || latestWm.lastFilmId > maxFilmId)
      ? latestWm.lastFilmId
      : maxFilmId;
  const finalMaxDate =
    latestWm.lastDateAjout && (!maxDateAjout || latestWm.lastDateAjout > maxDateAjout)
      ? latestWm.lastDateAjout
      : maxDateAjout;

  return {
    works: sortWorksAtoZ(accumulated.map(stripVisualAssetsForHome)),
    lastFilmId: finalMaxId,
    lastDateAjout: finalMaxDate
  };
}

export async function fetchFullCatalogAtoZ(
  supabaseUrl: string,
  supabaseAnonKey: string,
  onProgress?: (loadedTitles: number) => void
): Promise<GroupedWork[]> {
  const result = await fetchFullCatalogWithWatermark(supabaseUrl, supabaseAnonKey, onProgress);
  return result.works;
}

/**
 * Requête incrémentale directe sur `public.films` triée par `date_ajout` ou `id` croissant
 * (`WHERE id > dernier_id_local` ou `WHERE date_ajout > dernier_sync`), puis récupération des `lecteurs` par `film_id`.
 */
export async function fetchIncrementalCatalogUpdates(
  supabaseUrl: string,
  supabaseAnonKey: string,
  watermark: { lastFilmId?: number; lastDateAjout?: string }
): Promise<IncrementalCatalogSyncResult> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const hasId = Boolean(watermark.lastFilmId && watermark.lastFilmId > 0);
  const hasDate = Boolean(watermark.lastDateAjout && watermark.lastDateAjout.trim().length > 0);

  if (!baseUrl || !anonKey || (!hasId && !hasDate)) {
    return { works: [], maxFilmId: watermark.lastFilmId, maxDateAjout: watermark.lastDateAjout, rawRowCount: 0 };
  }

  const allNewRows: RawFilmRow[] = [];
  const pageSize = 1000;
  let useDateColumn = hasDate;

  try {
    for (let page = 0; page < 250; page++) {
      const offset = page * pageSize;
      const url = buildIncrementalFilmsQueryUrl(baseUrl, {
        lastFilmId: watermark.lastFilmId,
        lastDateAjout: watermark.lastDateAjout,
        includeDateAjout: useDateColumn,
        offset,
        limit: pageSize
      });
      const res = await fetch(url, { headers: buildSupabaseHeaders(anonKey) });
      if (!res.ok) {
        if (page === 0 && useDateColumn && hasId) {
          useDateColumn = false;
          const fallbackUrl = buildIncrementalFilmsQueryUrl(baseUrl, {
            lastFilmId: watermark.lastFilmId,
            includeDateAjout: false,
            offset: 0,
            limit: pageSize
          });
          const retryRes = await fetch(fallbackUrl, { headers: buildSupabaseHeaders(anonKey) });
          if (!retryRes.ok) break;
          const retryRows = (await retryRes.json()) as RawFilmRow[];
          allNewRows.push(...retryRows);
          if (retryRows.length < pageSize) break;
          continue;
        }
        break;
      }
      const batch = (await res.json()) as RawFilmRow[];
      if (batch.length === 0) break;
      allNewRows.push(...batch);
      if (batch.length < pageSize) break;
    }
  } catch {
    // Garder ce qui a été récupéré
  }

  const wm = extractMaxWatermarkFromRows(allNewRows);
  const nextMaxId =
    wm.maxFilmId && (!watermark.lastFilmId || wm.maxFilmId > watermark.lastFilmId)
      ? wm.maxFilmId
      : watermark.lastFilmId;
  const nextMaxDate =
    wm.maxDateAjout && (!watermark.lastDateAjout || wm.maxDateAjout > watermark.lastDateAjout)
      ? wm.maxDateAjout
      : watermark.lastDateAjout;

  if (allNewRows.length === 0) {
    return {
      works: [],
      maxFilmId: nextMaxId,
      maxDateAjout: nextMaxDate,
      rawRowCount: 0
    };
  }

  const newFilmIds = Array.from(
    new Set(allNewRows.map(r => String(r.id ?? '').trim()).filter(Boolean))
  );
  const newLecteurs =
    newFilmIds.length > 0
      ? await fetchLecteursForFilmIds(baseUrl, anonKey, newFilmIds, true)
      : [];

  const groupedNewWorks = groupSupabaseCatalog(allNewRows, newLecteurs).map(w =>
    stripVisualAssetsForHome({
      ...w,
      type: 'anime',
      episodes: w.episodes.map(ep => ({ ...ep, lecteursLoaded: newLecteurs.length > 0 }))
    })
  );

  return {
    works: groupedNewWorks,
    maxFilmId: nextMaxId,
    maxDateAjout: nextMaxDate,
    rawRowCount: allNewRows.length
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
  if (clean.length < 2) return [];

  if (!baseUrl || !anonKey) {
    return [];
  }

  try {
    const wildcard = buildSupabaseIlikeWildcardPattern(clean);
    const pattern = `*${(wildcard.length >= 2 ? wildcard : clean.replace(/[(),*]/g, ' ').trim())}*`;
    const orExpr = encodeURIComponent(`(titre_serie.ilike.${pattern},titre.ilike.${pattern})`);

    const res = await fetch(
      `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&or=${orExpr}&order=titre_serie.asc.nullslast,titre.asc&limit=400`,
      {
        headers: buildSupabaseHeaders(anonKey)
      }
    );
    if (!res.ok) {
      return [];
    }

    const rows = (await res.json()) as RawFilmRow[];
    return sortWorksAtoZ(
      groupSupabaseCatalog(rows, []).map(w => stripVisualAssetsForHome({ ...w, type: 'anime' }))
    );
  } catch {
    return [];
  }
}

export async function hydrateWorkEpisodesOnly(
  supabaseUrl: string,
  supabaseAnonKey: string,
  work: GroupedWork
): Promise<GroupedWork> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();

  if (!baseUrl || !anonKey) {
    return work;
  }

  const rows: RawFilmRow[] = [];
  const seenRowIds = new Set<string>();
  const baseTitleInfo = extractSeriesTitleAndImpliedSeason(work.titre_serie, null, work.type);
  const baseTitle = baseTitleInfo.canonicalTitle;

  const orClauses: string[] = [];
  if (work.tmdb_id && work.tmdb_id > 0) {
    orClauses.push(`tmdb_id.eq.${work.tmdb_id}`);
  }

  const wildcardCore = buildSupabaseIlikeWildcardPattern(baseTitle);
  if (wildcardCore.length >= 3) {
    orClauses.push(`titre_serie.ilike.*${wildcardCore}*`, `titre.ilike.*${wildcardCore}*`);
  } else {
    const cleanExact = baseTitle.replace(/[(),*]/g, ' ').trim();
    if (cleanExact) {
      orClauses.push(`titre_serie.eq.${cleanExact}`);
    }
  }

  const aliasSearchTitles = Array.from(
    new Set(
      [work.original_title || '', ...(work.aliases || [])]
        .map(s => s.trim())
        .filter(s => s.length >= 3)
    )
  ).slice(0, 4);
  for (const alias of aliasSearchTitles) {
    const aliasWildcard = buildSupabaseIlikeWildcardPattern(alias);
    if (aliasWildcard.length >= 3) {
      orClauses.push(`titre_serie.ilike.*${aliasWildcard}*`);
    }
  }

  try {
    if (orClauses.length > 0) {
      const orExpr = encodeURIComponent(`(${Array.from(new Set(orClauses)).join(',')})`);
      for (let page = 0; page < 50; page++) {
        const offset = page * 1000;
        const res = await fetch(
          `${baseUrl}/rest/v1/films?select=${LIGHTWEIGHT_FILM_FIELDS}&or=${orExpr}&order=cle_tri.asc,id.asc&offset=${offset}&limit=${1000}`,
          { headers: buildSupabaseHeaders(anonKey) }
        );
        if (!res.ok) break;
        const batch = (await res.json()) as RawFilmRow[];
        for (const r of batch) {
          const idKey = String(r.id ?? '').trim();
          if (!idKey || !seenRowIds.has(idKey)) {
            if (idKey) seenRowIds.add(idKey);
            rows.push(r);
          }
        }
        if (batch.length < 1000) break;
      }
    }
  } catch {
    // Échec réseau
  }

  const baseNormKey = normalizeSeriesGroupingKey(baseTitle);
  const workAliasKeys = new Set(
    [baseTitle, work.original_title || '', ...(work.aliases || [])]
      .map(s => extractSeriesTitleAndImpliedSeason(s, null, work.type).canonicalTitle)
      .map(s => normalizeSeriesGroupingKey(s))
      .filter(Boolean)
  );
  const workMatchesTarget = (cand: GroupedWork): boolean => {
    if (cand.id === work.id) return true;
    if (work.tmdb_id && work.tmdb_id > 0 && cand.tmdb_id === work.tmdb_id) return true;
    const candInfo = extractSeriesTitleAndImpliedSeason(cand.titre_serie, null, cand.type);
    const candNormKey = normalizeSeriesGroupingKey(candInfo.canonicalTitle);
    if (baseNormKey && candNormKey === baseNormKey) return true;
    const candAliasKeys = [cand.titre_serie, cand.original_title || '', ...(cand.aliases || [])]
      .map(s => extractSeriesTitleAndImpliedSeason(s, null, cand.type).canonicalTitle)
      .map(s => normalizeSeriesGroupingKey(s))
      .filter(Boolean);
    if (candAliasKeys.some(k => workAliasKeys.has(k))) return true;
    return normalizeTextForSearch(cand.titre_serie) === normalizeTextForSearch(work.titre_serie);
  };

  let baseWork: GroupedWork = stripVisualAssetsForHome({ ...work, type: 'anime' });
  if (rows.length > 0) {
    const matchingAll = groupSupabaseCatalog(rows, []).filter(workMatchesTarget);
    if (matchingAll.length > 0) {
      const mergedMatch = mergeGroupedWorks([], matchingAll.map(m => ({ ...m, id: work.id })))[0];
      if (mergedMatch) {
        baseWork = stripVisualAssetsForHome({
          ...mergedMatch,
          type: 'anime',
          synopsis: mergedMatch.synopsis || work.synopsis,
          tmdb_id: mergedMatch.tmdb_id ?? work.tmdb_id,
          episodesCached: true
        });
      }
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
    const regroupedAll = groupSupabaseCatalog(rows, lecteurRows).filter(workMatchesTarget);
    const regrouped =
      regroupedAll.length > 0
        ? mergeGroupedWorks([], regroupedAll.map(m => ({ ...m, id: baseWork.id })))[0]
        : undefined;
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
  filmIds: string[],
  bypassCache = false
): Promise<RawLecteurRow[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();
  const cleanIds = Array.from(new Set(filmIds.map(id => id.trim()).filter(Boolean)));
  if (cleanIds.length === 0) return [];

  if (!baseUrl || !anonKey) {
    return [];
  }

  const cacheKey = [...cleanIds].sort().join(',');
  if (!bypassCache) {
    const cached = LECTEURS_MEM_CACHE.get(cacheKey);
    if (cached && Date.now() - cached.fetchedAt < LECTEURS_TTL_MS) {
      return cached.rows;
    }
  }

  const allLecteurs: RawLecteurRow[] = [];
  try {
    for (let i = 0; i < cleanIds.length; i += 50) {
      const chunk = cleanIds.slice(i, i + 50);
      const inList = formatInFilterList(chunk);
      if (!inList) continue;
      let offset = 0;
      while (true) {
        const res = await fetch(
          `${baseUrl}/rest/v1/lecteurs?select=${LIGHTWEIGHT_LECTEUR_FIELDS}&film_id=in.(${encodeURIComponent(inList)})&order=id.asc&offset=${offset}&limit=1000`,
          { headers: buildSupabaseHeaders(anonKey) }
        );
        if (!res.ok) break;
        const batch = (await res.json()) as RawLecteurRow[];
        allLecteurs.push(...batch);
        if (batch.length < 1000) break;
        offset += 1000;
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
