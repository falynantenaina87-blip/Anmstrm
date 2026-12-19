import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  ACTIVE_WINDOW_MS,
  AnalyticsDailyRecord,
  AnalyticsUserRecord,
  AnalyticsWorkRecord,
  AppRatingRecord,
  buildDailySeries,
  buildTopWorks,
  computeDaysUntilRatingPrompt,
  computeRatingPublishDelta,
  computeRatingSummary,
  computeUserActivitySplit,
  DEFAULT_PUBLISHED_RATING,
  formatDayKey,
  formatShortDayLabel,
  shouldShowRatingPrompt,
  THREE_DAYS_MS
} from './analyticsLogic';

const BASE_NOW = Date.UTC(2026, 11, 19, 12, 0, 0);

describe('analyticsLogic', () => {
  it('formats day keys and short French labels', () => {
    assert.equal(formatDayKey(BASE_NOW), '2026-12-19');
    assert.equal(formatShortDayLabel('2026-12-05'), '5 déc');
    assert.equal(formatShortDayLabel('2026-01-14'), '14 jan');
  });

  it('gates the 3-day rating prompt accurately', () => {
    assert.equal(shouldShowRatingPrompt(BASE_NOW - THREE_DAYS_MS + 1000, 0, false, BASE_NOW), false);
    assert.equal(shouldShowRatingPrompt(BASE_NOW - THREE_DAYS_MS, 0, false, BASE_NOW), true);
    assert.equal(shouldShowRatingPrompt(BASE_NOW - THREE_DAYS_MS - 1000, 0, true, BASE_NOW), false);
    assert.equal(
      shouldShowRatingPrompt(BASE_NOW - THREE_DAYS_MS - 1000, BASE_NOW + 60_000, false, BASE_NOW),
      false
    );
    assert.equal(
      shouldShowRatingPrompt(BASE_NOW - THREE_DAYS_MS - 1000, BASE_NOW - 1000, false, BASE_NOW),
      true
    );
    assert.equal(computeDaysUntilRatingPrompt(BASE_NOW - 1000, BASE_NOW), 3);
    assert.equal(computeDaysUntilRatingPrompt(BASE_NOW - THREE_DAYS_MS, BASE_NOW), 0);
  });

  it('computes active vs inactive users and platform split', () => {
    const users: AnalyticsUserRecord[] = [
      {
        visitorId: 'vis_1111111111111111',
        visitorLabel: 'Visiteur #1111',
        platform: 'android',
        appVersion: '1.4.7',
        firstSeenAt: BASE_NOW - 10 * 86400_000,
        lastActiveAt: BASE_NOW - 86400_000,
        lastDayKey: '2026-12-18',
        activeDaysCount: 5,
        watchedCount: 12,
        downloadedCount: 4
      },
      {
        visitorId: 'vis_2222222222222222',
        visitorLabel: 'Visiteur #2222',
        platform: 'web',
        appVersion: '1.4.6',
        firstSeenAt: BASE_NOW - 20 * 86400_000,
        lastActiveAt: BASE_NOW - ACTIVE_WINDOW_MS,
        lastDayKey: '2026-12-12',
        activeDaysCount: 2,
        watchedCount: 3,
        downloadedCount: 0
      },
      {
        visitorId: 'vis_3333333333333333',
        visitorLabel: 'Visiteur #3333',
        platform: 'android',
        appVersion: '1.4.7',
        firstSeenAt: BASE_NOW - 30 * 86400_000,
        lastActiveAt: BASE_NOW - ACTIVE_WINDOW_MS - 1000,
        lastDayKey: '2026-12-11',
        activeDaysCount: 1,
        watchedCount: 1,
        downloadedCount: 1
      }
    ];

    const split = computeUserActivitySplit(users, BASE_NOW);
    assert.deepEqual(split, {
      total: 3,
      active: 2,
      inactive: 1,
      webCount: 1,
      androidCount: 2,
      retentionRate: 67
    });
  });

  it('fills missing days with zeros in daily curves', () => {
    const docs: AnalyticsDailyRecord[] = [
      {
        dayKey: '2026-12-19',
        activeUsers: 12,
        newUsers: 3,
        watchedEpisodes: 40,
        downloadedEpisodes: 18,
        updatedAt: BASE_NOW
      },
      {
        dayKey: '2026-12-16',
        activeUsers: 7,
        newUsers: 1,
        watchedEpisodes: 21,
        downloadedEpisodes: 9,
        updatedAt: BASE_NOW
      }
    ];

    const series = buildDailySeries(docs, 7, BASE_NOW);
    assert.equal(series.length, 7);
    assert.equal(series[0].dayKey, '2026-12-13');
    assert.equal(series[0].activeUsers, 0);
    assert.equal(series[3].dayKey, '2026-12-16');
    assert.equal(series[3].downloadedEpisodes, 9);
    assert.equal(series[6].dayKey, '2026-12-19');
    assert.equal(series[6].watchedEpisodes, 40);
  });

  it('computes rating summary and publish delta snapshot accurately', () => {
    const ratings: AppRatingRecord[] = [
      { visitorId: 'vis_a', visitorLabel: 'A', stars: 5, comment: 'Top', platform: 'android', appVersion: '1.4.7', createdAt: BASE_NOW },
      { visitorId: 'vis_b', visitorLabel: 'B', stars: 4, comment: 'Bien', platform: 'web', appVersion: '1.4.6', createdAt: BASE_NOW },
      { visitorId: 'vis_c', visitorLabel: 'C', stars: 5, comment: '', platform: 'android', appVersion: '1.4.7', createdAt: BASE_NOW },
      { visitorId: 'vis_d', visitorLabel: 'D', stars: 2, comment: 'Bug', platform: 'web', appVersion: '1.4.6', createdAt: BASE_NOW }
    ];

    const summary = computeRatingSummary(ratings);
    assert.equal(summary.totalRatings, 4);
    assert.equal(summary.averageRating, 4);
    assert.deepEqual(summary.starCounts, [0, 1, 0, 1, 2]);
    assert.equal(summary.satisfactionRate, 75);

    const deltaNew = computeRatingPublishDelta(summary, DEFAULT_PUBLISHED_RATING);
    assert.equal(deltaNew.hasUnpublishedChanges, true);
    assert.equal(deltaNew.countDiff, 4);

    const syncedPublished = {
      enabled: true,
      averageRating: 4,
      totalRatings: 4,
      starCounts: [0, 1, 0, 1, 2] as [number, number, number, number, number],
      message: 'Merci !',
      publishedAt: BASE_NOW,
      updatedAt: BASE_NOW
    };
    assert.equal(computeRatingPublishDelta(summary, syncedPublished).hasUnpublishedChanges, false);

    const shiftedPublished = { ...syncedPublished, totalRatings: 3, averageRating: 4.67 };
    const deltaShifted = computeRatingPublishDelta(summary, shiftedPublished);
    assert.equal(deltaShifted.hasUnpublishedChanges, true);
    assert.equal(deltaShifted.countDiff, 1);
  });

  it('sorts top works by requested metric descending and filters zeros', () => {
    const works: AnalyticsWorkRecord[] = [
      { workId: 'w1', workTitle: 'Solo Leveling', posterUrl: '', watchCount: 25, downloadCount: 40, updatedAt: BASE_NOW },
      { workId: 'w2', workTitle: 'Frieren', posterUrl: '', watchCount: 55, downloadCount: 15, updatedAt: BASE_NOW },
      { workId: 'w3', workTitle: 'One Piece', posterUrl: '', watchCount: 0, downloadCount: 60, updatedAt: BASE_NOW }
    ];

    assert.deepEqual(
      buildTopWorks(works, 'watchCount', 5).map(w => w.workId),
      ['w2', 'w1']
    );
    assert.deepEqual(
      buildTopWorks(works, 'downloadCount', 5).map(w => w.workId),
      ['w3', 'w1', 'w2']
    );
  });
});
