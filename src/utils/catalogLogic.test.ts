import test from 'node:test';
import assert from 'node:assert/strict';
import {
  groupSupabaseCatalog,
  sortLecteurs,
  isVoeLecteur,
  smartSearchWorks,
  normalizeLanguage,
  normalizeImageUrl,
  cleanTitleForSearch,
  buildTitleSearchCandidates,
  deriveSeriesTitle,
  extractSeasonEpisodeFromTitle,
  mergeLecteursIntoEpisode,
  mergeGroupedWorks,
  normalizeSeriesGroupingKey,
  normalizeTextForSearch,
  stripTrailingSeasonNumber,
  buildSupabaseIlikeWildcardPattern,
  selectBestTmdbAnimeCandidate
} from './catalogLogic';
import {
  CATALOG_CACHE_SCHEMA_VERSION,
  isCatalogCacheSnapshotCompatible
} from './catalogCache';
import {
  buildIncrementalFilmsQueryUrl,
  extractMaxWatermarkFromRows,
  fetchIncrementalCatalogUpdates,
  fetchTmdbMetadataWithFallback
} from '../services/supabaseService';
import {
  computeSwipeSeekTarget,
  getNextPreDetectCandidates,
  groupDownloadsByAnimePlaylists,
  pickInitialLecteur,
  pickNextLecteur,
  resumeAllFailedOrPaused,
  selectEpisodeRange,
  togglePauseResumeDownload
} from './streamAndQueueLogic';
import {
  clearDetectionCacheForEpisode,
  detectStreamsFromLecteurs,
  DOWNLOAD_LANGUAGES,
  getEpisodeAvailableDownloadLanguages,
  hasExpiringTokenUrl,
  isLikelyDecoyUrl,
  isStreamEntryExpired,
  lecteurMatchesDownloadLanguage,
  normalizeDownloadLanguage,
  adjustVoeStreamQualityUrl,
  extractQualitiesFromLabel,
  selectBestStreamForQuality
} from './streamExtractor';
import {
  computeWifiRetryDelayMs,
  parseHlsMasterBestVariant,
  parseHlsMediaPlaylist
} from './heavyOfflineStorage';
import {
  DirectDownloaderConfig,
  RequeueBlockException,
  shouldRequeueWorker,
  WorkerState
} from './directDownloader';
import { DownloadItem, GroupedEpisode, RawFilmRow, RawLecteurRow, MergedLecteur } from '../types';

test('normalizeLanguage maps variants to canonical codes', () => {
  assert.equal(normalizeLanguage('vf'), 'VF');
  assert.equal(normalizeLanguage('FRENCH'), 'VF');
  assert.equal(normalizeLanguage('MULTI'), 'MULTI');
  assert.equal(normalizeLanguage('truefrench'), 'VFF');
  assert.equal(normalizeLanguage('VFQ'), 'VFQ');
  assert.equal(normalizeLanguage('vostfr'), 'VOSTFR');
  assert.equal(normalizeLanguage('subfrench'), 'VOSTFR');
  assert.equal(normalizeLanguage('vo'), 'VO');
  assert.equal(normalizeLanguage('ENG'), 'VO');
  assert.equal(normalizeLanguage(null), 'Inconnue');
  assert.equal(normalizeLanguage(undefined), 'Inconnue');
});

test('normalizeImageUrl handles relative TMDB paths and protocol-relative URLs', () => {
  assert.equal(normalizeImageUrl('/poster123.jpg', false), 'https://image.tmdb.org/t/p/w500/poster123.jpg');
  assert.equal(normalizeImageUrl('/backdrop456.jpg', true), 'https://image.tmdb.org/t/p/w1280/backdrop456.jpg');
  assert.equal(normalizeImageUrl('//cdn.example.com/a.jpg', false), 'https://cdn.example.com/a.jpg');
  assert.equal(normalizeImageUrl('null', false), '');
});

test('groupSupabaseCatalog merges metadata across rows and normalizes stream URLs and null statuses', () => {
  const rawFilms: RawFilmRow[] = [
    {
      id: 1,
      titre_serie: 'Arcane',
      titre: 'Le pont',
      type: 'serie',
      saison: 1,
      episode: 1,
      langue: 'VF',
      rating: 9.1,
      release_year: 2021
    },
    {
      id: 2,
      titre_serie: 'Arcane',
      titre: 'The Bridge',
      type: 'serie',
      saison: 1,
      episode: 1,
      langue: 'VOSTFR',
      poster_url: '/arcane.jpg',
      tmdb_id: 94605,
      rating: 8.5,
      release_year: 2021
    }
  ];

  const rawLecteurs: RawLecteurRow[] = [
    {
      id: 101,
      film_id: 1,
      nom_serveur: 'Sibnet',
      url_iframe: '//video.sibnet.ru/shell.php?videoid=123',
      statut: null, // null should default to actif
      langue: 'VF'
    },
    {
      id: 102,
      film_id: 2,
      nom_serveur: 'SuperVideo',
      url_iframe: 'https://supervideo.tv/e/abc',
      statut: 'OK',
      langue: 'VOSTFR'
    },
    {
      id: 103,
      film_id: 1,
      nom_serveur: 'Doodstream',
      url_iframe: 'https://dood.to/e/123',
      statut: 'mort',
      langue: 'VF'
    }
  ];

  const works = groupSupabaseCatalog(rawFilms, rawLecteurs);
  assert.equal(works.length, 1);

  const work = works[0];
  assert.equal(work.titre_serie, 'Arcane');
  // Poster and tmdb_id merged from second row even though first row had higher rating
  assert.equal(work.poster_url, 'https://image.tmdb.org/t/p/w500/arcane.jpg');
  assert.equal(work.tmdb_id, 94605);
  assert.equal(work.episodes.length, 1);

  const ep = work.episodes[0];
  assert.deepEqual(ep.languages, ['VF', 'VOSTFR']);
  assert.equal(ep.lecteurs.length, 3);

  // Active readers (including null and OK) come before mort
  assert.equal(ep.lecteurs[0].statut, 'actif');
  assert.equal(ep.lecteurs[0].url_iframe, 'https://video.sibnet.ru/shell.php?videoid=123');
  assert.equal(ep.lecteurs[1].statut, 'actif');
  assert.equal(ep.lecteurs[2].statut, 'mort');
});

