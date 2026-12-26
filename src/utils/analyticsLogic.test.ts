import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  ACTIVE_WINDOW_MS,
  AnalyticsDailyRecord,
  AnalyticsUserRecord,
  AnalyticsWorkRecord,
  AppRatingRecord,
  buildDailySeries,
  buildDefaultMonthlyAwardMessage,
  buildMonthlyAwardNotificationId,
  buildTopReportedWorks,
  buildTopWorks,
  buildUserLeaderboard,
  computeActivationMetrics,
  computeDaysUntilRatingPrompt,
  computePeriodComparison,
  computeRatingPublishDelta,
  computeRatingSummary,
  computeUserActivityScore,
  computeUserActivitySplit,
  computeVersionBreakdown,
  computeWeekdayActivity,
  DEFAULT_PUBLISHED_RATING,
  filterUsersByPlatform,
  formatDayKey,
  formatMonthKey,
  formatMonthLabelFr,
  formatShortDayLabel,
  isFirestoreMissingOrDeniedError,
  shouldSkipWebAnalyticsHost,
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
      },
      {
        visitorId: '   ',
        visitorLabel: 'Sans ID',
        platform: 'web',
        appVersion: '1.4.7',
        firstSeenAt: BASE_NOW - 2 * 86400_000,
        lastActiveAt: BASE_NOW,
        lastDayKey: '2026-12-19',
        activeDaysCount: 1,
        watchedCount: 0,
        downloadedCount: 0
      }
    ];

    const split = computeUserActivitySplit(users, BASE_NOW);
    assert.deepEqual(split, {
      total: 3,
      identifiedCount: 3,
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

  it('computes user activity score and builds filtered leaderboards for 7d, 30d, and all-time', () => {
    const day = 24 * 60 * 60 * 1000;
    const users: AnalyticsUserRecord[] = [
      {
        visitorId: 'vis_recent_high',
        visitorLabel: 'Alex',
        platform: 'android',
        appVersion: '1.4.8',
        firstSeenAt: BASE_NOW - 20 * day,
        lastActiveAt: BASE_NOW - 2 * day,
        lastDayKey: '2026-12-17',
        activeDaysCount: 5,
        watchedCount: 10,
        downloadedCount: 4
      },
      {
        visitorId: 'vis_month_top',
        visitorLabel: 'Maya',
        platform: 'web',
        appVersion: '1.4.8',
        firstSeenAt: BASE_NOW - 35 * day,
        lastActiveAt: BASE_NOW - 12 * day,
        lastDayKey: '2026-12-07',
        activeDaysCount: 8,
        watchedCount: 20,
        downloadedCount: 6
      },
      {
        visitorId: 'vis_old_legend',
        visitorLabel: 'Kenji',
        platform: 'android',
        appVersion: '1.2.0',
        firstSeenAt: BASE_NOW - 120 * day,
        lastActiveAt: BASE_NOW - 45 * day,
        lastDayKey: '2026-11-04',
        activeDaysCount: 15,
        watchedCount: 50,
        downloadedCount: 10
      },
      {
        visitorId: 'vis_tie_watch',
        visitorLabel: 'Sora',
        platform: 'web',
        appVersion: '1.4.8',
        firstSeenAt: BASE_NOW - 10 * day,
        lastActiveAt: BASE_NOW - 1 * day,
        lastDayKey: '2026-12-18',
        activeDaysCount: 2,
        watchedCount: 8,
        downloadedCount: 2
      },
      {
        visitorId: 'vis_tie_dl',
        visitorLabel: 'Lina',
        platform: 'android',
        appVersion: '1.4.8',
        firstSeenAt: BASE_NOW - 10 * day,
        lastActiveAt: BASE_NOW - 1 * day,
        lastDayKey: '2026-12-18',
        activeDaysCount: 2,
        watchedCount: 6,
        downloadedCount: 3
      },
      {
        visitorId: '  ',
        visitorLabel: 'Anonyme',
        platform: 'web',
        appVersion: '1.4.8',
        firstSeenAt: BASE_NOW - 1 * day,
        lastActiveAt: BASE_NOW,
        lastDayKey: '2026-12-19',
        activeDaysCount: 99,
        watchedCount: 99,
        downloadedCount: 99
      }
    ];

    assert.equal(computeUserActivityScore(users[0]), 10 + 4 * 2 + 5 * 3); // 33
    assert.equal(computeUserActivityScore({ watchedCount: -2, downloadedCount: -1, activeDaysCount: 2 }), 6);

    const sevenDays = buildUserLeaderboard(users, '7d', BASE_NOW, 10);
    assert.deepEqual(
      sevenDays.map(e => [e.rank, e.user.visitorId, e.score]),
      [
        [1, 'vis_recent_high', 33],
        [2, 'vis_tie_watch', 18],
        [3, 'vis_tie_dl', 18]
      ]
    );

    const thirtyDays = buildUserLeaderboard(users, '30d', BASE_NOW, 10);
    assert.deepEqual(
      thirtyDays.map(e => e.user.visitorId),
      ['vis_month_top', 'vis_recent_high', 'vis_tie_watch', 'vis_tie_dl']
    );

    const allTime = buildUserLeaderboard(users, 'all', BASE_NOW, 2);
    assert.deepEqual(
      allTime.map(e => [e.rank, e.user.visitorId, e.score]),
      [
        [1, 'vis_old_legend', 115],
        [2, 'vis_month_top', 56]
      ]
    );
  });

  it('builds deterministic monthly award IDs, French month labels, and default congratulatory messages', () => {
    assert.equal(formatMonthKey(BASE_NOW), '2026-12');
    assert.equal(formatMonthLabelFr('2026-12'), 'Décembre 2026');
    assert.equal(formatMonthLabelFr('2027-01'), 'Janvier 2027');
    assert.equal(buildMonthlyAwardNotificationId('2026-12'), 'monthly_award_2026-12');
    const msg = buildDefaultMonthlyAwardMessage('Maya', '2026-12', 56);
    assert.ok(msg.includes('Maya'));
    assert.ok(msg.includes('décembre 2026'));
    assert.ok(msg.includes('56 pts'));
    assert.ok(msg.length <= 500);
  });

  it('detects missing-document and permission-denied errors on blind update() calls', () => {
    assert.equal(isFirestoreMissingOrDeniedError({ code: 'not-found' }), true);
    assert.equal(isFirestoreMissingOrDeniedError({ code: 'permission-denied' }), true);
    assert.equal(isFirestoreMissingOrDeniedError({ message: 'No document to update: projects/x' }), true);
    assert.equal(isFirestoreMissingOrDeniedError({ message: 'Missing or insufficient permissions.' }), true);
    assert.equal(isFirestoreMissingOrDeniedError({ code: 'unavailable', message: 'offline' }), false);
    assert.equal(isFirestoreMissingOrDeniedError(null), false);
  });

  it('computes version breakdown, activation metrics, period comparison, weekday activity, and top reported works', () => {
    const sampleUsers = [
      { visitorId: 'vis_1', visitorLabel: 'A', platform: 'android' as const, appVersion: '1.4.8', firstSeenAt: BASE_NOW, lastActiveAt: BASE_NOW, lastDayKey: '2026-12-22', activeDaysCount: 3, watchedCount: 4, downloadedCount: 2 },
      { visitorId: 'vis_2', visitorLabel: 'B', platform: 'android' as const, appVersion: '1.4.8', firstSeenAt: BASE_NOW, lastActiveAt: BASE_NOW, lastDayKey: '2026-12-22', activeDaysCount: 1, watchedCount: 0, downloadedCount: 0 },
      { visitorId: 'vis_3', visitorLabel: 'C', platform: 'web' as const, appVersion: '1.4.6', firstSeenAt: BASE_NOW, lastActiveAt: BASE_NOW, lastDayKey: '2026-12-22', activeDaysCount: 2, watchedCount: 2, downloadedCount: 0 }
    ];
    const versions = computeVersionBreakdown(sampleUsers);
    assert.equal(versions[0].version, '1.4.8');
    assert.equal(versions[0].count, 2);
    assert.equal(versions[0].percent, 67);

    const activation = computeActivationMetrics(sampleUsers);
    assert.equal(activation.returningUsers, 2);
    assert.equal(activation.activatedUsers, 2);
    assert.equal(activation.avgWatchedPerUser, 2);

    const dailyDocs = [
      { dayKey: '2026-12-19', activeUsers: 5, newUsers: 2, watchedEpisodes: 10, downloadedEpisodes: 4, updatedAt: BASE_NOW },
      { dayKey: '2026-12-12', activeUsers: 2, newUsers: 1, watchedEpisodes: 5, downloadedEpisodes: 2, updatedAt: BASE_NOW }
    ];
    const cmp = computePeriodComparison(dailyDocs, 7, BASE_NOW);
    assert.equal(cmp.currentWatched, 10);
    assert.equal(cmp.previousWatched, 5);
    assert.equal(cmp.watchedDeltaPct, 100);

    const weekdays = computeWeekdayActivity(dailyDocs);
    assert.equal(weekdays.length, 7);
    assert.ok(weekdays.reduce((acc, w) => acc + w.interactions, 0) === 21);

    const topReported = buildTopReportedWorks([
      { workId: 'w1', workTitle: 'Bleach', reason: 'lecture', status: 'open' },
      { workId: 'w1', workTitle: 'Bleach', reason: 'lecture', status: 'resolved' },
      { workId: 'w2', workTitle: 'Naruto', reason: 'langue', status: 'open' }
    ]);
    assert.equal(topReported[0].workTitle, 'Bleach');
    assert.equal(topReported[0].totalCount, 2);
    assert.equal(topReported[0].topReason, 'lecture');
  });

  it('skips dev preview web hosts and filters users by platform', () => {
    assert.equal(shouldSkipWebAnalyticsHost('localhost'), true);
    assert.equal(shouldSkipWebAnalyticsHost('127.0.0.1'), true);
    assert.equal(shouldSkipWebAnalyticsHost('ais-dev-abc123.europe-west3.run.app'), true);
    assert.equal(shouldSkipWebAnalyticsHost('ais-pre-abc123.europe-west3.run.app'), false);
    assert.equal(shouldSkipWebAnalyticsHost('animstream.example.com'), false);

    const sample: AnalyticsUserRecord[] = [
      { visitorId: 'vis_a', visitorLabel: 'A', platform: 'android', appVersion: '1.4.8', firstSeenAt: BASE_NOW, lastActiveAt: BASE_NOW, lastDayKey: '2026-12-26', activeDaysCount: 2, watchedCount: 1, downloadedCount: 0 },
      { visitorId: 'vis_w', visitorLabel: 'W', platform: 'web', appVersion: '1.4.8', firstSeenAt: BASE_NOW, lastActiveAt: BASE_NOW, lastDayKey: '2026-12-26', activeDaysCount: 1, watchedCount: 0, downloadedCount: 0 }
    ];
    assert.equal(filterUsersByPlatform(sample, 'all').length, 2);
    assert.deepEqual(filterUsersByPlatform(sample, 'android').map(u => u.visitorId), ['vis_a']);
    assert.deepEqual(filterUsersByPlatform(sample, 'web').map(u => u.visitorId), ['vis_w']);
  });
});
