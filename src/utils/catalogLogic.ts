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

const TRAILING_EPISODE_BLOCK_RE = /(?:\s*[—–\-:|]+\s*|\s+)S\d{1,2}\s*E\d{1,4}.*$/i;
const PAREN_OR_BRACKET_SEASON_RE =
  /\s*[\(\[]\s*(?:Saison|Season|Part|Partie|Cours|Cour|S)\s*(\d{1,2})\s*[\)\]]\s*$/i;
const EXPLICIT_SEASON_SUFFIX_RE =
  /(?:\s*[—–\-:|]+\s*|\s+)(?:Saison|Season|Part|Partie|Cours|Cour|S)\s*(\d{1,2})\s*$/i;
const ORDINAL_SEASON_SUFFIX_RE =
  /(?:\s*[—–\-:|]+\s*|\s+)(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th|sixth|6th|seventh|7th|eighth|8th|ninth|9th|tenth|10th)\s+season\s*$/i;
const FINAL_SEASON_SUFFIX_RE = /(?:\s*[—–\-:|]+\s*|\s+)(?:the\s+)?final\s+season\s*$/i;
const ACT_SEASON_SUFFIX_RE = /(?:\s*[—–\-:|]+\s*|\s+)Act\s*(II|III|IV|V|[2-9]|1\d)\s*$/i;
const TRAILING_NUMBER_RE = /^(.{3,}?)\s+(\d{1,2})\s*$/;
const ROMAN_SEASON_SUFFIX_RE = /^(.{3,}?)\s+(II|III|IV|V)\s*$/;
const DOUBLE_EPISODE_X_RE = /\b(\d{2,3})\s*[xX]\s*(\d{2,3})\b/;
const PROTECTED_NUMBER_PREFIX_RE =
  /(?:no\.?|n°|num(?:ero|éro)?|vol\.?|tome|chap(?:itre)?|type|code|area|zone|#)\s*$/i;
const SCRAPER_PREFIX_RE =
  /^(?:regarder\s+gratuitement(?:\s+en\s+streaming)?|regarder(?:\s+en\s+streaming)?|voir(?:\s+en\s+streaming)?|streaming(?:\s+vf|\s+vostfr)?|telecharger|télécharger)\s*[:\-–—]?\s*/i;
const SEPARATOR_SPLIT_RE = /\s+(?:—|–|−|-|:|\|)\s+/;

export function normalizeTypography(raw: string): string {
  return raw
    .replace(/\u00A0/g, ' ')
    .replace(/[\u2018\u2019\u02BC\u2032`´]/g, "'")
    .replace(/[\u201C\u201D]/g, '"')
    .replace(/[—–−]/g, '-')
    .replace(/\s+/g, ' ')
    .trim();
}

export function normalizeTextForSearch(raw: string): string {
  return normalizeTypography(raw)
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/\s+/g, ' ')
    .trim();
}

export function normalizeSeriesGroupingKey(raw: string): string {
  return normalizeTextForSearch(raw)
    .replace(/[^a-z0-9]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

export function deduplicateRepeatedTitle(raw: string): string {
  let clean = normalizeTypography(raw);
  if (!clean) return '';

  const parts = clean
    .split(SEPARATOR_SPLIT_RE)
    .map(p => p.trim())
    .filter(Boolean);

  if (parts.length >= 2) {
    const firstNorm = normalizeSeriesGroupingKey(parts[0]);
    const secondNorm = normalizeSeriesGroupingKey(parts[1]);
    if (
      firstNorm &&
      secondNorm &&
      (firstNorm === secondNorm ||
        secondNorm.startsWith(firstNorm) ||
        firstNorm.startsWith(secondNorm))
    ) {
      const best = parts[0].length >= parts[1].length ? parts[0] : parts[1];
      const rest = parts.slice(2);
      clean = rest.length === 0 ? best : `${best} - ${rest.join(' - ')}`;
    }
  }
  return clean.trim();
}

export function cleanTitleForSearch(title: string): string {
  let cleaned = normalizeTypography(title);
  if (!cleaned.includes(' ') && (cleaned.includes('-') || cleaned.includes('_'))) {
    cleaned = cleaned.replace(/-/g, ' ').replace(/_/g, ' ');
  }
  cleaned = cleaned
    .replace(SCRAPER_PREFIX_RE, '')
    .replace(/\[(VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|FHD|4K|1080P|720P|480P|STREAMING|ANIME|ANIMÉ|\d{4})\]/gi, ' ')
    .replace(/\((VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|FHD|4K|1080P|720P|480P|STREAMING|ANIME|ANIMÉ|\d{4})\)/gi, ' ')
    .replace(TRAILING_EPISODE_BLOCK_RE, '')
    .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ|VO)\s*$/gi, '')
    .replace(/(?:^|\s)(Saison|Season|Part|Partie|Cours|Cour)\s*\d+(?=\s|$)/gi, '')
    .replace(/(?:^|\s)(Episode|Épisode|Ep|Ép)\.?\s*\d+(?=\s|$)/gi, '')
    .replace(/(?:^|\s)S\d{1,2}(?:E\d{1,4})?(?=\s|$)/gi, '')
    .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ|VO)\s*$/gi, '')
    .replace(/\s+/g, ' ')
    .trim();

  cleaned = deduplicateRepeatedTitle(cleaned);
  return cleaned
    .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ|VO)\s*$/gi, '')
    .replace(/[\-:|—–]+\s*$/, '')
    .replace(/\s+/g, ' ')
    .trim();
}

function parseOrdinalSeasonWord(raw: string): number | null {
  const map: Record<string, number> = {
    first: 1,
    '1st': 1,
    second: 2,
    '2nd': 2,
    third: 3,
    '3rd': 3,
    fourth: 4,
    '4th': 4,
    fifth: 5,
    '5th': 5,
    sixth: 6,
    '6th': 6,
    seventh: 7,
    '7th': 7,
    eighth: 8,
    '8th': 8,
    ninth: 9,
    '9th': 9,
    tenth: 10,
    '10th': 10
  };
  return map[raw.toLowerCase()] ?? null;
}

export function stripTrailingSeasonNumber(title: string): {
  baseTitle: string;
  seasonNumber: number | null;
} {
  const cleaned = normalizeTypography(title);
  if (!cleaned) return { baseTitle: '', seasonNumber: null };

  const parenMatch = cleaned.match(PAREN_OR_BRACKET_SEASON_RE);
  if (parenMatch) {
    const foundS = parseInt(parenMatch[1], 10);
    if (Number.isFinite(foundS) && foundS >= 1 && foundS <= 25) {
      const stripped = cleaned.slice(0, parenMatch.index).replace(/[\-:|]+\s*$/, '').trim();
      if (stripped.length >= 2) {
        return { baseTitle: stripped, seasonNumber: foundS };
      }
    }
  }

  const explicitMatch = cleaned.match(EXPLICIT_SEASON_SUFFIX_RE);
  if (explicitMatch) {
    const foundS = parseInt(explicitMatch[1], 10);
    if (Number.isFinite(foundS) && foundS >= 1 && foundS <= 25) {
      const stripped = cleaned.slice(0, explicitMatch.index).replace(/[\-:|]+\s*$/, '').trim();
      if (stripped.length >= 2) {
        return { baseTitle: stripped, seasonNumber: foundS };
      }
    }
  }

  const ordinalMatch = cleaned.match(ORDINAL_SEASON_SUFFIX_RE);
  if (ordinalMatch) {
    const foundS = parseOrdinalSeasonWord(ordinalMatch[1]);
    if (foundS && foundS >= 1 && foundS <= 25) {
      const stripped = cleaned.slice(0, ordinalMatch.index).replace(/[\-:|]+\s*$/, '').trim();
      if (stripped.length >= 2) {
        return { baseTitle: stripped, seasonNumber: foundS };
      }
    }
  }

  const actMatch = cleaned.match(ACT_SEASON_SUFFIX_RE);
  if (actMatch) {
    const romanMap: Record<string, number> = { II: 2, III: 3, IV: 4, V: 5 };
    const token = actMatch[1].toUpperCase();
    const foundS = romanMap[token] ?? parseInt(token, 10);
    if (Number.isFinite(foundS) && foundS >= 2 && foundS <= 20) {
      const stripped = cleaned.slice(0, actMatch.index).replace(/[\-:|]+\s*$/, '').trim();
      if (stripped.length >= 2) {
        return { baseTitle: stripped, seasonNumber: foundS };
      }
    }
  }

  const finalMatch = cleaned.match(FINAL_SEASON_SUFFIX_RE);
  if (finalMatch) {
    const stripped = cleaned.slice(0, finalMatch.index).replace(/[\-:|]+\s*$/, '').trim();
    if (stripped.length >= 2) {
      return { baseTitle: stripped, seasonNumber: null };
    }
  }

  const numMatch = cleaned.match(TRAILING_NUMBER_RE);
  if (numMatch) {
    const prefix = numMatch[1].replace(/[\-:|]+\s*$/, '').trim();
    const num = parseInt(numMatch[2], 10);
    if (
      Number.isFinite(num) &&
      num >= 2 &&
      num <= 20 &&
      prefix.length >= 3 &&
      !PROTECTED_NUMBER_PREFIX_RE.test(prefix)
    ) {
      return { baseTitle: prefix, seasonNumber: num };
    }
  }

  const romanMatch = cleaned.match(ROMAN_SEASON_SUFFIX_RE);
  if (romanMatch) {
    const prefix = romanMatch[1].replace(/[\-:|]+\s*$/, '').trim();
    const romanMap: Record<string, number> = { II: 2, III: 3, IV: 4, V: 5 };
    const seasonNum = romanMap[romanMatch[2]] ?? null;
    if (prefix.length >= 3 && seasonNum) {
      return { baseTitle: prefix, seasonNumber: seasonNum };
    }
  }

  return { baseTitle: cleaned, seasonNumber: null };
}

export function extractSeriesTitleAndImpliedSeason(
  titreSerieRaw?: string | null,
  titreRaw?: string | null,
  mediaType?: string | null
): { canonicalTitle: string; impliedSeason: number | null; rawVariants: string[] } {
  const rawVariants = new Set<string>();
  const sTrim = normalizeTypography(titreSerieRaw || '');
  if (sTrim) rawVariants.add(sTrim);

  const cleanNoise = (raw: string) => {
    let clean = normalizeTypography(raw);
    if (!clean) return '';
    clean = clean
      .replace(SCRAPER_PREFIX_RE, '')
      .replace(/\[(VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|FHD|4K|1080P|720P|480P|STREAMING|ANIME|ANIMÉ|\d{4})\]/gi, ' ')
      .replace(/\((VF|VOSTFR|VO|MULTI|VFF|VFQ|SUB|DUB|HD|FHD|4K|1080P|720P|480P|STREAMING|ANIME|ANIMÉ|\d{4})\)/gi, ' ')
      .replace(TRAILING_EPISODE_BLOCK_RE, '')
      .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ|VO)\s*$/gi, '')
      .replace(/\s+/g, ' ')
      .trim();
    clean = deduplicateRepeatedTitle(clean);
    return clean
      .replace(/(?:^|\s)(VF|VOSTFR|MULTI|VFF|VFQ|VO)\s*$/gi, '')
      .replace(/[\-:|]+\s*$/, '')
      .replace(/\s+/g, ' ')
      .trim();
  };

  const cleanedBase =
    cleanNoise(titreSerieRaw || '') || cleanNoise(titreRaw || '') || 'Œuvre sans titre';
  rawVariants.add(cleanedBase);

  const typeNorm = (mediaType || '').trim().toLowerCase();
  const isFilm = typeNorm === 'film' || typeNorm === 'movie';
  if (isFilm) {
    return {
      canonicalTitle: cleanedBase,
      impliedSeason: null,
      rawVariants: Array.from(rawVariants)
    };
  }

  const { baseTitle, seasonNumber } = stripTrailingSeasonNumber(cleanedBase);
  const canonicalTitle = (baseTitle || cleanedBase).replace(/[\-:|]+\s*$/, '').trim() || cleanedBase;
  rawVariants.add(canonicalTitle);

  return {
    canonicalTitle,
    impliedSeason: seasonNumber,
    rawVariants: Array.from(rawVariants)
  };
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

    const { baseTitle, seasonNumber } = stripTrailingSeasonNumber(cleaned);
    if (seasonNumber && baseTitle.length >= 3 && baseTitle !== cleaned) {
      expanded.push(baseTitle);
    }

    const sourceForColon = baseTitle.length >= 3 ? baseTitle : cleaned;
    const beforeColon = sourceForColon.split(':')[0].split(' - ')[0].trim();
    if (beforeColon.length >= 3 && beforeColon !== cleaned && beforeColon !== baseTitle) {
      expanded.push(beforeColon);
    }
  }
  return Array.from(new Set(expanded));
}

export function buildSupabaseIlikeWildcardPattern(rawTitle: string): string {
  const cleaned = normalizeTypography(rawTitle);
  if (!cleaned) return '';
  const wildcarded = cleaned
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '*')
    .replace(/['’‘ʼ`´:;,!?.()\[\]*]+/g, '*')
    .replace(/\s+/g, '*')
    .replace(/\*+/g, '*')
    .replace(/^\*+|\*+$/g, '');
  return wildcarded;
}

export function deriveSeriesTitle(titreSerieRaw?: string | null, titreRaw?: string | null): string {
  const base = normalizeTypography(titreSerieRaw || '');
  if (base) {
    const stripped = base.replace(/\s*[—–\-:|]+\s*S\d{1,2}\s*E\d{1,4}.*$/i, '').trim();
    return stripped || base;
  }
  const ep = normalizeTypography(titreRaw || '');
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
  explicitEpisode?: number | string | null,
  impliedSeasonFromSeries?: number | null,
  isFilm = false
): { saison: number; episode: number; isParentEntry?: boolean } {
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

  if (!isFilm && codeOrTitre) {
    const xMatch = codeOrTitre.match(DOUBLE_EPISODE_X_RE);
    if (xMatch) {
      const a = parseInt(xMatch[1], 10);
      const b = parseInt(xMatch[2], 10);
      if (a >= 1 && b >= a + 1 && b <= a + 2) {
        const looksLikeMisparse = (saison === a && episode === b) || (!titleMatch && saison === 0 && episode === 0);
        if (looksLikeMisparse) {
          saison = impliedSeasonFromSeries && impliedSeasonFromSeries >= 1 && impliedSeasonFromSeries <= 25
            ? impliedSeasonFromSeries
            : 1;
          episode = a;
        }
      }
    }
  }

  if (episode === 0 && codeOrTitre) {
    const epMatch = codeOrTitre.match(
      /(?:\b(?:Episode|Épisode|Ep|Ép)\.?\s*|-\s*)(\d{1,4})(?=\s*(?:$|VF|VOSTFR|MULTI|VFF|VFQ|VO|\[|\(|-))/i
    );
    const parsedEp = epMatch ? parseInt(epMatch[1], 10) : 0;
    if (parsedEp >= 1 && parsedEp <= 2500) {
      episode = parsedEp;
    }
  }

  if (
    !isFilm &&
    impliedSeasonFromSeries != null &&
    impliedSeasonFromSeries >= 2 &&
    impliedSeasonFromSeries <= 25 &&
    saison <= 1
  ) {
    saison = impliedSeasonFromSeries;
  }

  const isParentEntry =
    !isFilm &&
    parsedS === 0 &&
    parsedE === 0 &&
    episode === 0;

  if (isParentEntry) {
    return { saison: 0, episode: 0, isParentEntry: true };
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
 * 3. Ordre naturel du nom de serveur : Serveur 1 reste strictement #1 (ex: Serveur 2 avant Serveur 10)
 */
export function sortLecteurs(lecteurs: MergedLecteur[]): MergedLecteur[] {
  return [...lecteurs].sort((a, b) => {
    const aActif = a.statut.toLowerCase() === 'actif' ? 0 : 1;
    const bActif = b.statut.toLowerCase() === 'actif' ? 0 : 1;
    if (aActif !== bActif) return aActif - bActif;

    const langDiff = getLanguagePriority(a.langue) - getLanguagePriority(b.langue);
    if (langDiff !== 0) return langDiff;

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
 * Filet de sécurité anti-fausses-saisons résiduelles (ex: Bleach S52E53, S68E69, S73E74
 * issus de doubles épisodes 052x053 déjà enregistrés en base).
 */
export function collapseResidualDoubleEpisodes(episodes: GroupedEpisode[]): GroupedEpisode[] {
  if (episodes.length === 0) return episodes;
  const bySeason = new Map<number, GroupedEpisode[]>();
  for (const ep of episodes) {
    const arr = bySeason.get(ep.saison) || [];
    arr.push(ep);
    bySeason.set(ep.saison, arr);
  }
  const hasSeason1 = (bySeason.get(1)?.length || 0) > 0;
  const suspectSeasons = new Set<number>();
  for (const [s, list] of bySeason.entries()) {
    if (
      s >= 15 &&
      list.length >= 1 &&
      list.length <= 2 &&
      list.every(ep => ep.episode >= s + 1 && ep.episode <= s + 2) &&
      (hasSeason1 || s >= 20)
    ) {
      suspectSeasons.add(s);
    }
  }
  if (suspectSeasons.size === 0) return episodes;

  const mergedByKey = new Map<string, GroupedEpisode>();
  const keyBySeasonEp = new Map<string, string>();
  for (const ep of episodes) {
    const isSuspect = suspectSeasons.has(ep.saison);
    const targetSeason = isSuspect ? 1 : ep.saison;
    const targetEpisode = isSuspect ? ep.saison : ep.episode;
    const seTag = `S${targetSeason}E${targetEpisode}`;
    const existingKey = keyBySeasonEp.get(seTag);

    const normalizedEp: GroupedEpisode = !isSuspect
      ? ep
      : {
          ...ep,
          key: `${ep.key.replace(/::S\d+E\d+$/i, '')}::${seTag}`,
          saison: targetSeason,
          episode: targetEpisode,
          code_episode: `S${String(targetSeason).padStart(2, '0')}E${String(targetEpisode).padStart(2, '0')}`,
          cle_tri: `${String(targetSeason).padStart(3, '0')}|${String(targetEpisode).padStart(4, '0')}`,
          episode_title: /^Épisode\s+\d+$/i.test(ep.episode_title)
            ? `Épisode ${targetEpisode}-${ep.episode}`
            : ep.episode_title
        };

    if (!existingKey) {
      mergedByKey.set(normalizedEp.key, normalizedEp);
      keyBySeasonEp.set(seTag, normalizedEp.key);
    } else {
      const prev = mergedByKey.get(existingKey)!;
      const lecteursMap = new Map<string, MergedLecteur>();
      for (const l of [...prev.lecteurs, ...normalizedEp.lecteurs]) {
        lecteursMap.set(`${l.nom_serveur.toLowerCase()}::${l.url_iframe}`, l);
      }
      const mergedLangs = Array.from(new Set([...prev.languages, ...normalizedEp.languages])).sort(
        (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
      );
      mergedByKey.set(existingKey, {
        ...prev,
        lecteurs: sortLecteurs(Array.from(lecteursMap.values())),
        languages: mergedLangs,
        sourceFilmIds: Array.from(new Set([...prev.sourceFilmIds, ...normalizedEp.sourceFilmIds])),
        lecteursLoaded: Boolean(prev.lecteursLoaded || normalizedEp.lecteursLoaded)
      });
    }
  }
  return sortEpisodes(Array.from(mergedByKey.values()));
}

/**
 * Regroupe les lignes brutes de `public.films` en priorisant `tmdb_id` si résolu,
 * sinon par `(media_type, clé_normalisée_sans_accents_ni_apostrophes_courbes)` puis par `(saison, episode)`.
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
        aliases: Set<string>;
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

  const workKeyByTmdbId = new Map<string, string>();
  const workKeyByCanonId = new Map<string, string>();

  for (const film of filmRows) {
    const rawRec = film as unknown as Record<string, unknown>;
    const rawEpTitle = pickString(rawRec, ['titre', 'title', 'nom', 'episode_title']);
    const rawCodeEp = pickString(rawRec, ['code_episode']) || undefined;
    const rawSerieField = pickString(rawRec, ['titre_serie', 'series_title', 'nom_serie', 'anime_title']);
    const workType = normalizeWorkType(film.media_type ?? film.type);
    const isFilm = workType === 'film';
    const titleInfo = extractSeriesTitleAndImpliedSeason(
      rawSerieField || deriveSeriesTitle(rawSerieField, rawEpTitle),
      rawEpTitle,
      workType
    );
    const rawSeriesTitle = titleInfo.canonicalTitle;
    const normSeriesKey =
      normalizeSeriesGroupingKey(rawSeriesTitle) || normalizeTextForSearch(rawSeriesTitle);
    const canonicalGroupKey = `${workType}::${normSeriesKey}`;

    const parsedTmdbId = pickNumber(rawRec, ['tmdb_id', 'id_tmdb', 'tmdb']);
    const validTmdbId = parsedTmdbId && parsedTmdbId > 0 ? Math.floor(parsedTmdbId) : undefined;
    const tmdbLookupKey = validTmdbId ? `${workType}::tmdb::${validTmdbId}` : undefined;

    const workGroupKey =
      (tmdbLookupKey ? workKeyByTmdbId.get(tmdbLookupKey) : undefined) ||
      workKeyByCanonId.get(canonicalGroupKey) ||
      canonicalGroupKey;

    workKeyByCanonId.set(canonicalGroupKey, workGroupKey);
    if (tmdbLookupKey) {
      workKeyByTmdbId.set(tmdbLookupKey, workGroupKey);
    }

    const epInfo = extractSeasonEpisodeFromTitle(
      rawCodeEp || rawEpTitle,
      film.saison,
      film.episode,
      titleInfo.impliedSeason,
      isFilm
    );
    if (epInfo.isParentEntry && filmRows.some(other => {
      const oRec = other as unknown as Record<string, unknown>;
      const oType = normalizeWorkType(other.media_type ?? other.type);
      const oTmdb = pickNumber(oRec, ['tmdb_id', 'id_tmdb', 'tmdb']);
      const oValidTmdb = oTmdb && oTmdb > 0 ? Math.floor(oTmdb) : undefined;
      if (validTmdbId && oValidTmdb === validTmdbId && oType === workType) {
        const oParsedE = pickNumber(oRec, ['episode']);
        return oParsedE === undefined || oParsedE > 0;
      }
      return false;
    })) {
      // Ne pas insérer une fiche parente S0E0 si des épisodes existent
      continue;
    }

    const saisonNum = epInfo.isParentEntry ? 1 : epInfo.saison;
    const episodeNum = epInfo.isParentEntry ? 1 : epInfo.episode;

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
    const origTitle = pickString(rawRec, ['original_title', 'titre_original']) || undefined;
    const rowAliases = normalizeGenres(film.aliases);

    if (!worksMap.has(workGroupKey)) {
      const aliasSet = new Set<string>(rowAliases);
      titleInfo.rawVariants.forEach(v => {
        if (v && v.toLowerCase() !== rawSeriesTitle.toLowerCase()) aliasSet.add(v);
      });
      worksMap.set(workGroupKey, {
        meta: {
          titre_serie: rawSeriesTitle,
          original_title: origTitle,
          aliases: aliasSet,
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
      rowAliases.forEach(a => workEntry.meta.aliases.add(a));
      titleInfo.rawVariants.forEach(v => {
        if (v) workEntry.meta.aliases.add(v);
      });
      const preferredSeriesTitle =
        workEntry.meta.titre_serie.length <= rawSeriesTitle.length
          ? workEntry.meta.titre_serie
          : rawSeriesTitle;
      workEntry.meta = {
        ...workEntry.meta,
        titre_serie: preferredSeriesTitle,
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
      if (workEntry.meta.tmdb_id && workEntry.meta.tmdb_id > 0) {
        workKeyByTmdbId.set(`${workType}::tmdb::${workEntry.meta.tmdb_id}`, workGroupKey);
      }
    }

    const workEntry = worksMap.get(workGroupKey)!;
    const epKey = `${workGroupKey}::S${saisonNum}E${episodeNum}`;
    const defaultCleTri = `${String(saisonNum).padStart(3, '0')}|${String(episodeNum).padStart(4, '0')}`;
    const cleTriVal =
      film.cle_tri != null && String(film.cle_tri).trim() !== ''
        ? String(film.cle_tri).trim()
        : defaultCleTri;
    const defaultCodeEp = `S${String(saisonNum).padStart(2, '0')}E${String(episodeNum).padStart(2, '0')}`;
    const resolvedCodeEp =
      saisonNum > 1 && (!rawCodeEp || /^S01/i.test(rawCodeEp)) ? defaultCodeEp : rawCodeEp;

    if (!workEntry.episodesMap.has(epKey)) {
      workEntry.episodesMap.set(epKey, {
        titre_serie: workEntry.meta.titre_serie,
        saison: saisonNum,
        episode: episodeNum,
        code_episode: resolvedCodeEp,
        cle_tri: cleTriVal,
        episode_title:
          rawEpTitle || (workType === 'film' ? workEntry.meta.titre_serie : `Épisode ${episodeNum}`),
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

    const collapsedEpisodes = collapseResidualDoubleEpisodes(sortEpisodes(episodes));
    const sortedSeasons = Array.from(new Set(collapsedEpisodes.map(e => e.saison))).sort((a, b) => a - b);
    const sortedWorkLangs = Array.from(workLanguages).sort(
      (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
    );
    const cleanedAliases = Array.from(entry.meta.aliases).filter(
      a => a.length >= 2 && a.toLowerCase() !== entry.meta.titre_serie.toLowerCase()
    );

    works.push({
      id: `work-${workGroupKey.replace(/[^a-z0-9]+/g, '-')}`,
      titre_serie: entry.meta.titre_serie,
      original_title: entry.meta.original_title,
      aliases: cleanedAliases.length > 0 ? cleanedAliases : undefined,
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
      seasons: sortedSeasons.length > 0 ? sortedSeasons : [1],
      episodes: collapsedEpisodes,
      availableLanguages: sortedWorkLangs
    });
  }

  return mergeGroupedWorks([], works);
}

export function smartSearchWorks(works: GroupedWork[], rawQuery: string): GroupedWork[] {
  const query = normalizeTextForSearch(rawQuery);
  const normQueryKey = normalizeSeriesGroupingKey(rawQuery);
  if (!query) return works;

  const getScore = (work: GroupedWork): number => {
    const title = normalizeTextForSearch(work.titre_serie || '');
    const orig = normalizeTextForSearch(work.original_title || '');
    const titleKey = normalizeSeriesGroupingKey(work.titre_serie || '');
    const origKey = normalizeSeriesGroupingKey(work.original_title || '');

    if (
      title === query ||
      orig === query ||
      (normQueryKey && (titleKey === normQueryKey || origKey === normQueryKey))
    ) {
      return 100;
    }
    if (
      title.startsWith(query) ||
      orig.startsWith(query) ||
      (normQueryKey && (titleKey.startsWith(normQueryKey) || origKey.startsWith(normQueryKey)))
    ) {
      return 80;
    }

    const words = `${title} ${orig} ${titleKey} ${origKey}`.split(/[\s:,\-!?]+/);
    if (words.some(w => w.startsWith(query) || (normQueryKey && w.startsWith(normQueryKey)))) {
      return 60;
    }

    if (
      title.includes(query) ||
      orig.includes(query) ||
      (normQueryKey && (titleKey.includes(normQueryKey) || origKey.includes(normQueryKey)))
    ) {
      return 40;
    }
    if ((work.genres || []).some(g => normalizeTextForSearch(g).includes(query))) return 20;
    if (normalizeTextForSearch(work.synopsis || '').includes(query)) return 10;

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

function getWorkCanonicalIdentity(work: GroupedWork): {
  normKey: string;
  impliedSeason: number | null;
} {
  const info = extractSeriesTitleAndImpliedSeason(work.titre_serie, null, work.type);
  const normKey = `${work.type}::${normalizeSeriesGroupingKey(info.canonicalTitle) || normalizeTextForSearch(info.canonicalTitle)}`;
  return { normKey, impliedSeason: info.impliedSeason };
}

export function mergeGroupedWorks(
  existing: GroupedWork[],
  incoming: GroupedWork[]
): GroupedWork[] {
  const bySurvivorId = new Map<string, GroupedWork>();
  const survivorByTmdb = new Map<string, string>();
  const survivorByNormKey = new Map<string, string>();
  const survivorByRawId = new Map<string, string>();

  const registerKeys = (work: GroupedWork, survivorId: string, normKey: string) => {
    survivorByRawId.set(work.id, survivorId);
    survivorByNormKey.set(normKey, survivorId);
    if (work.tmdb_id && work.tmdb_id > 0) {
      survivorByTmdb.set(`${work.type}::tmdb::${work.tmdb_id}`, survivorId);
    }
  };

  const absorb = (next: GroupedWork) => {
    const { normKey, impliedSeason } = getWorkCanonicalIdentity(next);
    const tmdbLookup = next.tmdb_id && next.tmdb_id > 0 ? `${next.type}::tmdb::${next.tmdb_id}` : undefined;

    const existingSurvivorId =
      (tmdbLookup ? survivorByTmdb.get(tmdbLookup) : undefined) ||
      survivorByRawId.get(next.id) ||
      survivorByNormKey.get(normKey);

    const normalizedNextEpisodes =
      impliedSeason && impliedSeason >= 2 && next.type !== 'film'
        ? next.episodes.map(ep => {
            if (ep.saison > 1) return ep;
            const newSeason = impliedSeason;
            return {
              ...ep,
              saison: newSeason,
              key: `${normKey}::S${newSeason}E${ep.episode}`,
              code_episode:
                ep.code_episode && !/^S01/i.test(ep.code_episode)
                  ? ep.code_episode
                  : `S${String(newSeason).padStart(2, '0')}E${String(ep.episode).padStart(2, '0')}`
            };
          })
        : next.episodes;

    if (!existingSurvivorId) {
      const targetId = next.id;
      const storedWork: GroupedWork =
        normalizedNextEpisodes === next.episodes
          ? next
          : {
              ...next,
              episodes: sortEpisodes(normalizedNextEpisodes),
              seasons: Array.from(new Set(normalizedNextEpisodes.map(e => e.saison))).sort((a, b) => a - b)
            };
      bySurvivorId.set(targetId, storedWork);
      registerKeys(storedWork, targetId, normKey);
      return;
    }

    const prev = bySurvivorId.get(existingSurvivorId)!;
    const epMap = new Map<string, GroupedEpisode>();
    const epBySeasonNum = new Map<string, string>();
    for (const ep of prev.episodes) {
      epMap.set(ep.key, ep);
      epBySeasonNum.set(`S${ep.saison}E${ep.episode}`, ep.key);
    }

    for (const ep of normalizedNextEpisodes) {
      const matchingKey = epMap.has(ep.key) ? ep.key : epBySeasonNum.get(`S${ep.saison}E${ep.episode}`) || ep.key;
      const prevEp = epMap.get(matchingKey);
      if (!prevEp) {
        epMap.set(matchingKey, { ...ep, key: matchingKey });
        epBySeasonNum.set(`S${ep.saison}E${ep.episode}`, matchingKey);
      } else {
        const mergedSourceIds = Array.from(new Set([...prevEp.sourceFilmIds, ...ep.sourceFilmIds]));
        const mergedLangs = Array.from(new Set([...prevEp.languages, ...ep.languages])).sort(
          (a, b) => getLanguagePriority(a) - getLanguagePriority(b)
        );
        const lecteursMap = new Map<string, MergedLecteur>();
        for (const l of [...prevEp.lecteurs, ...ep.lecteurs]) {
          lecteursMap.set(`${l.nom_serveur.toLowerCase()}::${l.url_iframe}`, l);
        }
        epMap.set(matchingKey, {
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

    const mergedEpisodes = collapseResidualDoubleEpisodes(sortEpisodes(Array.from(epMap.values())));
    const mergedSeasons = Array.from(
      new Set([...mergedEpisodes.map(e => e.saison)])
    )
      .filter(s => s > 0)
      .sort((a, b) => a - b);
    const mergedLangs = Array.from(
      new Set([...prev.availableLanguages, ...next.availableLanguages])
    ).sort((a, b) => getLanguagePriority(a) - getLanguagePriority(b));

    const prevInfo = extractSeriesTitleAndImpliedSeason(prev.titre_serie, null, prev.type);
    const nextInfo = extractSeriesTitleAndImpliedSeason(next.titre_serie, null, next.type);
    const preferredTitle =
      prevInfo.canonicalTitle.length <= nextInfo.canonicalTitle.length
        ? prevInfo.canonicalTitle
        : nextInfo.canonicalTitle;

    const mergedAliases = Array.from(
      new Set([
        ...(prev.aliases || []),
        ...(next.aliases || []),
        ...(prev.titre_serie !== preferredTitle ? [prev.titre_serie] : []),
        ...(next.titre_serie !== preferredTitle ? [next.titre_serie] : [])
      ])
    ).filter(a => a.length >= 2);

    const merged: GroupedWork = {
      ...prev,
      titre_serie: preferredTitle,
      original_title:
        prev.original_title ||
        next.original_title ||
        (next.titre_serie !== preferredTitle ? next.titre_serie : undefined),
      aliases: mergedAliases.length > 0 ? mergedAliases : undefined,
      poster_url: prev.poster_url || next.poster_url,
      backdrop_url: prev.backdrop_url || next.backdrop_url,
      synopsis: prev.synopsis || next.synopsis,
      release_year:
        prev.has_explicit_year || !next.has_explicit_year ? prev.release_year : next.release_year,
      has_explicit_year: Boolean(prev.has_explicit_year || next.has_explicit_year),
      rating: Math.max(prev.rating, next.rating),
      tmdb_id: prev.tmdb_id ?? next.tmdb_id,
      genres: prev.genres.length > 0 ? prev.genres : next.genres,
      seasons: mergedSeasons.length > 0 ? mergedSeasons : [1],
      episodes: mergedEpisodes,
      availableLanguages: mergedLangs,
      episodesCached: Boolean(prev.episodesCached || next.episodesCached)
    };

    bySurvivorId.set(existingSurvivorId, merged);
    registerKeys(next, existingSurvivorId, normKey);
    registerKeys(merged, existingSurvivorId, normKey);
  };

  for (const w of existing) absorb(w);
  for (const w of incoming) absorb(w);

  return Array.from(bySurvivorId.values());
}

export const TMDB_ANIMATION_GENRE_ID = 16;

function getTmdbGenreIds(item: Record<string, unknown>): number[] {
  if (Array.isArray(item.genre_ids)) {
    return item.genre_ids
      .map(id => (typeof id === 'number' ? id : Number(id)))
      .filter(id => Number.isFinite(id));
  }
  if (Array.isArray(item.genres)) {
    return item.genres
      .map(g => {
        if (g && typeof g === 'object' && 'id' in g) {
          const raw = (g as Record<string, unknown>).id;
          return typeof raw === 'number' ? raw : Number(raw);
        }
        return NaN;
      })
      .filter(id => Number.isFinite(id));
  }
  return [];
}

export function isTmdbAnimationCandidate(item: Record<string, unknown>): boolean {
  const genres = getTmdbGenreIds(item);
  return genres.includes(TMDB_ANIMATION_GENRE_ID);
}

export function selectBestTmdbAnimeCandidate(
  results: Record<string, unknown>[],
  preferredType: 'tv' | 'movie',
  targetTitle?: string,
  hasExplicitYear = false,
  releaseYear?: number
): Record<string, unknown> | null {
  const targetKey = targetTitle ? normalizeSeriesGroupingKey(targetTitle) : '';
  const scored: Array<{ item: Record<string, unknown>; score: number }> = [];

  for (const item of results) {
    const rawMediaType = typeof item.media_type === 'string' ? item.media_type : '';
    if (rawMediaType === 'person') continue;
    // Strict media type guard: TV anime series must NEVER match a movie poster
    if (rawMediaType && rawMediaType !== preferredType) continue;
    // Strict animation genre guard (TMDB genre 16 = Animation)
    if (!isTmdbAnimationCandidate(item)) continue;

    let score = 0;

    const originCountries = Array.isArray(item.origin_country)
      ? item.origin_country.map(c => String(c).toUpperCase())
      : [];
    const origLang = typeof item.original_language === 'string' ? item.original_language.toLowerCase() : '';
    if (originCountries.includes('JP') || origLang === 'ja') {
      score += 50;
    }

    if (typeof item.poster_path === 'string' && item.poster_path.trim().length > 0) {
      score += 20;
    }

    if (targetKey) {
      const names = [item.name, item.original_name, item.title, item.original_title]
        .filter((n): n is string => typeof n === 'string' && n.trim().length > 0)
        .map(n => normalizeSeriesGroupingKey(n));
      if (names.some(n => n === targetKey)) {
        score += 15;
      } else if (names.some(n => n.includes(targetKey) || targetKey.includes(n))) {
        score += 6;
      }
    }

    if (hasExplicitYear && releaseYear && releaseYear > 1900) {
      const rawDate = String(item.first_air_date || item.release_date || '');
      const itemYear = parseInt(rawDate.slice(0, 4), 10);
      if (itemYear === releaseYear) {
        score += 10;
      }
    }

    const pop = typeof item.popularity === 'number' && Number.isFinite(item.popularity) ? item.popularity : 0;
    score += Math.min(5, pop / 100);

    scored.push({ item, score });
  }

  if (scored.length === 0) return null;
  scored.sort((a, b) => b.score - a.score);
  return scored[0].item;
}


