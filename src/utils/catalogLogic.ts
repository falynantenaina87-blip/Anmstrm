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
  if (
    ['mort', 'dead', 'hs', 'offline', 'inactif', 'inactive', 'down', 'broken', '0', 'false'].includes(
      clean
    )
  ) {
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

export function cleanTitleForSearch(title: string): string {
  let cleaned = title.trim();
  if (!cleaned.includes(' ') && (cleaned.includes('-') || cleaned.includes('_'))) {
    cleaned = cleaned.replace(/-/g, ' ').replace(/_/g, ' ');
  }
  return cleaned
    .replace(/\[(VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|1080P|720P|\d{4})\]/gi, '')
    .replace(/\((VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|1080P|720P|\d{4})\)/gi, '')
    .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ)\s*$/gi, '')
    .replace(/(?:^|\s)(Saison|Season|Part|Partie|Cours|Cour)\s*\d+(?=\s|$)/gi, '')
    .replace(/(?:^|\s)(Episode|Épisode|Ep|Ép)\.?\s*\d+(?=\s|$)/gi, '')
    .replace(/(?:^|\s)S\d{1,2}(?:E\d{1,4})?(?=\s|$)/gi, '')
    .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ)\s*$/gi, '')
    .replace(/[\-:|—–]+\s*$/, '')
    .replace(/\s+/g, ' ')
    .trim();
}

export function buildTitleSearchCandidates(
  titreSerie?: string | null,
  originalTitle?: string | null
): string[] {
  const rawCandidates = [titreSerie, originalTitle].filter(
    (s): s is string => Boolean(s && s.trim())
  );
  const expanded: string[] = [];
  for (const raw of rawCandidates) {
    const cleaned = cleanTitleForSearch(raw);
    if (cleaned) expanded.push(cleaned);
    const beforeColon = cleaned.split(':')[0].split(' - ')[0].trim();
    if (beforeColon.length >= 3 && beforeColon !== cleaned) {
      expanded.push(beforeColon);
    }
  }
  return Array.from(new Set(expanded));
}

export function deriveSeriesTitle(titreSerieRaw?: string | null, titreRaw?: string | null): string {
  const base = (titreSerieRaw || '').trim();
  if (base) {
    const stripped = base.replace(/\s*[—–\-:|]+\s*S\d{1,2}\s*E\d{1,4}.*$/i, '').trim();
    return stripped || base;
  }
  const ep = (titreRaw || '').trim();
  if (!ep) return 'Œuvre sans titre';
  const stripped = ep
    .replace(/\s*[—–\-:|]+\s*S\d{1,2}\s*E\d{1,4}.*$/i, '')
    .replace(/\s+S\d{1,2}\s*E\d{1,4}.*$/i, '')
    .trim();
  return stripped || ep;
}