test('sortLecteurs orders by actif first, language priority, then nom_serveur', () => {
  const lecteurs: MergedLecteur[] = [
    { id: '1', film_id: '1', nom_serveur: 'Zeta', url_iframe: 'url1', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' },
    { id: '2', film_id: '1', nom_serveur: 'Alpha', url_iframe: 'url2', langue: 'VF', statut: 'mort', qualite: 'HD' },
    { id: '3', film_id: '1', nom_serveur: 'Beta', url_iframe: 'url3', langue: 'VF', statut: 'actif', qualite: 'HD' },
    { id: '4', film_id: '1', nom_serveur: 'Alpha', url_iframe: 'url4', langue: 'VF', statut: 'actif', qualite: 'HD' }
  ];

  const sorted = sortLecteurs(lecteurs);
  assert.equal(sorted[0].id, '4');
  assert.equal(sorted[1].id, '3');
  assert.equal(sorted[2].id, '1');
  assert.equal(sorted[3].id, '2');
});

test('smartSearchWorks ranks exact title matches first', () => {
  const rawFilms: RawFilmRow[] = [
    { id: '1', titre_serie: 'Inception', type: 'film', rating: 8.8 },
    { id: '2', titre_serie: 'The Incredibles', type: 'film', rating: 8.0 },
    { id: '3', titre_serie: 'Interstellar', type: 'film', rating: 8.7 }
  ];
  const works = groupSupabaseCatalog(rawFilms, []);

  const results = smartSearchWorks(works, 'Inception');
  assert.equal(results.length > 0, true);
  assert.equal(results[0].titre_serie, 'Inception');
});

test('cleanTitleForSearch strips language tags, seasons, episodes, and normalizes slugs', () => {
  assert.equal(cleanTitleForSearch('Solo Leveling (VF) - Saison 2'), 'Solo Leveling');
  assert.equal(cleanTitleForSearch('solo-leveling'), 'solo leveling');
  assert.equal(cleanTitleForSearch('Demon Slayer: Kimetsu no Yaiba [VOSTFR]'), 'Demon Slayer: Kimetsu no Yaiba');
  assert.equal(cleanTitleForSearch('One Piece Épisode 1071 VOSTFR'), 'One Piece');
  assert.equal(cleanTitleForSearch('Attack on Titan S04E12 [1080P]'), 'Attack on Titan');
});

test('buildTitleSearchCandidates produces cleaned full title and subtitle fallback', () => {
  assert.deepEqual(
    buildTitleSearchCandidates('Demon Slayer: Kimetsu no Yaiba [VOSTFR]', 'Kimetsu no Yaiba'),
    ['Demon Slayer: Kimetsu no Yaiba', 'Demon Slayer', 'Kimetsu no Yaiba']
  );
  assert.deepEqual(
    buildTitleSearchCandidates('Solo Leveling (VF) - Saison 2', null),
    ['Solo Leveling']
  );
});

test('deriveSeriesTitle and extractSeasonEpisodeFromTitle handle MediaIndex S02E12 titles', () => {
  assert.equal(
    deriveSeriesTitle(null, '100-man no Inochi no Ue ni Ore wa Tatteiru — S02E12'),
    '100-man no Inochi no Ue ni Ore wa Tatteiru'
  );
  assert.deepEqual(
    extractSeasonEpisodeFromTitle('100-man no Inochi no Ue ni Ore wa Tatteiru — S02E12', 1, 1),
    { saison: 2, episode: 12 }
  );
  assert.deepEqual(
    extractSeasonEpisodeFromTitle('100-man no Inochi no Ue ni Ore wa Tatteiru — S02E12', null, null),
    { saison: 2, episode: 12 }
  );
});

test('mergeLecteursIntoEpisode attaches fetched lecteurs and sorts by statut/langue/serveur', () => {
  const initialWorks = groupSupabaseCatalog(
    [{ id: 500, titre_serie: '100-man', titre: '100-man — S02E12', langue: 'VF', saison: 2, episode: 12 }],
    []
  );
  const ep = initialWorks[0].episodes[0];
  assert.equal(ep.lecteurs.length, 0);

  const hydrated = mergeLecteursIntoEpisode(ep, [
    { id: 1, film_id: 500, nom_serveur: 'MyTV', url_iframe: 'https://mytv.example/1', langue: 'VOSTFR' },
    { id: 2, film_id: 500, nom_serveur: 'MOON', url_iframe: 'https://moon.example/2', langue: 'VF' }
  ]);
  assert.equal(hydrated.lecteurs.length, 2);
  assert.equal(hydrated.lecteurs[0].nom_serveur, 'MOON'); // VF before VOSTFR
  assert.equal(hydrated.lecteurs[1].nom_serveur, 'MyTV');
  assert.deepEqual(hydrated.languages, ['VF', 'VOSTFR']);
  assert.equal(hydrated.lecteursLoaded, true);
});

test('mergeGroupedWorks merges paginated episodes without duplicating series', () => {
  const page1 = groupSupabaseCatalog(
    [{ id: 1, titre_serie: 'Solo Leveling', saison: 1, episode: 1, langue: 'VF' }],
    []
  );
  const page2 = groupSupabaseCatalog(
    [{ id: 2, titre_serie: 'Solo Leveling', saison: 1, episode: 1, langue: 'VOSTFR', poster_url: '/sl.jpg' }],
    []
  );
  const merged = mergeGroupedWorks(page1, page2);
  assert.equal(merged.length, 1);
  assert.equal(merged[0].poster_url, 'https://image.tmdb.org/t/p/w500/sl.jpg');
  assert.deepEqual(merged[0].episodes[0].sourceFilmIds, ['1', '2']);
  assert.deepEqual(merged[0].episodes[0].languages, ['VF', 'VOSTFR']);
});

test('groupSupabaseCatalog aligns 100% with exact PostgreSQL films & lecteurs JSON schema', () => {
  const exactFilms: RawFilmRow[] = [
    {
      id: 10,
      media_type: 'film',
      titre: 'Inception',
      titre_serie: null,
      saison: null,
      episode: null,
      code_episode: null,
      annee: 2010,
      slug: 'inception-2010',
      cle_tri: '1_film|inception|000|0000|2010',
      tmdb_id: '27205'
    },
    {
      id: 13,
      media_type: 'anime',
      titre: 'Naruto Shippuden — S01E01',
      titre_serie: 'Naruto Shippuden',
      saison: 1,
      episode: 1,
      code_episode: 'S01E01',
      annee: null,
      slug: 'naruto-shippuden-s01e01',
      cle_tri: '3_anime|naruto-shippuden|001|0001|0000',
      tmdb_id: null
    },
    {
      id: 14,
      media_type: 'anime',
      titre: 'Naruto Shippuden — S01E02',
      titre_serie: 'Naruto Shippuden',
      saison: 1,
      episode: 2,
      code_episode: 'S01E02',
      annee: null,
      slug: 'naruto-shippuden-s01e02',
      cle_tri: '3_anime|naruto-shippuden|001|0002|0000',
      tmdb_id: null
    },
    // Same title but different media_type must stay separate
    {
      id: 99,
      media_type: 'film',
      titre: 'Naruto Shippuden',
      titre_serie: null,
      annee: 2007,
      cle_tri: '1_film|naruto-shippuden|000|0000|2007',
      tmdb_id: null
    }
  ];

  const exactLecteurs: RawLecteurRow[] = [
    { id: 88, film_id: 13, nom_serveur: 'Serveur 5 · Stape', fournisseur: 'Stape', langue: 'VOSTFR', url_iframe: 'https://stape.to/5', statut: 'mort' },
    { id: 84, film_id: 13, nom_serveur: 'Serveur 10 · VOE', fournisseur: 'VOE', langue: 'VOSTFR', url_iframe: 'https://voe.sx/10', statut: 'actif' },
    { id: 83, film_id: 13, nom_serveur: 'Serveur 2 · MOON', fournisseur: 'MOON', langue: 'VF', url_iframe: 'https://moon.to/2', statut: 'actif' },
    { id: 82, film_id: 13, nom_serveur: 'Serveur 1 · MyTV', fournisseur: 'MyTV', langue: 'VF', url_iframe: 'https://mytv.to/1', statut: 'actif' },
    { id: 85, film_id: 13, nom_serveur: 'Serveur 3 · VOE', fournisseur: 'VOE', langue: 'VOSTFR', url_iframe: 'https://voe.sx/3', statut: 'actif' }
  ];

  const works = groupSupabaseCatalog(exactFilms, exactLecteurs);
  assert.equal(works.length, 3);

  const inception = works.find(w => w.titre_serie === 'Inception' && w.type === 'film');
  assert.ok(inception);
  assert.equal(inception.tmdb_id, 27205);
  assert.equal(inception.release_year, 2010);
  assert.equal(inception.has_explicit_year, true);

  const narutoAnime = works.find(w => w.titre_serie === 'Naruto Shippuden' && w.type === 'anime');
  assert.ok(narutoAnime);
  assert.equal(narutoAnime.has_explicit_year, false);
  assert.equal(narutoAnime.episodes.length, 2);
  assert.equal(narutoAnime.episodes[0].code_episode, 'S01E01');
  assert.equal(narutoAnime.episodes[0].cle_tri, '3_anime|naruto-shippuden|001|0001|0000');

  // Strict sort: actif < mort, VF < VOSTFR, natural sort (Serveur 1 -> 2, then 3 -> 10, then mort)
  const lecs = narutoAnime.episodes[0].lecteurs;
  assert.deepEqual(
    lecs.map(l => l.nom_serveur),
    [
      'Serveur 1 · MyTV',
      'Serveur 2 · MOON',
      'Serveur 3 · VOE',
      'Serveur 10 · VOE',
      'Serveur 5 · Stape'
    ]
  );
  assert.equal(lecs[0].fournisseur, 'MyTV');
  assert.equal(lecs[4].statut, 'mort');
});

test('getNextPreDetectCandidates returns next 2 queued episodes needing pre-detection', () => {
  const makeItem = (id: string, status: DownloadItem['status'], preDetectStatus?: DownloadItem['preDetectStatus']): DownloadItem => ({
    id,
    workId: 'w1',
    title: 'Solo Leveling',
    posterUrl: '',
    progress: 0,
    status,
    fileSize: '',
    downloadDate: 0,
    preDetectStatus
  });

  const items: DownloadItem[] = [
    makeItem('ep1', 'downloading'),
    makeItem('ep2', 'downloading'),
    makeItem('ep3', 'queued', 'ready'),
    makeItem('ep4', 'queued', 'idle'),
    makeItem('ep5', 'queued', 'idle')
  ];

  // Window is ep3 (ready) and ep4 (idle) -> only ep4 needs triggering; ep5 waits until ep3 starts
  const candidates = getNextPreDetectCandidates(items, 2);
  assert.deepEqual(candidates.map(c => c.id), ['ep4']);

  // When ep3 moves to downloading, ep4 & ep5 enter the 2-ahead window
  const shifted: DownloadItem[] = [
    makeItem('ep1', 'completed'),
    makeItem('ep2', 'downloading'),
    makeItem('ep3', 'downloading', 'ready'),
    makeItem('ep4', 'queued', 'idle'),
    makeItem('ep5', 'queued', undefined),
    makeItem('ep6', 'queued', undefined)
  ];
  assert.deepEqual(
    getNextPreDetectCandidates(shifted, 2).map(c => c.id),
    ['ep4', 'ep5']
  );
});

test('selectEpisodeRange picks continuous inclusive range and skips excluded keys', () => {
  const makeEp = (num: number): GroupedEpisode => ({
    key: `ep-${num}`,
    titre_serie: 'Solo Leveling',
    saison: 1,
    episode: num,
    cle_tri: String(num),
    episode_title: `Episode ${num}`,
    synopsis: '',
    duration: '24 min',
    languages: ['VF'],
    lecteurs: [],
    sourceFilmIds: [String(num)]
  });

  const eps = [makeEp(5), makeEp(2), makeEp(1), makeEp(4), makeEp(3)];
  const chosen = selectEpisodeRange(eps, 4, 2, new Set(['ep-3']));
  assert.deepEqual(chosen.map(e => e.episode), [2, 4]);
});

test('togglePauseResumeDownload resumes pre-detected item directly to downloading', () => {
  const pausedReady: DownloadItem = {
    id: 'ep-ready',
    workId: 'w1',
    title: 'Frieren',
    posterUrl: '',
    progress: 0,
    status: 'paused',
    fileSize: '',
    downloadDate: 0,
    preDetectStatus: 'ready',
    resolvedStreamUrl: 'https://cdn.example/video.mp4'
  };
  const resumed = togglePauseResumeDownload([pausedReady], 'ep-ready', 2);
  assert.equal(resumed[0].status, 'downloading');
});

test('isLikelyDecoyUrl and selectBestStreamForQuality filter ad/VAST/preroll decoys', () => {
  assert.equal(isLikelyDecoyUrl('https://cdn.doubleclick.net/vast/ad.mp4'), true);
  assert.equal(isLikelyDecoyUrl('https://ads.exoclick.com/preroll.mp4'), true);
  assert.equal(isLikelyDecoyUrl('https://cdn.example.com/episodes/ep1_720p.mp4'), false);

  const chosen = selectBestStreamForQuality([
    {
      lecteurId: 'ad',
      serverName: 'Ad',
      language: 'VF',
      iframeUrl: 'https://embed.example/1',
      streamUrl: 'https://popads.net/preroll.mp4',
      qualities: ['1080p'],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    },
    {
      lecteurId: 'real',
      serverName: 'VOE',
      language: 'VF',
      iframeUrl: 'https://voe.sx/e/abc',
      streamUrl: 'https://cdn.example.com/anime_720p.mp4',
      qualities: ['720p'],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    }
  ]);
  assert.equal(chosen?.lecteurId, 'real');
});

test('parseHlsMasterBestVariant and parseHlsMediaPlaylist rewrite segments and key for offline cache', () => {
  const master = [
    '#EXTM3U',
    '#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480',
    '480p/index.m3u8',
    '#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1920x1080',
    '1080p/index.m3u8'
  ].join('\n');

  assert.equal(
    parseHlsMasterBestVariant(master, 'https://cdn.example.com/vod/master.m3u8', '480p'),
    'https://cdn.example.com/vod/480p/index.m3u8'
  );
  assert.equal(
    parseHlsMasterBestVariant(master, 'https://cdn.example.com/vod/master.m3u8', '1080p'),
    'https://cdn.example.com/vod/1080p/index.m3u8'
  );

  const media = [
    '#EXTM3U',
    '#EXT-X-KEY:METHOD=AES-128,URI="enc.key"',
    '#EXTINF:6.0,',
    'seg-0.ts',
    '#EXTINF:6.0,',
    'seg-1.ts',
    '#EXT-X-ENDLIST'
  ].join('\n');

  const parsed = parseHlsMediaPlaylist(media, 'https://cdn.example.com/vod/1080p/index.m3u8');
  assert.equal(parsed.keyUrl, 'https://cdn.example.com/vod/1080p/enc.key');
  assert.deepEqual(parsed.segmentUrls, [
    'https://cdn.example.com/vod/1080p/seg-0.ts',
    'https://cdn.example.com/vod/1080p/seg-1.ts'
  ]);
  assert.equal(parsed.template.includes('__ANIMSTREAM_KEY_0__'), true);
  assert.equal(parsed.template.includes('__ANIMSTREAM_SEG_0__'), true);
  assert.equal(parsed.template.includes('__ANIMSTREAM_SEG_1__'), true);
});

test('computeWifiRetryDelayMs scales backoff cleanly for transient WiFi drops', () => {
  assert.equal(computeWifiRetryDelayMs(0), 450);
  assert.equal(computeWifiRetryDelayMs(1), 900);
  assert.equal(computeWifiRetryDelayMs(2), 1800);
  assert.equal(computeWifiRetryDelayMs(5), 8000);
});

test('isLikelyDecoyUrl and selectBestStreamForQuality filter ad/VAST/preroll decoys', () => {
  assert.equal(isLikelyDecoyUrl('https://cdn.doubleclick.net/vast/ad.mp4'), true);
  assert.equal(isLikelyDecoyUrl('https://ads.exoclick.com/preroll.mp4'), true);
  assert.equal(isLikelyDecoyUrl('https://cdn.example.com/episodes/ep1_720p.mp4'), false);

  const chosen = selectBestStreamForQuality([
    {
      lecteurId: 'ad',
      serverName: 'Ad',
      language: 'VF',
      iframeUrl: 'https://embed.example/1',
      streamUrl: 'https://popads.net/preroll.mp4',
      qualities: ['1080p'],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    },
    {
      lecteurId: 'real',
      serverName: 'VOE',
      language: 'VF',
      iframeUrl: 'https://voe.sx/e/abc',
      streamUrl: 'https://cdn.example.com/anime_720p.mp4',
      qualities: ['720p'],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    }
  ]);
  assert.equal(chosen?.lecteurId, 'real');
});

test('parseHlsMasterBestVariant and parseHlsMediaPlaylist rewrite segments and key for offline cache', () => {
  const master = [
    '#EXTM3U',
    '#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480',
    '480p/index.m3u8',
    '#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1920x1080',
    '1080p/index.m3u8'
  ].join('\n');

  assert.equal(
    parseHlsMasterBestVariant(master, 'https://cdn.example.com/vod/master.m3u8', '480p'),
    'https://cdn.example.com/vod/480p/index.m3u8'
  );
  assert.equal(
    parseHlsMasterBestVariant(master, 'https://cdn.example.com/vod/master.m3u8', '1080p'),
    'https://cdn.example.com/vod/1080p/index.m3u8'
  );

  const media = [
    '#EXTM3U',
    '#EXT-X-KEY:METHOD=AES-128,URI="enc.key"',
    '#EXTINF:6.0,',
    'seg-0.ts',
    '#EXTINF:6.0,',
    'seg-1.ts',
    '#EXT-X-ENDLIST'
  ].join('\n');

  const parsed = parseHlsMediaPlaylist(media, 'https://cdn.example.com/vod/1080p/index.m3u8');
  assert.equal(parsed.keyUrl, 'https://cdn.example.com/vod/1080p/enc.key');
  assert.deepEqual(parsed.segmentUrls, [
    'https://cdn.example.com/vod/1080p/seg-0.ts',
    'https://cdn.example.com/vod/1080p/seg-1.ts'
  ]);
  assert.equal(parsed.template.includes('__ANIMSTREAM_KEY_0__'), true);
  assert.equal(parsed.template.includes('__ANIMSTREAM_SEG_0__'), true);
  assert.equal(parsed.template.includes('__ANIMSTREAM_SEG_1__'), true);
});

test('computeWifiRetryDelayMs scales backoff cleanly for transient WiFi drops', () => {
  assert.equal(computeWifiRetryDelayMs(0), 450);
  assert.equal(computeWifiRetryDelayMs(1), 900);
  assert.equal(computeWifiRetryDelayMs(2), 1800);
  assert.equal(computeWifiRetryDelayMs(5), 8000);
});

test('hasExpiringTokenUrl and isStreamEntryExpired detect signed CDN links needing refresh', () => {
  assert.equal(hasExpiringTokenUrl('https://cdn.example.com/v.mp4?token=abc&expires=1700000000'), true);
  assert.equal(hasExpiringTokenUrl('https://cdn.example.com/get_video?id=123'), true);
  assert.equal(hasExpiringTokenUrl('https://cdn.example.com/anime/ep1.mp4'), false);

  const now = 1_700_000_000_000;
  assert.equal(
    isStreamEntryExpired(now - 90_000, 'https://cdn.example.com/v.mp4?token=abc', now),
    false
  );
  assert.equal(
    isStreamEntryExpired(now - 150_000, 'https://cdn.example.com/v.mp4?token=abc', now),
    true
  );
  assert.equal(
    isStreamEntryExpired(now - 180_000, 'https://cdn.example.com/anime/ep1.mp4', now),
    false
  );
  assert.equal(
    isStreamEntryExpired(now - 360_000, 'https://cdn.example.com/anime/ep1.mp4', now),
    true
  );
});

test('resumeAllFailedOrPaused requeues errored and paused downloads while clearing stale links', () => {
  const makeItem = (
    id: string,
    status: DownloadItem['status'],
    resolvedStreamUrl?: string
  ): DownloadItem => ({
    id,
    workId: 'w1',
    title: 'SPY×FAMILY',
    posterUrl: '',
    progress: status === 'completed' ? 100 : 12,
    status,
    fileSize: '',
    downloadDate: 0,
    preDetectStatus: resolvedStreamUrl ? 'ready' : 'idle',
    resolvedStreamUrl
  });

  const updated = resumeAllFailedOrPaused(
    [
      makeItem('done', 'completed', 'https://cdn.example/done.mp4'),
      makeItem('err1', 'error', 'https://cdn.example/old1.mp4?token=1'),
      makeItem('err2', 'error', 'https://cdn.example/old2.mp4?token=2'),
      makeItem('paused1', 'paused', 'https://cdn.example/old3.mp4?token=3')
    ],
    2
  );

  assert.equal(updated[0].status, 'completed');
  assert.equal(updated[1].status, 'detecting');
  assert.equal(updated[1].resolvedStreamUrl, undefined);
  assert.equal(updated[2].status, 'detecting');
  assert.equal(updated[3].status, 'queued');
  assert.equal(updated[3].preDetectStatus, 'idle');
});

test('groupDownloadsByAnimePlaylists separates each anime into its own sorted playlist', () => {
  const makeDl = (
    id: string,
    title: string,
    seasonNumber: number,
    episodeNumber: number,
    status: DownloadItem['status']
  ): DownloadItem => ({
    id,
    workId: title,
    title,
    seasonNumber,
    episodeNumber,
    episodeTitle: `Épisode ${episodeNumber}`,
    posterUrl: '',
    progress: status === 'completed' ? 100 : 0,
    status,
    fileSize: '',
    downloadDate: 0
  });

  const playlists = groupDownloadsByAnimePlaylists([
    makeDl('spy3-10', 'SPY×FAMILY 3', 1, 10, 'error'),
    makeDl('solo-2', 'Solo Leveling', 1, 2, 'completed'),
    makeDl('spy3-2', 'SPY×FAMILY 3', 1, 2, 'completed'),
    makeDl('solo-1', 'solo leveling', 1, 1, 'downloading'),
    makeDl('spy2-1', 'SPY×FAMILY 2', 1, 1, 'queued')
  ]);

  assert.equal(playlists.length, 3);
  assert.deepEqual(
    playlists.map(p => p.title),
    ['Solo Leveling', 'SPY×FAMILY 2', 'SPY×FAMILY 3']
  );

  // Solo Leveling playlist sorted Ep 1 -> Ep 2
  assert.deepEqual(playlists[0].items.map(i => i.id), ['solo-1', 'solo-2']);
  assert.equal(playlists[0].completedCount, 1);
  assert.equal(playlists[0].activeCount, 1);

  // SPY×FAMILY 3 playlist sorted Ep 2 -> Ep 10
  assert.deepEqual(playlists[2].items.map(i => i.id), ['spy3-2', 'spy3-10']);
  assert.equal(playlists[2].completedCount, 1);
  assert.equal(playlists[2].errorCount, 1);
});

test('DirectDownloaderConfig and shouldRequeueWorker match Kotlin DirectDownloader thresholds', () => {
  assert.equal(DirectDownloaderConfig.BLOCK, 3 * 1024 * 1024);
  assert.equal(DirectDownloaderConfig.WORKERS, 8);
  assert.equal(DirectDownloaderConfig.BUF, 128 * 1024);
  assert.equal(DirectDownloaderConfig.STALL_IDLE_MS, 15_000);
  assert.equal(DirectDownloaderConfig.STALL_SLOW_WINDOW_MS, 8_000);
  assert.equal(DirectDownloaderConfig.MIN_GLOBAL_SPEED_FOR_SLOW_CHECK, 300_000);
  assert.equal(DirectDownloaderConfig.SLOW_WORKER_THRESHOLD_BPS, 20_000);

  const now = 1_700_000_000_000;
  const idleWorker: WorkerState = {
    lastProgressAt: now - 15_000,
    windowStartMs: now - 15_000,
    windowBytes: 0,
    currentSpeedBps: 50_000
  };
  assert.equal(
    shouldRequeueWorker(
      idleWorker,
      50_000,
      now,
      DirectDownloaderConfig.STALL_IDLE_MS,
      DirectDownloaderConfig.STALL_SLOW_WINDOW_MS,
      DirectDownloaderConfig.MIN_GLOBAL_SPEED_FOR_SLOW_CHECK,
      DirectDownloaderConfig.SLOW_WORKER_THRESHOLD_BPS
    ),
    true
  );

  const slowWorker: WorkerState = {
    lastProgressAt: now - 1_000,
    windowStartMs: now - 8_500,
    windowBytes: 40_000,
    currentSpeedBps: 15_000
  };
  assert.equal(
    shouldRequeueWorker(
      slowWorker,
      450_000,
      now,
      DirectDownloaderConfig.STALL_IDLE_MS,
      DirectDownloaderConfig.STALL_SLOW_WINDOW_MS,
      DirectDownloaderConfig.MIN_GLOBAL_SPEED_FOR_SLOW_CHECK,
      DirectDownloaderConfig.SLOW_WORKER_THRESHOLD_BPS
    ),
    true
  );
  assert.equal(
    shouldRequeueWorker(
      slowWorker,
      200_000,
      now,
      DirectDownloaderConfig.STALL_IDLE_MS,
      DirectDownloaderConfig.STALL_SLOW_WINDOW_MS,
      DirectDownloaderConfig.MIN_GLOBAL_SPEED_FOR_SLOW_CHECK,
      DirectDownloaderConfig.SLOW_WORKER_THRESHOLD_BPS
    ),
    false
  );

  const err = new RequeueBlockException('stalled');
  assert.equal(err instanceof RequeueBlockException, true);
  assert.equal(err.name, 'RequeueBlockException');
});

test('download language helpers restrict options strictly to VF and VOSTFR', () => {
  assert.deepEqual(DOWNLOAD_LANGUAGES, ['VF', 'VOSTFR']);
  assert.equal(normalizeDownloadLanguage('VF'), 'VF');
  assert.equal(normalizeDownloadLanguage('VFF'), 'VF');
  assert.equal(normalizeDownloadLanguage('VFQ'), 'VF');
  assert.equal(normalizeDownloadLanguage('VOSTFR'), 'VOSTFR');
  assert.equal(normalizeDownloadLanguage('MULTI'), null);
  assert.equal(normalizeDownloadLanguage('VO'), null);

  assert.equal(lecteurMatchesDownloadLanguage('VFF', 'VF'), true);
  assert.equal(lecteurMatchesDownloadLanguage('VOSTFR', 'VF'), false);
  assert.equal(lecteurMatchesDownloadLanguage('VF', 'VOSTFR'), false);
  assert.equal(lecteurMatchesDownloadLanguage('VOSTFR', 'VOSTFR'), true);

  const ep: GroupedEpisode = {
    key: 'ep-langs-1',
    titre_serie: 'Dandadan',
    saison: 1,
    episode: 1,
    cle_tri: '001|0001',
    episode_title: 'Ép 1',
    synopsis: '',
    duration: '24 min',
    languages: ['VF', 'VOSTFR', 'VO'],
    lecteursLoaded: true,
    lecteurs: [
      { id: 'l1', film_id: '1', nom_serveur: 'Sibnet', url_iframe: 'https://sibnet.ru/1', langue: 'VOSTFR', statut: 'actif', qualite: '1080p' },
      { id: 'l2', film_id: '1', nom_serveur: 'VOE', url_iframe: 'https://voe.sx/2', langue: 'VFF', statut: 'actif', qualite: '720p' },
      { id: 'l3', film_id: '1', nom_serveur: 'Raw', url_iframe: 'https://raw.example/3', langue: 'VO', statut: 'actif', qualite: '1080p' }
    ],
    sourceFilmIds: ['1']
  };
  assert.deepEqual(getEpisodeAvailableDownloadLanguages(ep), ['VF', 'VOSTFR']);
});

test('selectBestStreamForQuality strictly isolates VF and VOSTFR without cross-language fallback', () => {
  const vostfrOnly = [
    {
      lecteurId: 'vostfr-1',
      serverName: 'Sibnet',
      language: 'VOSTFR',
      iframeUrl: 'https://embed.example/vostfr',
      streamUrl: 'https://cdn.example/vostfr_1080p.mp4',
      qualities: ['1080p' as const],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    }
  ];

  // Must NEVER fall back to VOSTFR when VF is requested
  assert.equal(selectBestStreamForQuality(vostfrOnly, 'Auto', true, 'VF'), null);

  const mixed = [
    ...vostfrOnly,
    {
      lecteurId: 'vf-1',
      serverName: 'VOE',
      language: 'VF',
      iframeUrl: 'https://embed.example/vf',
      streamUrl: 'https://cdn.example/vf_720p.mp4',
      qualities: ['720p' as const],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    }
  ];

  const vfPicked = selectBestStreamForQuality(mixed, '1080p', true, 'VF');
  const vostfrPicked = selectBestStreamForQuality(mixed, '1080p', true, 'VOSTFR');
  assert.equal(vfPicked?.streamUrl, 'https://cdn.example/vf_720p.mp4');
  assert.equal(vfPicked?.language, 'VF');
  assert.equal(vostfrPicked?.streamUrl, 'https://cdn.example/vostfr_1080p.mp4');
  assert.equal(vostfrPicked?.language, 'VOSTFR');
});

test('detectStreamsFromLecteurs partitions detectionCache by language so VF and VOSTFR switch links cleanly', async () => {
  const epKey = 'test-cache-isolation-ep1';
  clearDetectionCacheForEpisode(epKey);

  const lecteurs: MergedLecteur[] = [
    {
      id: 'vostfr-srv',
      film_id: '10',
      nom_serveur: 'Sibnet',
      url_iframe: 'https://embed.example/vostfr',
      langue: 'VOSTFR',
      statut: 'actif',
      qualite: '1080p'
    },
    {
      id: 'vf-srv',
      film_id: '11',
      nom_serveur: 'VOE',
      url_iframe: 'https://embed.example/vf',
      langue: 'VF',
      statut: 'actif',
      qualite: '720p'
    }
  ];

  const originalFetch = globalThis.fetch;
  const sentLanguagePayloads: string[][] = [];
  globalThis.fetch = (async (_input: RequestInfo | URL, init?: RequestInit) => {
    const body = JSON.parse(String(init?.body || '{}')) as {
      candidates?: Array<{ id: string; nom_serveur: string; url_iframe: string; langue: string }>;
    };
    const cands = body.candidates || [];
    sentLanguagePayloads.push(cands.map(c => c.langue));
    const results = cands.map(c => ({
      lecteurId: c.id,
      serverName: c.nom_serveur,
      language: c.langue,
      iframeUrl: c.url_iframe,
      streamUrl: `https://cdn.example/${c.langue.toLowerCase()}/video.mp4`,
      qualities: [c.langue === 'VOSTFR' ? '1080p' : '720p'],
      isDirectFile: true,
      isAdaptive: false,
      reachable: true
    }));
    return new Response(JSON.stringify({ results }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' }
    });
  }) as typeof fetch;

  try {
    const vostfrRes = await detectStreamsFromLecteurs(epKey, lecteurs, {
      languageFilter: 'VOSTFR',
      preferDirectFile: true
    });
    assert.equal(vostfrRes.bestStream?.language, 'VOSTFR');
    assert.equal(vostfrRes.bestStream?.streamUrl, 'https://cdn.example/vostfr/video.mp4');

    const vfRes = await detectStreamsFromLecteurs(epKey, lecteurs, {
      languageFilter: 'VF',
      preferDirectFile: true
    });
    assert.equal(vfRes.bestStream?.language, 'VF');
    assert.equal(vfRes.bestStream?.streamUrl, 'https://cdn.example/vf/video.mp4');

    assert.deepEqual(sentLanguagePayloads, [['VOSTFR'], ['VF']]);
  } finally {
    globalThis.fetch = originalFetch;
    clearDetectionCacheForEpisode(epKey);
  }
});

test('isVoeLecteur detects VOE, voembed, and embed variants', () => {
  assert.equal(isVoeLecteur({ nom_serveur: 'LECTEUR VOE' }), true);
  assert.equal(isVoeLecteur({ nom_serveur: 'VOE', fournisseur: 'voembed' }), true);
  assert.equal(isVoeLecteur({ url_iframe: 'https://embed1-voe.test/embed-jbcd9nkbexbz.html' }), true);
  assert.equal(isVoeLecteur({ url_iframe: 'https://voe.sx/e/xyz' }), true);
  assert.equal(isVoeLecteur({ nom_serveur: 'LECTEUR myTV', fournisseur: 'myTV' }), false);
  assert.equal(isVoeLecteur({ nom_serveur: 'MOON', url_iframe: 'https://moon.to/1' }), false);
});

test('sortLecteurs preserves first natural server order ahead of later VOE server within same language', () => {
  const lecteurs: MergedLecteur[] = [
    { id: '1', film_id: '10', nom_serveur: 'Serveur 1', url_iframe: 'https://stape.to/1', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' },
    { id: '2', film_id: '10', nom_serveur: 'Serveur 2', url_iframe: 'https://mytv.to/1', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' },
    { id: '3', film_id: '10', nom_serveur: 'Serveur 3 VOE', url_iframe: 'https://embed1-voe.test/embed-jbcd9nkbexbz.html', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' },
    { id: '4', film_id: '10', nom_serveur: 'Serveur 4', url_iframe: 'https://moon.to/1', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' }
  ];

  const sorted = sortLecteurs(lecteurs);
  assert.equal(sorted[0].id, '1'); // 1er lecteur stays strictly #1
  assert.equal(sorted[0].nom_serveur, 'Serveur 1');
  assert.equal(sorted.length, 4);
});

test('detectStreamsFromLecteurs sends literally the first active lecteur at index 0 before VOE', async () => {
  const epKey = 'first-lecteur-order-check';
  clearDetectionCacheForEpisode(epKey);
  const lecteurs: MergedLecteur[] = [
    { id: 's1', film_id: '20', nom_serveur: 'Serveur 1', url_iframe: 'https://host1.example/embed-1', langue: 'VF', statut: 'actif', qualite: 'HD' },
    { id: 's2', film_id: '20', nom_serveur: 'VOE', url_iframe: 'https://voe.example/embed-2', langue: 'VF', statut: 'actif', qualite: 'HD' }
  ];

  const originalFetch = globalThis.fetch;
  let sentIds: string[] = [];
  globalThis.fetch = (async (_input: RequestInfo | URL, init?: RequestInit) => {
    const body = JSON.parse(String(init?.body || '{}')) as {
      candidates?: Array<{ id: string; nom_serveur: string; url_iframe: string; langue: string }>;
    };
    const cands = body.candidates || [];
    sentIds = cands.map(c => c.id);
    const results = cands.map(c => ({
      lecteurId: c.id,
      serverName: c.nom_serveur,
      language: c.langue,
      iframeUrl: c.url_iframe,
      streamUrl: `https://cdn.example/${c.id}/master.m3u8`,
      qualities: ['1080p', '720p', '480p'],
      isDirectFile: false,
      isAdaptive: true,
      reachable: true
    }));
    return new Response(JSON.stringify({ results }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' }
    });
  }) as typeof fetch;

  try {
    const res = await detectStreamsFromLecteurs(epKey, lecteurs, { languageFilter: 'VF' });
    assert.deepEqual(sentIds, ['s1', 's2']);
    assert.equal(res.bestStream?.lecteurId, 's1');
    assert.deepEqual(res.qualities, ['1080p', '720p', '480p']);
  } finally {
    globalThis.fetch = originalFetch;
    clearDetectionCacheForEpisode(epKey);
  }
});

test('adjustVoeStreamQualityUrl and extractQualitiesFromLabel map VOE 1080p and 480p streams accurately', () => {
  const voe1080Url = 'https://host2.test/hls2/03/02190/jbcd9nkbexbz_n/index-v1-a1.m3u8?t=token123&s=123';
  const voe480Url = 'https://host2.test/hls2/03/02190/jbcd9nkbexbz_l/index-v1-a1.m3u8?t=token123&s=123';

  const qs = extractQualitiesFromLabel(voe1080Url);
  assert.deepEqual(qs, ['1080p', '480p']);

  // When requesting 480p, URL transitions from _n to _l
  const adjusted480 = adjustVoeStreamQualityUrl(voe1080Url, '480p');
  assert.equal(adjusted480, voe480Url);

  // When requesting 1080p, URL transitions from _l to _n
  const adjusted1080 = adjustVoeStreamQualityUrl(voe480Url, '1080p');
  assert.equal(adjusted1080, voe1080Url);
});

test('typographic normalization merges curly apostrophes, accents, spacing, and prioritizes tmdb_id', () => {
  assert.equal(normalizeTextForSearch('L’Épée  Sacrée'), "l'epee sacree");
  assert.equal(normalizeSeriesGroupingKey('L’Épée  Sacrée'), 'l epee sacree');
  assert.equal(buildSupabaseIlikeWildcardPattern("A Returner’s  Magic"), 'A*Returner*s*Magic');

  const rawFilms: RawFilmRow[] = [
    {
      id: 1,
      media_type: 'anime',
      titre_serie: 'L’Épée Sacrée',
      titre: 'L’Épée Sacrée — S01E10',
      saison: 1,
      episode: 10,
      langue: 'VOSTFR',
      tmdb_id: 77701
    },
    {
      id: 2,
      media_type: 'anime',
      titre_serie: "l'epee   sacree",
      titre: "l'epee   sacree — S01E11",
      saison: 1,
      episode: 11,
      langue: 'VOSTFR',
      tmdb_id: null
    },
    // Different spelling/romaji title sharing the exact same tmdb_id
    {
      id: 3,
      media_type: 'anime',
      titre_serie: 'Sacred Blade Chronicles',
      titre: 'Sacred Blade Chronicles — S01E12',
      saison: 1,
      episode: 12,
      langue: 'VF',
      tmdb_id: 77701
    }
  ];

  const works = groupSupabaseCatalog(rawFilms, []);
  assert.equal(works.length, 1);
  assert.deepEqual(
    works[0].episodes.map(e => e.episode),
    [10, 11, 12]
  );

  const searchHits = smartSearchWorks(works, "l'epee sacree");
  assert.equal(searchHits.length, 1);
  assert.equal(searchHits[0].episodes.length, 3);
});

test('mergeGroupedWorks merges Episode 11 incrementally by tmdb_id or normalized typography', () => {
  const existing = groupSupabaseCatalog(
    [
      {
        id: 10,
        media_type: 'anime',
        titre_serie: 'A Returner’s Magic Should Be Special',
        titre: 'Épisode 10',
        saison: 1,
        episode: 10,
        tmdb_id: 204832
      }
    ],
    []
  );

  const delta = groupSupabaseCatalog(
    [
      {
        id: 11,
        media_type: 'anime',
        titre_serie: "A Returner's  Magic Should Be Special",
        titre: 'Épisode 11',
        saison: 1,
        episode: 11,
        tmdb_id: 204832
      }
    ],
    []
  );

  const merged = mergeGroupedWorks(existing, delta);
  assert.equal(merged.length, 1);
  assert.deepEqual(merged[0].episodes.map(e => e.episode), [10, 11]);
});

test('incremental public.films query builder, watermark tracking, and lecteur hydration capture new episode 11', async () => {
  const urlWithBoth = buildIncrementalFilmsQueryUrl('https://demo.supabase.co', {
    lastFilmId: 100,
    lastDateAjout: '2026-12-15T10:00:00Z',
    offset: 0,
    limit: 1000
  });
  assert.equal(urlWithBoth.includes('/rest/v1/films?'), true);
  assert.equal(urlWithBoth.includes('order=date_ajout.asc.nullslast,id.asc'), true);
  assert.equal(urlWithBoth.includes('id.gt.100'), true);

  const wm = extractMaxWatermarkFromRows([
    { id: 101, date_ajout: '2026-12-15T11:00:00Z' },
    { id: 105, date_ajout: '2026-12-16T08:30:00Z' }
  ]);
  assert.equal(wm.maxFilmId, 105);
  assert.equal(wm.maxDateAjout, '2026-12-16T08:30:00Z');

  const originalFetch = globalThis.fetch;
  const requestedUrls: string[] = [];
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = String(input);
    requestedUrls.push(url);
    if (url.includes('/rest/v1/films?') && url.includes('date_ajout')) {
      // Simulate schema without date_ajout filter or HTTP 400 to test automatic id.gt fallback
      return new Response('column date_ajout does not exist', { status: 400 });
    }
    if (url.includes('/rest/v1/films?') && url.includes('id=gt.100')) {
      return new Response(
        JSON.stringify([
          {
            id: 101,
            media_type: 'anime',
            titre_serie: "A Returner's Magic Should Be Special",
            titre: 'Épisode 11',
            saison: 1,
            episode: 11,
            code_episode: 'S01E11',
            tmdb_id: 204832
          }
        ]),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    }
    if (url.includes('/rest/v1/lecteurs?') && url.includes('101')) {
      return new Response(
        JSON.stringify([
          {
            id: 5001,
            film_id: 101,
            nom_serveur: 'LECTEUR 1',
            url_iframe: 'https://cdn.example/embed/101',
            langue: 'VOSTFR',
            statut: 'actif'
          }
        ]),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    }
    return new Response('[]', { status: 200, headers: { 'Content-Type': 'application/json' } });
  }) as typeof fetch;

  try {
    const delta = await fetchIncrementalCatalogUpdates('https://demo.supabase.co', 'anon-key', {
      lastFilmId: 100,
      lastDateAjout: '2026-12-15T10:00:00Z'
    });
    assert.equal(requestedUrls.some(u => u.includes('/rest/v1/films?') && u.includes('id=gt.100&order=id.asc')), true);
    assert.equal(requestedUrls.some(u => u.includes('/rest/v1/lecteurs?')), true);
    assert.equal(delta.maxFilmId, 101);
    assert.equal(delta.works.length, 1);
    assert.equal(delta.works[0].episodes[0].episode, 11);
    assert.equal(delta.works[0].episodes[0].lecteurs.length, 1);
    assert.equal(delta.works[0].episodes[0].lecteurs[0].url_iframe, 'https://cdn.example/embed/101');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('trailing season number groups to Season 2 and TMDB fallback retries without trailing digit', async () => {
  assert.deepEqual(stripTrailingSeasonNumber("A Returner's Magic Should Be Special 2"), {
    baseTitle: "A Returner's Magic Should Be Special",
    seasonNumber: 2
  });
  // Protected numbers must NOT be stripped
  assert.deepEqual(stripTrailingSeasonNumber('Mob Psycho 100'), {
    baseTitle: 'Mob Psycho 100',
    seasonNumber: null
  });
  assert.deepEqual(stripTrailingSeasonNumber('Kaiju No. 8'), {
    baseTitle: 'Kaiju No. 8',
    seasonNumber: null
  });

  const works = groupSupabaseCatalog(
    [
      {
        id: 200,
        media_type: 'anime',
        titre_serie: "A Returner's Magic Should Be Special 2",
        titre: 'Épisode 1',
        saison: 1,
        episode: 1,
        langue: 'VOSTFR'
      }
    ],
    []
  );
  assert.equal(works.length, 1);
  assert.equal(works[0].titre_serie, "A Returner's Magic Should Be Special");
  assert.equal(works[0].episodes[0].saison, 2);
  assert.equal(works[0].episodes[0].code_episode, 'S02E01');

  // Test TMDB fallback: query with "2" fails or creates a separate duplicate/movie, retry without "2" succeeds cleanly
  const tmdbQueries: string[] = [];
  const meta = await fetchTmdbMetadataWithFallback(
    {
      titre_serie: "A Returner's Magic Should Be Special 2",
      type: 'anime',
      has_explicit_year: true,
      release_year: 2025
    },
    'test-key',
    async (pathWithParams: string) => {
      tmdbQueries.push(pathWithParams);
      const qMatch = /[?&]query=([^&]+)/.exec(pathWithParams);
      const decodedQ = qMatch ? decodeURIComponent(qMatch[1]) : '';
      if (decodedQ.endsWith(' 2')) {
        // Return empty or wrong duplicate entry so fallback retries without " 2"
        return { status: 200, data: { results: [] } };
      }
      if (decodedQ === "A Returner's Magic Should Be Special" && !pathWithParams.includes('first_air_date_year')) {
        return {
          status: 200,
          data: {
            results: [
              {
                id: 204832,
                name: "A Returner's Magic Should Be Special",
                poster_path: '/returner.jpg',
                backdrop_path: '/returner_bg.jpg',
                overview: 'Desir Arman...',
                media_type: 'tv',
                genre_ids: [16, 10759],
                origin_country: ['JP'],
                original_language: 'ja'
              }
            ]
          }
        };
      }
      return { status: 200, data: { results: [] } };
    }
  );

  assert.ok(meta);
  assert.equal(meta.tmdb_id, 204832);
  assert.equal(meta.impliedSeason, 2);
  assert.equal(meta.poster_url, 'https://image.tmdb.org/t/p/w500/returner.jpg');
  assert.equal(
    tmdbQueries.some(q => decodeURIComponent(q).includes("query=A Returner's Magic Should Be Special&")),
    true
  );
});

test('comma/period titles like Tantei wa mou, Shindeiru. build wildcard pattern and merge Season 2 variants cleanly', () => {
  assert.equal(
    buildSupabaseIlikeWildcardPattern('Tantei wa mou, Shindeiru.'),
    'Tantei*wa*mou*Shindeiru'
  );

  const works = groupSupabaseCatalog(
    [
      {
        id: 301,
        media_type: 'anime',
        titre_serie: 'Tantei wa mou, Shindeiru.',
        titre: 'Épisode 1',
        saison: 1,
        episode: 1,
        code_episode: 'S01E01',
        langue: 'VOSTFR'
      },
      {
        id: 302,
        media_type: 'anime',
        titre_serie: 'Tantei wa mou, Shindeiru. (VF)',
        titre: 'Épisode 1',
        saison: 1,
        episode: 1,
        code_episode: 'S01E01',
        langue: 'VF'
      },
      {
        id: 303,
        media_type: 'anime',
        titre_serie: 'Tantei wa mou, Shindeiru. 2',
        titre: 'Épisode 6',
        saison: 1,
        episode: 6,
        code_episode: 'S01E06',
        langue: 'VOSTFR'
      },
      {
        id: 304,
        media_type: 'anime',
        titre_serie: 'Tantei wa mou, Shindeiru. 2 - Tantei wa mou, Shindeiru. 2',
        titre: 'Épisode 11',
        saison: 1,
        episode: 11,
        code_episode: 'S01E11',
        langue: 'VOSTFR'
      }
    ],
    []
  );

  assert.equal(works.length, 1);
  assert.equal(works[0].titre_serie, 'Tantei wa mou, Shindeiru.');
  assert.deepEqual(works[0].seasons, [1, 2]);
  assert.deepEqual(
    works[0].episodes.map(e => ({ s: e.saison, e: e.episode, langs: e.languages })),
    [
      { s: 1, e: 1, langs: ['VF', 'VOSTFR'] },
      { s: 2, e: 6, langs: ['VOSTFR'] },
      { s: 2, e: 11, langs: ['VOSTFR'] }
    ]
  );
});

test('isCatalogCacheSnapshotCompatible rejects stale pre-update catalog caches and accepts current schema', () => {
  assert.equal(isCatalogCacheSnapshotCompatible(null), false);
  assert.equal(isCatalogCacheSnapshotCompatible({ works: [], synced: true, syncedAt: 1 }), false);
  assert.equal(
    isCatalogCacheSnapshotCompatible({
      works: [],
      synced: true,
      syncedAt: 1,
      schemaVersion: CATALOG_CACHE_SCHEMA_VERSION - 1
    }),
    false
  );
  assert.equal(
    isCatalogCacheSnapshotCompatible({
      works: [],
      synced: true,
      syncedAt: 1,
      schemaVersion: CATALOG_CACHE_SCHEMA_VERSION
    }),
    true
  );
});

test('pickInitialLecteur chooses the 1st active lecteur and pickNextLecteur cycles when switching', () => {
  const ep: GroupedEpisode = {
    key: 'ep-1',
    titre_serie: 'Test Anime',
    saison: 1,
    episode: 1,
    episode_title: 'Épisode 1',
    code_episode: 'S01E01',
    cle_tri: '01-0001',
    synopsis: '',
    languages: ['VF', 'VOSTFR'],
    duration: '24 min',
    sourceFilmIds: ['1'],
    lecteursLoaded: true,
    lecteurs: [
      {
        id: 'dead-1',
        film_id: '1',
        nom_serveur: 'DeadServer',
        url_iframe: 'https://dead.example/1',
        langue: 'VF',
        statut: 'mort',
        qualite: 'HD'
      },
      {
        id: 'srv-1',
        film_id: '1',
        nom_serveur: 'Sibnet',
        url_iframe: 'https://video.sibnet.ru/shell.php?videoid=1',
        langue: 'VOSTFR',
        statut: 'actif',
        qualite: 'HD'
      },
      {
        id: 'srv-2',
        film_id: '1',
        nom_serveur: 'Sendvid',
        url_iframe: 'https://sendvid.com/embed/abc',
        langue: 'VF',
        statut: 'actif',
        qualite: 'HD'
      }
    ]
  };

  assert.equal(pickInitialLecteur(ep)?.id, 'srv-1');
  assert.equal(pickNextLecteur(ep, 'srv-1')?.id, 'srv-2');
  assert.equal(pickNextLecteur(ep, 'srv-2')?.id, 'srv-1');
});

test('computeSwipeSeekTarget advances forward, rewinds backward, and clamps within bounds', () => {
  const fwd = computeSwipeSeekTarget(120, 1440, 100, 400, 90);
  assert.equal(fwd.deltaSec, 23);
  assert.ok(Math.abs(fwd.targetSec - 142.5) < 0.01);

  const back = computeSwipeSeekTarget(120, 1440, -100, 400, 90);
  assert.equal(back.deltaSec, -22);
  assert.ok(Math.abs(back.targetSec - 97.5) < 0.01);

  const clampedStart = computeSwipeSeekTarget(5, 1440, -400, 400, 90);
  assert.equal(clampedStart.targetSec, 0);
  assert.equal(clampedStart.deltaSec, -5);

  const clampedEnd = computeSwipeSeekTarget(1430, 1440, 400, 400, 90);
  assert.equal(clampedEnd.targetSec, 1439);
});

test('stripTrailingSeasonNumber handles parenthesized, bracketed, ordinal, final, and Act suffixes', () => {
  assert.deepEqual(stripTrailingSeasonNumber('Ace of Diamond (Saison 1)'), {
    baseTitle: 'Ace of Diamond',
    seasonNumber: 1
  });
  assert.deepEqual(stripTrailingSeasonNumber('Ace of Diamond (Saison 2)'), {
    baseTitle: 'Ace of Diamond',
    seasonNumber: 2
  });
  assert.deepEqual(stripTrailingSeasonNumber('Ace of Diamond [Season 3]'), {
    baseTitle: 'Ace of Diamond',
    seasonNumber: 3
  });
  assert.deepEqual(stripTrailingSeasonNumber('Diamond no Ace: Second Season'), {
    baseTitle: 'Diamond no Ace',
    seasonNumber: 2
  });
  assert.deepEqual(stripTrailingSeasonNumber('Diamond no Ace: Act II'), {
    baseTitle: 'Diamond no Ace',
    seasonNumber: 2
  });
  assert.deepEqual(stripTrailingSeasonNumber('Attack on Titan: The Final Season'), {
    baseTitle: 'Attack on Titan',
    seasonNumber: null
  });
  assert.deepEqual(stripTrailingSeasonNumber('Mob Psycho 100'), {
    baseTitle: 'Mob Psycho 100',
    seasonNumber: null
  });
  assert.deepEqual(stripTrailingSeasonNumber('Kaiju No. 8'), {
    baseTitle: 'Kaiju No. 8',
    seasonNumber: null
  });
});

test('extractSeasonEpisodeFromTitle catches double-episode AxB scraper misparses', () => {
  assert.deepEqual(
    extractSeasonEpisodeFromTitle('Bleach 052x053 VOSTFR', 52, 53, null, false),
    { saison: 1, episode: 52 }
  );
  assert.deepEqual(
    extractSeasonEpisodeFromTitle('Bleach 068x069 VOSTFR', 0, 0, null, false),
    { saison: 1, episode: 68 }
  );
  assert.deepEqual(
    extractSeasonEpisodeFromTitle('Bleach S02E05', 2, 5, null, false),
    { saison: 2, episode: 5 }
  );
});

test('groupSupabaseCatalog collapses residual Bleach-like false seasons S52E53 and merges aliases across seasons', () => {
  const bleachRows: RawFilmRow[] = [
    { id: 1, media_type: 'anime', titre_serie: 'Bleach', titre: 'Bleach S01E01', saison: 1, episode: 1, code_episode: 'S01E01' },
    { id: 2, media_type: 'anime', titre_serie: 'Bleach', titre: 'Bleach S52E53', saison: 52, episode: 53, code_episode: 'S52E53' },
    { id: 3, media_type: 'anime', titre_serie: 'Bleach', titre: 'Bleach S68E69', saison: 68, episode: 69, code_episode: 'S68E69' }
  ];
  const bleachWorks = groupSupabaseCatalog(bleachRows, []);
  assert.equal(bleachWorks.length, 1);
  assert.deepEqual(bleachWorks[0].seasons, [1]);
  assert.deepEqual(
    bleachWorks[0].episodes.map(e => e.code_episode),
    ['S01E01', 'S01E52', 'S01E68']
  );

  const diamondRows: RawFilmRow[] = [
    {
      id: 10,
      media_type: 'anime',
      titre_serie: 'Diamond no Ace',
      original_title: 'Ace of Diamond',
      aliases: ['Ace of Diamond', 'Daiya no A'],
      titre: 'Ace of Diamond (Saison 1) 1',
      saison: 1,
      episode: 1,
      tmdb_id: 62127
    },
    {
      id: 11,
      media_type: 'anime',
      titre_serie: 'Ace of Diamond (Saison 2)',
      titre: 'Ace of Diamond (Saison 2) 1',
      saison: 1,
      episode: 1,
      tmdb_id: 62127
    },
    {
      id: 12,
      media_type: 'anime',
      titre_serie: 'Diamond no Ace: Act II',
      titre: 'Diamond no Ace: Act II 1',
      saison: 3,
      episode: 1,
      tmdb_id: 62127
    }
  ];
  const diamondWorks = groupSupabaseCatalog(diamondRows, []);
  assert.equal(diamondWorks.length, 1);
  assert.deepEqual(diamondWorks[0].seasons, [1, 2, 3]);
  assert.equal(diamondWorks[0].episodes.length, 3);
  assert.ok(diamondWorks[0].aliases?.includes('Ace of Diamond'));
});

test('selectBestTmdbAnimeCandidate excludes live-action movies and prioritizes Japanese anime (genre 16)', async () => {
  const mixedResults = [
    {
      id: 1,
      title: 'Bleach',
      media_type: 'movie',
      genre_ids: [28, 14], // live-action movie
      poster_path: '/live_action_movie.jpg'
    },
    {
      id: 2,
      name: 'Bleach Live',
      media_type: 'tv',
      genre_ids: [18], // live-action TV show
      poster_path: '/live_action_tv.jpg'
    },
    {
      id: 3,
      name: 'Bleach',
      media_type: 'tv',
      genre_ids: [16, 10759],
      origin_country: ['US'],
      original_language: 'en',
      poster_path: '/western_cartoon.jpg'
    },
    {
      id: 4,
      name: 'Bleach',
      media_type: 'tv',
      genre_ids: [16, 10759],
      origin_country: ['JP'],
      original_language: 'ja',
      poster_path: '/bleach_anime.jpg'
    }
  ];

  const pickedTv = selectBestTmdbAnimeCandidate(mixedResults, 'tv', 'Bleach');
  assert.ok(pickedTv);
  assert.equal(pickedTv.id, 4);

  // Live-action-only results must return null for anime
  const onlyLiveAction = mixedResults.slice(0, 2);
  assert.equal(selectBestTmdbAnimeCandidate(onlyLiveAction, 'tv', 'Bleach'), null);
  assert.equal(selectBestTmdbAnimeCandidate(onlyLiveAction, 'movie', 'Bleach'), null);

  // Ensure fetchTmdbMetadataWithFallback never calls /search/multi for anime series
  const calledPaths: string[] = [];
  const res = await fetchTmdbMetadataWithFallback(
    { titre_serie: 'Bleach', type: 'anime', has_explicit_year: false, release_year: 0 },
    'test-key',
    async path => {
      calledPaths.push(path);
      return { status: 200, data: { results: onlyLiveAction } };
    }
  );
  assert.equal(res, null);
  assert.equal(calledPaths.some(p => p.includes('/search/multi')), false);
});

test('fetchTmdbMetadataWithFallback falls back to animated movie (genre 16) for single-episode anime like Kimi no Na wa.', async () => {
  const calledPaths: string[] = [];
  const res = await fetchTmdbMetadataWithFallback(
    {
      titre_serie: 'Kimi no Na wa.',
      type: 'anime',
      has_explicit_year: true,
      release_year: 1991, // poisoned year from old drama cache
      episodes: [{ key: 'ep1' }]
    },
    'test-key',
    async path => {
      calledPaths.push(path);
      if (path.startsWith('/search/tv')) {
        return {
          status: 200,
          data: {
            results: [
              {
                id: 991,
                name: 'Kimi no Na wa.',
                media_type: 'tv',
                genre_ids: [18], // 1991 NHK live-action drama
                origin_country: ['JP'],
                original_language: 'ja',
                first_air_date: '1991-04-01',
                poster_path: '/nhk_1991_drama.jpg'
              }
            ]
          }
        };
      }
      if (path.startsWith('/search/movie')) {
        return {
          status: 200,
          data: {
            results: [
              {
                id: 372058,
                title: 'Your Name.',
                original_title: 'Kimi no Na wa.',
                media_type: 'movie',
                genre_ids: [16, 10749, 18], // 2016 animated movie
                original_language: 'ja',
                release_date: '2016-08-26',
                poster_path: '/your_name_2016.jpg'
              },
              {
                id: 777,
                title: 'Kimi no Na wa. Live Action',
                media_type: 'movie',
                genre_ids: [18],
                original_language: 'ja',
                poster_path: '/live_movie.jpg'
              }
            ]
          }
        };
      }
      return { status: 404, data: null };
    }
  );

  assert.ok(res);
  assert.equal(res.tmdb_id, 372058);
  assert.equal(res.poster_url.endsWith('/your_name_2016.jpg'), true);
  // Movie fallback must NOT include the poisoned 1991 year filter
  assert.equal(
    calledPaths.some(p => p.startsWith('/search/movie') && p.includes('year=1991')),
    false
  );

  // Multi-episode anime series must NEVER fall back to /search/movie
  const multiPaths: string[] = [];
  const multiRes = await fetchTmdbMetadataWithFallback(
    {
      titre_serie: 'Kimi no Na wa.',
      type: 'anime',
      has_explicit_year: false,
      release_year: 0,
      episodes: [{ key: 'ep1' }, { key: 'ep2' }]
    },
    'test-key',
    async path => {
      multiPaths.push(path);
      return { status: 200, data: { results: [] } };
    }
  );
  assert.equal(multiRes, null);
  assert.equal(multiPaths.some(p => p.startsWith('/search/movie')), false);
});






