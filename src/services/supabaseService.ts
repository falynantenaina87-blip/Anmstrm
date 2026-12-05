import { GroupedWork, RawFilmRow, RawLecteurRow } from '../types';
import { groupSupabaseCatalog } from '../utils/catalogLogic';

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p';

function normalizeSupabaseUrl(rawUrl: string): string {
  return rawUrl.trim().replace(/\/+$/, '');
}

function cleanTitleForSearch(title: string): string {
  return title
    .replace(/\((VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB)\)/gi, '')
    .replace(/\b(Saison|Season|Part|Partie|Cours|Cour)\s*\d+\b/gi, '')
    .replace(/\s+/g, ' ')
    .trim();
}

async function tmdbFetchJson(pathWithParams: string, apiKey: string): Promise<Record<string, unknown> | null> {
  const isBearer = apiKey.length > 40 || apiKey.startsWith('eyJ');
  const url = isBearer
    ? `https://api.themoviedb.org/3${pathWithParams}`
    : `https://api.themoviedb.org/3${pathWithParams}${pathWithParams.includes('?') ? '&' : '?'}api_key=${encodeURIComponent(apiKey)}`;

  try {
    const res = await fetch(url, {
      headers: isBearer
        ? { Authorization: `Bearer ${apiKey}`, Accept: 'application/json' }
        : { Accept: 'application/json' }
    });
    if (!res.ok) return null;
    return (await res.json()) as Record<string, unknown>;
  } catch {
    return null;
  }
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
    const data =
      (await tmdbFetchJson(`/${preferredType}/${work.tmdb_id}?language=fr-FR`, apiKey)) ||
      (await tmdbFetchJson(`/${fallbackType}/${work.tmdb_id}?language=fr-FR`, apiKey));
    if (data) return extract(data);
  }

  const candidates = Array.from(
    new Set(
      [work.titre_serie, work.original_title]
        .filter((s): s is string => Boolean(s))
        .map(cleanTitleForSearch)
        .filter(Boolean)
    )
  );

  for (const title of candidates) {
    const encoded = encodeURIComponent(title);
    for (const ep of [
      `/search/${preferredType}?query=${encoded}&language=fr-FR&include_adult=false`,
      `/search/multi?query=${encoded}&language=fr-FR&include_adult=false`
    ]) {
      const res = await tmdbFetchJson(ep, apiKey);
      const results = Array.isArray(res?.results) ? (res?.results as Record<string, unknown>[]) : [];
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

export async function fetchSupabaseCatalog(
  supabaseUrl: string,
  supabaseAnonKey: string,
  tmdbApiKey?: string
): Promise<GroupedWork[]> {
  const baseUrl = normalizeSupabaseUrl(supabaseUrl);
  const anonKey = supabaseAnonKey.trim();

  if (!baseUrl || !anonKey) {
    throw new Error('Veuillez configurer l’URL Supabase et la clé publique anon.');
  }

  const headers: HeadersInit = {
    apikey: anonKey,
    Authorization: `Bearer ${anonKey}`,
    Accept: 'application/json'
  };

  const [filmsRes, lecteursRes] = await Promise.all([
    fetch(`${baseUrl}/rest/v1/films?select=*`, { headers }),
    fetch(`${baseUrl}/rest/v1/lecteurs?select=*`, { headers })
  ]);

  if (!filmsRes.ok) {
    throw new Error(`Erreur Supabase (films) : HTTP ${filmsRes.status}`);
  }
  if (!lecteursRes.ok) {
    throw new Error(`Erreur Supabase (lecteurs) : HTTP ${lecteursRes.status}`);
  }

  const [filmRows, lecteurRows]: [RawFilmRow[], RawLecteurRow[]] = await Promise.all([
    filmsRes.json(),
    lecteursRes.json()
  ]);

  const works = groupSupabaseCatalog(filmRows, lecteurRows);
  const cleanTmdbKey = (tmdbApiKey || '').trim();

  const enriched = await Promise.all(
    works.map(async work => {
      if (work.poster_url && work.backdrop_url && work.synopsis) {
        return work;
      }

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

      return {
        ...work,
        poster_url: poster,
        backdrop_url: backdrop || poster,
        synopsis,
        tmdb_id: tmdbId
      };
    })
  );

  return enriched;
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
