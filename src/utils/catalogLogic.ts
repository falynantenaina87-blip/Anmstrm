import {
  RawFilmRow,
  RawLecteurRow,
  MergedLecteur,
  GroupedEpisode,
  GroupedWork,
  LanguageCode,
  WorkType,
  ServerStatus
} from '../types';

const LANGUAGE_ORDER: Record<LanguageCode, number> = {
  VF: 0,
  MULTI: 1,
  VFF: 2,
  VFQ: 3,
  VOSTFR: 4,
  VO: 5,
  Inconnue: 6
};

export function normalizeLanguage(raw?: string | null): LanguageCode {
  if (!raw) return 'Inconnue';
  const upper = raw.trim().toUpperCase();
  if (upper === 'VF' || upper === 'FR' || upper === 'FRENCH') return 'VF';
  if (upper === 'MULTI') return 'MULTI';
  if (upper === 'VFF' || upper === 'TRUEFRENCH') return 'VFF';
  if (upper === 'VFQ') return 'VFQ';
  if (upper === 'VOSTFR' || upper === 'SUBFRENCH' || upper === 'VOST') return 'VOSTFR';
  if (upper === 'VO' || upper === 'ENG' || upper === 'RAW') return 'VO';
  return 'Inconnue';
}

export function getLanguagePriority(lang: LanguageCode): number {
  return LANGUAGE_ORDER[lang] ?? 6;
}

function normalizeWorkType(raw?: string | null): WorkType {
  const clean = (raw || '').trim().toLowerCase();
  if (clean === 'film' || clean === 'movie') return 'film';
  if (clean === 'anime' || clean === 'animé') return 'anime';
  return 'serie';
}

function normalizeServerStatus(raw?: string | null): ServerStatus {
  const clean = (raw || '').trim().toLowerCase();
  if (!clean) return 'actif';
  if (['mort', 'dead', 'hs', 'offline', 'inactif', 'inactive', 'down', 'broken', '0', 'false'].includes(clean)) {
    return 'mort';
  }
  return 'actif';
}

export function normalizeImageUrl(raw?: string | null, isBackdrop = false): string {
  const clean = (raw || '').trim();
  if (!clean || clean.toLowerCase() === 'null') return '';
  if (clean.startsWith('//')) return `https:${clean}`;
  if (clean.startsWith('/')) {
    return `https://image.tmdb.org/t/p/${isBackdrop ? 'w1280' : 'w500'}${clean}`;
  }
  return clean;
}

function normalizeStreamUrl(raw?: string | null): string {
  const clean = (raw || '').trim();
  if (!clean) return '';
  if (clean.startsWith('//')) return `https:${clean}`;
  return clean;
}

function pickString(row: Record<string, unknown>, keys: string[]): string {
  for (const key of keys) {
    const val = row[key];
    if (typeof val === 'string' && val.trim()) {
      return val.trim();
    }
  }
  return '';
}

function pickNumber(row: Record<string, unknown>, keys: string[]): number | undefined {
  for (const key of keys) {
    const val = row[key];
    if (typeof val === 'number' && Number.isFinite(val)) return val;
    if (typeof val === 'string' && val.trim()) {
      const parsed = Number(val);
      if (Number.isFinite(parsed)) return parsed;
    }
  }
  return undefined;
}

