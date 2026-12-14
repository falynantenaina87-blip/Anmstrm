import test from 'node:test';
import assert from 'node:assert/strict';
import {
  loadFavoritesMap,
  resolveFavoriteWorks,
  saveFavoritesMap,
  toggleFavoriteEntry
} from './favoritesStore';
import { parseEpisodeKeyParts, resolveResumeItems } from './resumeHelper';
import { GroupedWork } from '../types';

function makeWork(id: string, title: string, overrides: Partial<GroupedWork> = {}): GroupedWork {
  return {
    id,
    titre_serie: title,
    type: 'anime',
    poster_url: '',
    backdrop_url: '',
    synopsis: '',
    release_year: 2024,
    rating: 8.5,
    genres: ['Action'],
    seasons: [1],
    episodes: [],
    availableLanguages: ['VF', 'VOSTFR'],
    ...overrides
  };
}

test('toggleFavoriteEntry adds, updates, and removes favorites cleanly', () => {
  const work = makeWork('work-anime-solo-leveling', 'Solo Leveling', {
    poster_url: 'https://example.com/sl.jpg'
  });

  const first = toggleFavoriteEntry({}, work, 1000);
  assert.equal(first.isFavorite, true);
  assert.equal(first.nextMap[work.id]?.titre_serie, 'Solo Leveling');
  assert.equal(first.nextMap[work.id]?.poster_url, 'https://example.com/sl.jpg');

  const second = toggleFavoriteEntry(first.nextMap, work, 2000);
  assert.equal(second.isFavorite, false);
  assert.equal(second.nextMap[work.id], undefined);
});

test('favorites storage roundtrip + enriched work resolution', () => {
  const store = new Map<string, string>();
  const mockStorage = {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => {
      store.set(k, v);
    }
  };

  const w1 = makeWork('work-anime-frieren', 'Frieren', { poster_url: 'https://img/frieren.jpg' });
  const w2 = makeWork('work-anime-dandadan', 'DanDaDan');
  let map = toggleFavoriteEntry({}, w1, 100).nextMap;
  map = toggleFavoriteEntry(map, w2, 200).nextMap;
  saveFavoritesMap(map, mockStorage);

  const loaded = loadFavoritesMap(mockStorage);
  assert.equal(Object.keys(loaded).length, 2);

  const enriched = new Map<string, GroupedWork>([
    [w2.id, makeWork(w2.id, 'DanDaDan', { poster_url: 'https://anilist/dandadan.jpg' })]
  ]);
  const resolved = resolveFavoriteWorks(loaded, [w1, w2], enriched);
  assert.equal(resolved[0].id, w2.id); // most recent first
  assert.equal(resolved[0].poster_url, 'https://anilist/dandadan.jpg');
  assert.equal(resolved[1].id, w1.id);
  assert.equal(resolved[1].poster_url, 'https://img/frieren.jpg');
});

test('parseEpisodeKeyParts parses standard GroupedEpisode keys accurately', () => {
  const parsed = parseEpisodeKeyParts('anime::solo leveling::S2E14');
  assert.ok(parsed);
  assert.equal(parsed.workGroupPrefix, 'anime::solo leveling');
  assert.equal(parsed.inferredWorkId, 'work-anime-solo-leveling');
  assert.equal(parsed.season, 2);
  assert.equal(parsed.episode, 14);
});

test('resolveResumeItems deduplicates by anime, sorts by most recent, and enriches posters', () => {
  const works = [
    makeWork('work-anime-solo-leveling', 'Solo Leveling'),
    makeWork('work-anime-frieren', 'Frieren')
  ];
  const enriched = new Map<string, GroupedWork>([
    [
      'work-anime-frieren',
      makeWork('work-anime-frieren', 'Frieren', {
        poster_url: 'https://img/frieren.jpg',
        backdrop_url: 'https://img/frieren-bg.jpg'
      })
    ]
  ]);

  const resume = resolveResumeItems(
    {
      'anime::solo leveling::S1E3': {
        episodeKey: 'anime::solo leveling::S1E3',
        positionSec: 120,
        durationSec: 1200,
        updatedAt: 500
      },
      'anime::frieren::S1E1': {
        episodeKey: 'anime::frieren::S1E1',
        positionSec: 300,
        durationSec: 1400,
        updatedAt: 1000
      },
      'anime::frieren::S1E2': {
        episodeKey: 'anime::frieren::S1E2',
        positionSec: 700,
        durationSec: 1400,
        updatedAt: 2000
      }
    },
    works,
    enriched
  );

  assert.equal(resume.length, 2);
  assert.equal(resume[0].work.id, 'work-anime-frieren');
  assert.equal(resume[0].episodeNumber, 2);
  assert.equal(resume[0].percent, 50);
  assert.equal(resume[0].work.backdrop_url, 'https://img/frieren-bg.jpg');
  assert.equal(resume[1].work.id, 'work-anime-solo-leveling');
  assert.equal(resume[1].episodeNumber, 3);
});
