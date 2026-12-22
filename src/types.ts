export type WorkType = 'film' | 'serie' | 'anime';

export type ServerStatus = 'actif' | 'mort';

export type LanguageCode = 'VF' | 'MULTI' | 'VFF' | 'VFQ' | 'VOSTFR' | 'VO' | 'Inconnue';

export type DownloadLanguage = 'VF' | 'VOSTFR';

/**
 * Représente une ligne brute de la table `public.films` dans Supabase.
 * Plusieurs lignes peuvent exister pour le même épisode (ex: une ligne VF et une ligne VOSTFR).
 */
export interface RawFilmRow {
  id: string | number;
  media_type?: string | null;
  type?: string | null;
  titre_serie?: string | null;
  titre?: string | null;
  original_title?: string | null;
  aliases?: string[] | string | null;
  saison?: number | string | null;
  episode?: number | string | null;
  code_episode?: string | null;
  cle_tri?: string | number | null;
  annee?: number | string | null;
  slug?: string | null;
  langue?: string | null;
  poster_url?: string | null;
  backdrop_url?: string | null;
  synopsis?: string | null;
  release_year?: number | string | null;
  rating?: number | string | null;
  genres?: string[] | string | null;
  duration?: string | null;
  tmdb_id?: string | number | null;
  url_source?: string | null;
  lastmod?: string | null;
  date_ajout?: string | null;
  created_at?: string | null;
}

/**
 * Représente une ligne brute de la table `public.lecteurs` dans Supabase.
 */
export interface RawLecteurRow {
  id: string | number;
  film_id: string | number;
  nom_serveur?: string | null;
  fournisseur?: string | null;
  url_iframe: string;
  langue?: string | null;
  statut?: string | null;
  qualite?: string | null;
  date_verification?: string | null;
}

/**
 * Lecteur fusionné et enrichi avec sa langue normalisée.
 */
export interface MergedLecteur {
  id: string;
  film_id: string;
  nom_serveur: string;
  fournisseur?: string;
  url_iframe: string;
  langue: LanguageCode;
  statut: ServerStatus;
  qualite: string;
}

/**
 * Un épisode unique obtenu après regroupement par (media_type + titre_serie + saison + episode)
 * et fusion de tous les lecteurs de ses différentes fiches VF/VOSTFR.
 */
export interface GroupedEpisode {
  key: string;
  titre_serie: string;
  saison: number;
  episode: number;
  code_episode?: string;
  cle_tri: string;
  episode_title: string;
  synopsis: string;
  duration: string;
  languages: LanguageCode[];
  lecteurs: MergedLecteur[];
  sourceFilmIds: string[];
  lecteursLoaded?: boolean;
}

/**
 * Une œuvre complète regroupée pour le catalogue et l'écran de détail.
 */
export interface GroupedWork {
  id: string;
  titre_serie: string;
  original_title?: string;
  aliases?: string[];
  type: WorkType;
  poster_url: string;
  backdrop_url: string;
  synopsis: string;
  release_year: number;
  has_explicit_year?: boolean;
  rating: number;
  genres: string[];
  duration?: string;
  tmdb_id?: number;
  seasons: number[];
  episodes: GroupedEpisode[];
  availableLanguages: LanguageCode[];
  episodesCached?: boolean;
  isPopular?: boolean;
  isNew?: boolean;
  popularRank?: number;
}

export type ServiceStatus = 'checking' | 'connected' | 'not_configured' | 'error';

export interface ServiceCheckResult {
  status: ServiceStatus;
  detail: string;
}

export interface ConnectionStatus {
  supabase: ServiceCheckResult;
  tmdb: ServiceCheckResult;
}

export type DownloadQuality = 'Auto' | '1080p' | '720p' | '480p' | '360p' | '240p';

export type PreDetectionStatus = 'idle' | 'detecting' | 'ready' | 'failed';

export interface EpisodeQualityState {
  status: 'idle' | 'detecting' | 'ready' | 'unavailable';
  qualities: DownloadQuality[];
  bestStreamUrl?: string;
  resolvedServerName?: string;
  resolvedLanguage?: LanguageCode;
  isDirectFile?: boolean;
}

export interface DownloadItem {
  id: string;
  workId: string;
  title: string;
  episodeTitle?: string;
  seasonNumber?: number;
  episodeNumber?: number;
  language?: LanguageCode;
  quality?: DownloadQuality;
  serverName?: string;
  posterUrl: string;
  progress: number; // 0 to 100
  status: 'detecting' | 'downloading' | 'queued' | 'completed' | 'paused' | 'error';
  statusMessage?: string;
  fileSize: string;
  localPath?: string;
  streamUrl?: string;
  downloadDate: number | string;
  lecteurs?: MergedLecteur[];
  detectedQualities?: DownloadQuality[];
  preDetectStatus?: PreDetectionStatus;
  preDetectedAt?: number;
  resolvedStreamUrl?: string;
  resolvedServerName?: string;
  resolvedLanguage?: LanguageCode;
  resolvedReferer?: string;
  isDirectStream?: boolean;
}

export interface PlaybackProgress {
  episodeKey: string;
  positionSec: number;
  durationSec: number;
  updatedAt: number;
}

export interface AndroidFile {
  path: string;
  name: string;
  category: 'Gradle' | 'SQL' | 'Data' | 'Extractor' | 'Player' | 'UI' | 'CI/CD' | 'Config';
  language: string;
  content: string;
}