function normalizeGenres(raw?: string[] | string | null): string[] {
  if (Array.isArray(raw)) {
    return raw.map(g => String(g).trim()).filter(Boolean);
  }
  if (typeof raw === 'string') {
    return raw
      .replace(/^[\[{]|[}\]]$/g, '')
      .split(',')
      .map(g => g.trim().replace(/^["']|["']$/g, ''))
      .filter(Boolean);
  }
  return [];
}

/**
 * Tri strict des lecteurs d'un épisode :
 * 1. Statut : 'actif' avant 'mort'
 * 2. Langue : VF > MULTI > VFF > VFQ > VOSTFR > VO > Inconnue
 * 3. Nom du serveur : ordre alphabétique (nom_serveur ASC)
 */
export function sortLecteurs(lecteurs: MergedLecteur[]): MergedLecteur[] {
  return [...lecteurs].sort((a, b) => {
    const aActif = a.statut.toLowerCase() === 'actif' ? 0 : 1;
    const bActif = b.statut.toLowerCase() === 'actif' ? 0 : 1;
    if (aActif !== bActif) return aActif - bActif;

    const langDiff = getLanguagePriority(a.langue) - getLanguagePriority(b.langue);
    if (langDiff !== 0) return langDiff;

    return a.nom_serveur.localeCompare(b.nom_serveur, 'fr', { sensitivity: 'base' });
  });
}

/**
 * Tri strict des épisodes :
 * saison ASC -> episode ASC -> cle_tri ASC
 */
export function sortEpisodes(episodes: GroupedEpisode[]): GroupedEpisode[] {
  return [...episodes].sort((a, b) => {
    if (a.saison !== b.saison) return a.saison - b.saison;
    if (a.episode !== b.episode) return a.episode - b.episode;
    return a.cle_tri - b.cle_tri;
  });
}

/**
 * Regroupe les lignes brutes de `public.films` par `titre_serie + saison + episode`
 * afin de fusionner les lecteurs de différentes fiches (ex: VF + VOSTFR) dans un seul épisode,
 * puis regroupe les épisodes par `titre_serie` pour construire le catalogue.
 */
export function groupSupabaseCatalog(
  filmRows: RawFilmRow[],
  lecteurRows: RawLecteurRow[]
): GroupedWork[] {
  const lecteursByFilmId = new Map<string, RawLecteurRow[]>();
  for (const row of lecteurRows) {
    const rawRec = row as unknown as Record<string, unknown>;
    const rawFilmId = String(row.film_id ?? '').trim();
    const rawUrl = normalizeStreamUrl(
      row.url_iframe || pickString(rawRec, ['url', 'embed_url', 'stream_url', 'lien'])
    );
    if (!rawFilmId || !rawUrl) continue;
    const normalizedRow: RawLecteurRow = {
      ...row,
      url_iframe: rawUrl,
      nom_serveur: row.nom_serveur || pickString(rawRec, ['serveur', 'server_name', 'name']) || 'Serveur'
    };
    const existing = lecteursByFilmId.get(rawFilmId) || [];
    existing.push(normalizedRow);
    lecteursByFilmId.set(rawFilmId, existing);
  }

  const worksMap = new Map<string, {
    meta: {
      titre_serie: string;
      original_title?: string;
      type: WorkType;
      poster_url: string;
      backdrop_url: string;
      synopsis: string;
      release_year: number;
      rating: number;
      genres: string[];
      duration?: string;
      tmdb_id?: number;
    };
    episodesMap: Map<string, {
      titre_serie: string;
      saison: number;
      episode: number;
      cle_tri: number;
      episode_title: string;
      synopsis: string;
      duration: string;
      lecteurs: MergedLecteur[];
      sourceFilmIds: Set<string>;
      languages: Set<LanguageCode>;
    }>;
  }>();

  for (const film of filmRows) {
    const rawRec = film as unknown as Record<string, unknown>;
    const rawSeriesTitle =
      pickString(rawRec, ['titre_serie', 'series_title', 'nom_serie', 'anime_title']) ||
      pickString(rawRec, ['titre', 'title', 'nom']) ||
      'Œuvre sans titre';
    const seriesKey = rawSeriesTitle.toLowerCase();
    const workType = normalizeWorkType(film.type);
    const parsedSaison = typeof film.saison === 'number' ? film.saison : parseInt(String(film.saison ?? '1'), 10);
    const saisonNum = Number.isFinite(parsedSaison) && parsedSaison > 0 ? parsedSaison : 1;
    const parsedEpisode = typeof film.episode === 'number' ? film.episode : parseInt(String(film.episode ?? '1'), 10);
    const episodeNum = Number.isFinite(parsedEpisode) && parsedEpisode > 0 ? parsedEpisode : 1;
    const parsedRating = typeof film.rating === 'number' ? film.rating : parseFloat(String(film.rating ?? '0'));
    const ratingVal = Number.isFinite(parsedRating) ? parsedRating : 0;
    const parsedYear = pickNumber(rawRec, ['release_year', 'annee', 'year']);
    const yearVal = parsedYear && parsedYear > 1900 ? Math.floor(parsedYear) : new Date().getFullYear();
    const genresList = normalizeGenres(film.genres);
    const rawPoster = pickString(rawRec, ['poster_url', 'poster', 'affiche', 'image_url', 'image', 'cover_url', 'cover', 'poster_path']);
    const rawBackdrop = pickString(rawRec, ['backdrop_url', 'backdrop', 'banniere', 'banner_url', 'backdrop_path']);
    const posterUrl = normalizeImageUrl(rawPoster, false);
    const backdropUrl = normalizeImageUrl(rawBackdrop || rawPoster, true);
    const synopsisText = pickString(rawRec, ['synopsis', 'description', 'overview', 'resume']);
    const filmIdStr = String(film.id ?? '').trim();
    const parsedTmdbId = pickNumber(rawRec, ['tmdb_id', 'id_tmdb', 'tmdb']);
    const validTmdbId = parsedTmdbId && parsedTmdbId > 0 ? Math.floor(parsedTmdbId) : undefined;
    const origTitle = pickString(rawRec, ['original_title', 'titre_original']) || undefined;

    if (!worksMap.has(seriesKey)) {
      worksMap.set(seriesKey, {
        meta: {
          titre_serie: rawSeriesTitle,
          original_title: origTitle,
          type: workType,
          poster_url: posterUrl,
          backdrop_url: backdropUrl,
          synopsis: synopsisText,
          release_year: yearVal,
          rating: ratingVal,
          genres: genresList,
          duration: film.duration || undefined,
          tmdb_id: validTmdbId
        },
        episodesMap: new Map()
      });
    } else {
      const workEntry = worksMap.get(seriesKey)!;
      workEntry.meta = {
        ...workEntry.meta,
        original_title: workEntry.meta.original_title || origTitle,
        rating: Math.max(workEntry.meta.rating, ratingVal),
        backdrop_url: workEntry.meta.backdrop_url || backdropUrl,
        poster_url: workEntry.meta.poster_url || posterUrl,
        synopsis: workEntry.meta.synopsis || synopsisText,
        genres: workEntry.meta.genres.length > 0 ? workEntry.meta.genres : genresList,
        duration: workEntry.meta.duration || film.duration || undefined,
        tmdb_id: workEntry.meta.tmdb_id ?? validTmdbId
      };
    }

    const workEntry = worksMap.get(seriesKey)!;
    const epKey = `${seriesKey}::S${saisonNum}E${episodeNum}`;
    const parsedCleTri = typeof film.cle_tri === 'number' ? film.cle_tri : parseInt(String(film.cle_tri ?? ''), 10);
    const defaultCleTri = saisonNum * 10000 + episodeNum;
    const cleTriVal = Number.isFinite(parsedCleTri) ? parsedCleTri : defaultCleTri;

    if (!workEntry.episodesMap.has(epKey)) {
      workEntry.episodesMap.set(epKey, {
        titre_serie: rawSeriesTitle,
        saison: saisonNum,
        episode: episodeNum,
        cle_tri: cleTriVal,
        episode_title: pickString(rawRec, ['titre', 'title', 'nom', 'episode_title']) || (workType === 'film' ? 'Film Complet' : `Épisode ${episodeNum}`),
        synopsis: synopsisText,
        duration: (film.duration || '').trim() || (workType === 'film' ? 'Film' : '24 min'),
        lecteurs: [],
        sourceFilmIds: new Set(),
        languages: new Set()
      });
    }

    const epEntry = workEntry.episodesMap.get(epKey)!;
    if (filmIdStr) {
      epEntry.sourceFilmIds.add(filmIdStr);
    }

    const rowLang = normalizeLanguage(film.langue);
    if (rowLang !== 'Inconnue') {
      epEntry.languages.add(rowLang);
    }

    const attachedLecteurs = filmIdStr ? (lecteursByFilmId.get(filmIdStr) || []) : [];
    for (const l of attachedLecteurs) {
      const resolvedLang = normalizeLanguage(l.langue || film.langue);
      if (resolvedLang !== 'Inconnue') {
        epEntry.languages.add(resolvedLang);
      }
      epEntry.lecteurs.push({
        id: String(l.id ?? '').trim(),
        film_id: String(l.film_id ?? '').trim(),
        nom_serveur: (l.nom_serveur || 'Serveur').trim(),
        url_iframe: normalizeStreamUrl(l.url_iframe),
        langue: resolvedLang,
        statut: normalizeServerStatus(l.statut),
        qualite: (l.qualite || 'HD').trim()
      });
    }
  }

  const works: GroupedWork[] = [];
  for (const [seriesKey, entry] of worksMap.entries()) {
    const episodes: GroupedEpisode[] = [];
    const workLanguages = new Set<LanguageCode>();
    const seasonsSet = new Set<number>();

    for (const [epKey, ep] of entry.episodesMap.entries()) {
      const dedupedLecteurs = Array.from(
        new Map(
          ep.lecteurs.map(l => [`${l.nom_serveur.toLowerCase()}::${l.url_iframe}`, l])
        ).values()
      );
      const sortedLecteurs = sortLecteurs(dedupedLecteurs);
      const sortedLanguages = Array.from(ep.languages).sort(
        (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
      );
      sortedLanguages.forEach(l => workLanguages.add(l));
      seasonsSet.add(ep.saison);

      episodes.push({
        key: epKey,
        titre_serie: ep.titre_serie,
        saison: ep.saison,
        episode: ep.episode,
        cle_tri: ep.cle_tri,
        episode_title: ep.episode_title,
        synopsis: ep.synopsis || entry.meta.synopsis,
        duration: ep.duration,
        languages: sortedLanguages,
        lecteurs: sortedLecteurs,
        sourceFilmIds: Array.from(ep.sourceFilmIds)
      });
    }

    const sortedEpisodes = sortEpisodes(episodes);
    const sortedSeasons = Array.from(seasonsSet).sort((a, b) => a - b);
    const sortedWorkLangs = Array.from(workLanguages).sort(
      (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
    );

    works.push({
      id: `work-${seriesKey.replace(/[^a-z0-9]+/g, '-')}`,
      titre_serie: entry.meta.titre_serie,
      original_title: entry.meta.original_title,
      type: entry.meta.type,
      poster_url: entry.meta.poster_url,
      backdrop_url: entry.meta.backdrop_url,
      synopsis: entry.meta.synopsis,
      release_year: entry.meta.release_year,
      rating: entry.meta.rating,
      genres: entry.meta.genres,
      duration: entry.meta.duration,
      tmdb_id: entry.meta.tmdb_id,
      seasons: sortedSeasons,
      episodes: sortedEpisodes,
      availableLanguages: sortedWorkLangs
    });
  }

  return works;
}

/**
 * Recherche intelligente avec classement par pertinence :
 * 1. Correspondance exacte du titre
 * 2. Le titre commence par la requête
 * 3. Un mot du titre commence par la requête
 * 4. Contient la requête dans le titre ou titre original
 * 5. Contient la requête dans les genres ou le synopsis
 */
export function smartSearchWorks(works: GroupedWork[], rawQuery: string): GroupedWork[] {
  const query = rawQuery.trim().toLowerCase();
  if (!query) return works;

  const getScore = (work: GroupedWork): number => {
    const title = (work.titre_serie || '').toLowerCase();
    const orig = (work.original_title || '').toLowerCase();

    if (title === query || orig === query) return 100;
    if (title.startsWith(query) || orig.startsWith(query)) return 80;

    const words = `${title} ${orig}`.split(/[\s:,\-!?]+/);
    if (words.some(w => w.startsWith(query))) return 60;

    if (title.includes(query) || orig.includes(query)) return 40;
    if ((work.genres || []).some(g => g.toLowerCase().includes(query))) return 20;
    if ((work.synopsis || '').toLowerCase().includes(query)) return 10;

    return 0;
  };

  return works
    .map(work => ({ work, score: getScore(work) }))
    .filter(item => item.score > 0)
    .sort((a, b) => {
      if (b.score !== a.score) return b.score - a.score;
      if (a.work.titre_serie.length !== b.work.titre_serie.length) {
        return a.work.titre_serie.length - b.work.titre_serie.length;
      }
      return b.work.rating - a.work.rating;
    })
    .map(item => item.work);
}