export function extractSeasonEpisodeFromTitle(
  codeOrTitre?: string | null,
  explicitSeason?: number | string | null,
  explicitEpisode?: number | string | null
): { saison: number; episode: number } {
  const parsedS =
    typeof explicitSeason === 'number'
      ? explicitSeason
      : parseInt(String(explicitSeason ?? ''), 10);
  const parsedE =
    typeof explicitEpisode === 'number'
      ? explicitEpisode
      : parseInt(String(explicitEpisode ?? ''), 10);

  let saison = Number.isFinite(parsedS) && parsedS > 0 ? parsedS : 0;
  let episode = Number.isFinite(parsedE) && parsedE > 0 ? parsedE : 0;

  const titleMatch = (codeOrTitre || '').match(/\bS(\d{1,2})\s*E(\d{1,4})\b/i);
  if (titleMatch) {
    const titleS = parseInt(titleMatch[1], 10);
    const titleE = parseInt(titleMatch[2], 10);
    if (titleS > 0 && (saison === 0 || (saison === 1 && titleS > 1))) {
      saison = titleS;
    }
    if (titleE > 0 && (episode === 0 || (episode === 1 && titleE > 1))) {
      episode = titleE;
    }
  }

  return {
    saison: saison > 0 ? saison : 1,
    episode: episode > 0 ? episode : 1
  };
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
 * Comparaison naturelle pour trier `"Serveur 2 · MOON"` avant `"Serveur 10 · Vidmoly"`.
 */
export function naturalCompare(a: string, b: string): number {
  const re = /(\d+)|(\D+)/g;
  const tokensA = a.toLowerCase().match(re) || [];
  const tokensB = b.toLowerCase().match(re) || [];
  const len = Math.min(tokensA.length, tokensB.length);

  for (let i = 0; i < len; i++) {
    const ta = tokensA[i];
    const tb = tokensB[i];
    const isNumA = /^\d+$/.test(ta);
    const isNumB = /^\d+$/.test(tb);

    if (isNumA && isNumB) {
      const diff = Number(ta) - Number(tb);
      if (diff !== 0) return diff;
    } else if (ta !== tb) {
      return ta.localeCompare(tb, 'fr', { sensitivity: 'base' });
    }
  }
  return tokensA.length - tokensB.length;
}

/**
 * Détecte si un lecteur correspond à VOE / voembed.
 */
export function isVoeLecteur(lecteur: {
  nom_serveur?: string;
  fournisseur?: string;
  url_iframe?: string;
}): boolean {
  const s = (lecteur.nom_serveur || '').toLowerCase();
  const f = (lecteur.fournisseur || '').toLowerCase();
  const u = (lecteur.url_iframe || '').toLowerCase();
  return (
    s.includes('voe') ||
    s.includes('voembed') ||
    f.includes('voe') ||
    f.includes('voembed') ||
    u.includes('voe.') ||
    u.includes('voe-') ||
    u.includes('voembed') ||
    u.includes('/embed-')
  );
}

/**
 * Tri strict des lecteurs d'un épisode :
 * 1. Statut : 'actif' avant 'mort'
 * 2. Langue : VF > MULTI > VFF > VFQ > VOSTFR > VO > Inconnue
 * 3. Priorité hébergeur : VOE / voembed en priorité
 * 4. Nom du serveur : tri naturel sur nom_serveur (ex: Serveur 2 avant Serveur 10)
 */
export function sortLecteurs(lecteurs: MergedLecteur[]): MergedLecteur[] {
  return [...lecteurs].sort((a, b) => {
    const aActif = a.statut.toLowerCase() === 'actif' ? 0 : 1;
    const bActif = b.statut.toLowerCase() === 'actif' ? 0 : 1;
    if (aActif !== bActif) return aActif - bActif;

    const langDiff = getLanguagePriority(a.langue) - getLanguagePriority(b.langue);
    if (langDiff !== 0) return langDiff;

    const aVoe = isVoeLecteur(a) ? 0 : 1;
    const bVoe = isVoeLecteur(b) ? 0 : 1;
    if (aVoe !== bVoe) return aVoe - bVoe;

    return naturalCompare(a.nom_serveur, b.nom_serveur);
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
    return a.cle_tri.localeCompare(b.cle_tri);
  });
}

/**
 * Regroupe les lignes brutes de `public.films` par `(media_type, COALESCE(titre_serie, titre))`
 * puis par `(saison, episode)` pour n'afficher qu'une seule fiche par œuvre.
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

  const worksMap = new Map<
    string,
    {
      meta: {
        titre_serie: string;
        original_title?: string;
        type: WorkType;
        poster_url: string;
        backdrop_url: string;
        synopsis: string;
        release_year: number;
        has_explicit_year: boolean;
        rating: number;
        genres: string[];
        duration?: string;
        tmdb_id?: number;
      };
      episodesMap: Map<
        string,
        {
          titre_serie: string;
          saison: number;
          episode: number;
          code_episode?: string;
          cle_tri: string;
          episode_title: string;
          synopsis: string;
          duration: string;
          lecteurs: MergedLecteur[];
          sourceFilmIds: Set<string>;
          languages: Set<LanguageCode>;
        }
      >;
    }
  >();

  for (const film of filmRows) {
    const rawRec = film as unknown as Record<string, unknown>;
    const rawEpTitle = pickString(rawRec, ['titre', 'title', 'nom', 'episode_title']);
    const rawCodeEp = pickString(rawRec, ['code_episode']) || undefined;
    const rawSeriesTitle = deriveSeriesTitle(
      pickString(rawRec, ['titre_serie', 'series_title', 'nom_serie', 'anime_title']),
      rawEpTitle
    );
    const workType = normalizeWorkType(film.media_type ?? film.type);
    const workGroupKey = `${workType}::${rawSeriesTitle.toLowerCase()}`;

    const { saison: saisonNum, episode: episodeNum } = extractSeasonEpisodeFromTitle(
      rawCodeEp || rawEpTitle,
      film.saison,
      film.episode
    );

    const parsedRating =
      typeof film.rating === 'number' ? film.rating : parseFloat(String(film.rating ?? '0'));
    const ratingVal = Number.isFinite(parsedRating) ? parsedRating : 0;
    const parsedYear = pickNumber(rawRec, ['annee', 'release_year', 'year']);
    const hasExplicitYear = Boolean(parsedYear && parsedYear > 1900);
    const yearVal = hasExplicitYear ? Math.floor(parsedYear!) : new Date().getFullYear();
    const genresList = normalizeGenres(film.genres);
    const rawPoster = pickString(rawRec, [
      'poster_url',
      'poster',
      'affiche',
      'image_url',
      'image',
      'cover_url',
      'cover',
      'poster_path'
    ]);
    const rawBackdrop = pickString(rawRec, [
      'backdrop_url',
      'backdrop',
      'banniere',
      'banner_url',
      'backdrop_path'
    ]);
    const posterUrl = normalizeImageUrl(rawPoster, false);
    const backdropUrl = normalizeImageUrl(rawBackdrop || rawPoster, true);
    const synopsisText = pickString(rawRec, ['synopsis', 'description', 'overview', 'resume']);
    const filmIdStr = String(film.id ?? '').trim();
    const parsedTmdbId = pickNumber(rawRec, ['tmdb_id', 'id_tmdb', 'tmdb']);
    const validTmdbId = parsedTmdbId && parsedTmdbId > 0 ? Math.floor(parsedTmdbId) : undefined;
    const origTitle = pickString(rawRec, ['original_title', 'titre_original']) || undefined;

    if (!worksMap.has(workGroupKey)) {
      worksMap.set(workGroupKey, {
        meta: {
          titre_serie: rawSeriesTitle,
          original_title: origTitle,
          type: workType,
          poster_url: posterUrl,
          backdrop_url: backdropUrl,
          synopsis: synopsisText,
          release_year: yearVal,
          has_explicit_year: hasExplicitYear,
          rating: ratingVal,
          genres: genresList,
          duration: film.duration || undefined,
          tmdb_id: validTmdbId
        },
        episodesMap: new Map()
      });
    } else {
      const workEntry = worksMap.get(workGroupKey)!;
      workEntry.meta = {
        ...workEntry.meta,
        original_title: workEntry.meta.original_title || origTitle,
        rating: Math.max(workEntry.meta.rating, ratingVal),
        release_year:
          workEntry.meta.has_explicit_year || !hasExplicitYear ? workEntry.meta.release_year : yearVal,
        has_explicit_year: workEntry.meta.has_explicit_year || hasExplicitYear,
        backdrop_url: workEntry.meta.backdrop_url || backdropUrl,
        poster_url: workEntry.meta.poster_url || posterUrl,
        synopsis: workEntry.meta.synopsis || synopsisText,
        genres: workEntry.meta.genres.length > 0 ? workEntry.meta.genres : genresList,
        duration: workEntry.meta.duration || film.duration || undefined,
        tmdb_id: workEntry.meta.tmdb_id ?? validTmdbId
      };
    }

    const workEntry = worksMap.get(workGroupKey)!;
    const epKey = `${workGroupKey}::S${saisonNum}E${episodeNum}`;
    const defaultCleTri = `${String(saisonNum).padStart(3, '0')}|${String(episodeNum).padStart(4, '0')}`;
    const cleTriVal =
      film.cle_tri != null && String(film.cle_tri).trim() !== ''
        ? String(film.cle_tri).trim()
        : defaultCleTri;

    if (!workEntry.episodesMap.has(epKey)) {
      workEntry.episodesMap.set(epKey, {
        titre_serie: rawSeriesTitle,
        saison: saisonNum,
        episode: episodeNum,
        code_episode: rawCodeEp,
        cle_tri: cleTriVal,
        episode_title:
          rawEpTitle || (workType === 'film' ? rawSeriesTitle : `Épisode ${episodeNum}`),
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

    const attachedLecteurs = filmIdStr ? lecteursByFilmId.get(filmIdStr) || [] : [];
    for (const l of attachedLecteurs) {
      const resolvedLang = normalizeLanguage(l.langue || film.langue);
      if (resolvedLang !== 'Inconnue') {
        epEntry.languages.add(resolvedLang);
      }
      epEntry.lecteurs.push({
        id: String(l.id ?? '').trim(),
        film_id: String(l.film_id ?? '').trim(),
        nom_serveur: (l.nom_serveur || 'Serveur').trim(),
        fournisseur: l.fournisseur?.trim() || undefined,
        url_iframe: normalizeStreamUrl(l.url_iframe),
        langue: resolvedLang,
        statut: normalizeServerStatus(l.statut),
        qualite: (l.qualite || 'HD').trim()
      });
    }
  }

  const works: GroupedWork[] = [];
  for (const [workGroupKey, entry] of worksMap.entries()) {
    const episodes: GroupedEpisode[] = [];
    const workLanguages = new Set<LanguageCode>();
    const seasonsSet = new Set<number>();

    for (const [epKey, ep] of entry.episodesMap.entries()) {
      const dedupedLecteurs = Array.from(
        new Map(ep.lecteurs.map(l => [`${l.nom_serveur.toLowerCase()}::${l.url_iframe}`, l])).values()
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
        code_episode: ep.code_episode,
        cle_tri: ep.cle_tri,
        episode_title: ep.episode_title,
        synopsis: ep.synopsis || entry.meta.synopsis,
        duration: ep.duration,
        languages: sortedLanguages,
        lecteurs: sortedLecteurs,
        sourceFilmIds: Array.from(ep.sourceFilmIds),
        lecteursLoaded: lecteurRows.length > 0
      });
    }

    const sortedEpisodes = sortEpisodes(episodes);
    const sortedSeasons = Array.from(seasonsSet).sort((a, b) => a - b);
    const sortedWorkLangs = Array.from(workLanguages).sort(
      (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
    );

    works.push({
      id: `work-${workGroupKey.replace(/[^a-z0-9]+/g, '-')}`,
      titre_serie: entry.meta.titre_serie,
      original_title: entry.meta.original_title,
      type: entry.meta.type,
      poster_url: entry.meta.poster_url,
      backdrop_url: entry.meta.backdrop_url,
      synopsis: entry.meta.synopsis,
      release_year: entry.meta.release_year,
      has_explicit_year: entry.meta.has_explicit_year,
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

export function mergeLecteursIntoEpisode(
  episode: GroupedEpisode,
  lecteurRows: RawLecteurRow[]
): GroupedEpisode {
  const langs = new Set<LanguageCode>(episode.languages);
  const byKey = new Map<string, MergedLecteur>();

  for (const existing of episode.lecteurs) {
    byKey.set(`${existing.nom_serveur.toLowerCase()}::${existing.url_iframe}`, existing);
  }

  for (const row of lecteurRows) {
    const rawRec = row as unknown as Record<string, unknown>;
    const url = normalizeStreamUrl(
      row.url_iframe || pickString(rawRec, ['url', 'embed_url', 'stream_url', 'lien'])
    );
    if (!url) continue;

    const resolvedLang = normalizeLanguage(row.langue);
    if (resolvedLang !== 'Inconnue') {
      langs.add(resolvedLang);
    }

    const serveur = (
      row.nom_serveur ||
      pickString(rawRec, ['serveur', 'server_name', 'name']) ||
      row.fournisseur ||
      'Serveur'
    ).trim();
    const dedupKey = `${serveur.toLowerCase()}::${url}`;
    byKey.set(dedupKey, {
      id: String(row.id ?? '').trim(),
      film_id: String(row.film_id ?? '').trim(),
      nom_serveur: serveur,
      fournisseur: row.fournisseur?.trim() || undefined,
      url_iframe: url,
      langue: resolvedLang,
      statut: normalizeServerStatus(row.statut),
      qualite: (row.qualite || 'HD').trim()
    });
  }

  const sortedLecteurs = sortLecteurs(Array.from(byKey.values()));
  const sortedLanguages = Array.from(langs).sort(
    (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
  );

  return {
    ...episode,
    languages: sortedLanguages,
    lecteurs: sortedLecteurs,
    lecteursLoaded: true
  };
}

export function mergeGroupedWorks(
  existing: GroupedWork[],
  incoming: GroupedWork[]
): GroupedWork[] {
  const byId = new Map<string, GroupedWork>();
  for (const w of existing) {
    byId.set(w.id, w);
  }

  for (const next of incoming) {
    const prev = byId.get(next.id);
    if (!prev) {
      byId.set(next.id, next);
      continue;
    }

    const epMap = new Map<string, GroupedEpisode>();
    for (const ep of prev.episodes) {
      epMap.set(ep.key, ep);
    }

    for (const ep of next.episodes) {
      const prevEp = epMap.get(ep.key);
      if (!prevEp) {
        epMap.set(ep.key, ep);
      } else {
        const mergedSourceIds = Array.from(new Set([...prevEp.sourceFilmIds, ...ep.sourceFilmIds]));
        const mergedLangs = Array.from(new Set([...prevEp.languages, ...ep.languages])).sort(
          (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
        );
        const lecteursMap = new Map<string, MergedLecteur>();
        for (const l of [...prevEp.lecteurs, ...ep.lecteurs]) {
          lecteursMap.set(`${l.nom_serveur.toLowerCase()}::${l.url_iframe}`, l);
        }
        epMap.set(ep.key, {
          ...prevEp,
          code_episode: prevEp.code_episode || ep.code_episode,
          synopsis: prevEp.synopsis || ep.synopsis,
          sourceFilmIds: mergedSourceIds,
          languages: mergedLangs,
          lecteurs: sortLecteurs(Array.from(lecteursMap.values())),
          lecteursLoaded: Boolean(prevEp.lecteursLoaded || ep.lecteursLoaded)
        });
      }
    }

    const mergedEpisodes = sortEpisodes(Array.from(epMap.values()));
    const mergedSeasons = Array.from(new Set(mergedEpisodes.map(e => e.saison))).sort(
      (a, b) => a - b
    );
    const mergedLangs = Array.from(
      new Set([...prev.availableLanguages, ...next.availableLanguages])
    ).sort((a, b) => getLanguagePriority(a) - getLanguagePriority(b));

    byId.set(next.id, {
      ...prev,
      original_title: prev.original_title || next.original_title,
      poster_url: prev.poster_url || next.poster_url,
      backdrop_url: prev.backdrop_url || next.backdrop_url,
      synopsis: prev.synopsis || next.synopsis,
      release_year: prev.has_explicit_year || !next.has_explicit_year ? prev.release_year : next.release_year,
      has_explicit_year: Boolean(prev.has_explicit_year || next.has_explicit_year),
      rating: Math.max(prev.rating, next.rating),
      tmdb_id: prev.tmdb_id ?? next.tmdb_id,
      genres: prev.genres.length > 0 ? prev.genres : next.genres,
      seasons: mergedSeasons,
      episodes: mergedEpisodes,
      availableLanguages: mergedLangs
    });
  }

  return Array.from(byId.values());
}
