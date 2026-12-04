import { GroupedWork, RawFilmRow, RawLecteurRow } from '../types';
import { groupSupabaseCatalog } from '../utils/catalogLogic';

const TMDB_IMAGE_BASE = 'https://image.tmdb.org/t/p';

function normalizeSupabaseUrl(rawUrl: string): string {
  return rawUrl.trim().replace(/\/+$/, '');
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
  if (!cleanTmdbKey) {
    return works;
  }

  // Enrichissement TMDB optionnel uniquement pour les œuvres ayant un tmdb_id et des visuels/synopsis manquants
  const enriched = await Promise.all(
    works.map(async work => {
      if (!work.tmdb_id || (work.poster_url && work.backdrop_url && work.synopsis)) {
        return work;
      }
      try {
        const mediaType = work.type === 'film' ? 'movie' : 'tv';
        const res = await fetch(
          `https://api.themoviedb.org/3/${mediaType}/${work.tmdb_id}?api_key=${encodeURIComponent(cleanTmdbKey)}&language=fr-FR`
        );
        if (!res.ok) return work;
        const data = await res.json();
        return {
          ...work,
          poster_url:
            work.poster_url ||
            (data.poster_path ? `${TMDB_IMAGE_BASE}/w500${data.poster_path}` : ''),
          backdrop_url:
            work.backdrop_url ||
            (data.backdrop_path ? `${TMDB_IMAGE_BASE}/w1280${data.backdrop_path}` : ''),
          synopsis: work.synopsis || data.overview || ''
        };
      } catch {
        return work;
      }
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
