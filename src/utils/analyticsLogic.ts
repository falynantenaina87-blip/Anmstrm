export const THREE_DAYS_MS = 3 * 24 * 60 * 60 * 1000;
export const ACTIVE_WINDOW_MS = 7 * 24 * 60 * 60 * 1000;
export const RATING_SNOOZE_MS = 48 * 60 * 60 * 1000;

export type AnalyticsPlatform = 'web' | 'android';

export interface AnalyticsUserRecord {
  visitorId: string;
  visitorLabel: string;
  platform: AnalyticsPlatform;
  appVersion: string;
  firstSeenAt: number;
  lastActiveAt: number;
  lastDayKey: string;
  activeDaysCount: number;
  watchedCount: number;
  downloadedCount: number;
}

export interface AnalyticsDailyRecord {
  dayKey: string;
  activeUsers: number;
  newUsers: number;
  watchedEpisodes: number;
  downloadedEpisodes: number;
  updatedAt: number;
}

export interface AnalyticsWorkRecord {
  workId: string;
  workTitle: string;
  posterUrl: string;
  watchCount: number;
  downloadCount: number;
  updatedAt: number;
}

export interface AppRatingRecord {
  visitorId: string;
  visitorLabel: string;
  stars: number;
  comment: string;
  platform: AnalyticsPlatform;
  appVersion: string;
  createdAt: number;
}

export interface PublishedRatingConfig {
  enabled: boolean;
  averageRating: number;
  totalRatings: number;
  starCounts: [number, number, number, number, number];
  message: string;
  publishedAt: number;
  updatedAt: number;
}

export const DEFAULT_PUBLISHED_RATING: PublishedRatingConfig = {
  enabled: false,
  averageRating: 0,
  totalRatings: 0,
  starCounts: [0, 0, 0, 0, 0],
  message: '',
  publishedAt: 0,
  updatedAt: 0
};

export interface DailySeriesPoint {
  dayKey: string;
  label: string;
  activeUsers: number;
  newUsers: number;
  watchedEpisodes: number;
  downloadedEpisodes: number;
}

export interface UserActivitySplit {
  total: number;
  active: number;
  inactive: number;
  webCount: number;
  androidCount: number;
  retentionRate: number;
}

export interface RatingSummary {
  averageRating: number;
  totalRatings: number;
  starCounts: [number, number, number, number, number];
  satisfactionRate: number;
}

export interface RatingPublishDelta {
  hasUnpublishedChanges: boolean;
  ratingDiff: number;
  countDiff: number;
}

export function formatDayKey(nowMs: number = Date.now()): string {
  const date = new Date(nowMs);
  const year = date.getUTCFullYear();
  const month = String(date.getUTCMonth() + 1).padStart(2, '0');
  const day = String(date.getUTCDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export function formatShortDayLabel(dayKey: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dayKey);
  if (!match) return dayKey;
  const monthIdx = Number(match[2]) - 1;
  const months = ['jan', 'fév', 'mar', 'avr', 'mai', 'jun', 'jul', 'aoû', 'sep', 'oct', 'nov', 'déc'];
  const monthLabel = months[monthIdx] || match[2];
  return `${Number(match[3])} ${monthLabel}`;
}

export function shouldShowRatingPrompt(
  firstSeenAtMs: number,
  snoozedUntilMs: number,
  submitted: boolean,
  nowMs: number = Date.now()
): boolean {
  if (submitted) return false;
  if (!Number.isFinite(firstSeenAtMs) || firstSeenAtMs <= 0) return false;
  if (nowMs - firstSeenAtMs < THREE_DAYS_MS) return false;
  if (Number.isFinite(snoozedUntilMs) && snoozedUntilMs > nowMs) return false;
  return true;
}

export function computeUserActivitySplit(
  users: AnalyticsUserRecord[],
  nowMs: number = Date.now(),
  activeWindowMs: number = ACTIVE_WINDOW_MS
): UserActivitySplit {
  let active = 0;
  let webCount = 0;
  let androidCount = 0;

  for (const user of users) {
    if (nowMs - user.lastActiveAt <= activeWindowMs) {
      active++;
    }
    if (user.platform === 'android') {
      androidCount++;
    } else {
      webCount++;
    }
  }

  const total = users.length;
  const inactive = Math.max(0, total - active);
  const retentionRate = total > 0 ? Math.round((active / total) * 100) : 0;

  return {
    total,
    active,
    inactive,
    webCount,
    androidCount,
    retentionRate
  };
}

export function buildDailySeries(
  dailyDocs: AnalyticsDailyRecord[],
  days: number,
  nowMs: number = Date.now()
): DailySeriesPoint[] {
  const safeDays = Math.max(1, Math.min(90, Math.floor(days)));
  const byDay = new Map<string, AnalyticsDailyRecord>();
  for (const doc of dailyDocs) {
    byDay.set(doc.dayKey, doc);
  }

  const dayMs = 24 * 60 * 60 * 1000;
  const series: DailySeriesPoint[] = [];
  for (let offset = safeDays - 1; offset >= 0; offset--) {
    const dayKey = formatDayKey(nowMs - offset * dayMs);
    const existing = byDay.get(dayKey);
    series.push({
      dayKey,
      label: formatShortDayLabel(dayKey),
      activeUsers: existing ? Math.max(0, existing.activeUsers) : 0,
      newUsers: existing ? Math.max(0, existing.newUsers) : 0,
      watchedEpisodes: existing ? Math.max(0, existing.watchedEpisodes) : 0,
      downloadedEpisodes: existing ? Math.max(0, existing.downloadedEpisodes) : 0
    });
  }
  return series;
}

export function computeRatingSummary(ratings: AppRatingRecord[]): RatingSummary {
  const starCounts: [number, number, number, number, number] = [0, 0, 0, 0, 0];
  let totalRatings = 0;
  let sum = 0;
  let satisfied = 0;

  for (const r of ratings) {
    const clamped = Math.round(r.stars);
    if (clamped < 1 || clamped > 5) continue;
    starCounts[clamped - 1]++;
    totalRatings++;
    sum += clamped;
    if (clamped >= 4) satisfied++;
  }

  const averageRating = totalRatings > 0 ? Math.round((sum / totalRatings) * 100) / 100 : 0;
  const satisfactionRate = totalRatings > 0 ? Math.round((satisfied / totalRatings) * 100) : 0;

  return {
    averageRating,
    totalRatings,
    starCounts,
    satisfactionRate
  };
}

export function buildTopWorks(
  works: AnalyticsWorkRecord[],
  metric: 'watchCount' | 'downloadCount',
  limit = 8
): AnalyticsWorkRecord[] {
  const safeLimit = Math.max(1, Math.min(25, Math.floor(limit)));
  return [...works]
    .filter(w => w[metric] > 0)
    .sort((a, b) => {
      const diff = b[metric] - a[metric];
      if (diff !== 0) return diff;
      const otherMetric = metric === 'watchCount' ? 'downloadCount' : 'watchCount';
      const otherDiff = b[otherMetric] - a[otherMetric];
      if (otherDiff !== 0) return otherDiff;
      return a.workTitle.localeCompare(b.workTitle, 'fr');
    })
    .slice(0, safeLimit);
}

export function computeRatingPublishDelta(
  live: RatingSummary,
  published: PublishedRatingConfig
): RatingPublishDelta {
  if (!published.enabled && live.totalRatings === 0) {
    return { hasUnpublishedChanges: false, ratingDiff: 0, countDiff: 0 };
  }
  const ratingDiff = Math.round((live.averageRating - published.averageRating) * 100) / 100;
  const countDiff = live.totalRatings - published.totalRatings;
  const hasUnpublishedChanges =
    !published.enabled || Math.abs(ratingDiff) >= 0.01 || countDiff !== 0;

  return {
    hasUnpublishedChanges,
    ratingDiff,
    countDiff
  };
}

export function formatAverageScore(value: number): string {
  if (!Number.isFinite(value) || value <= 0) return '—';
  return value.toFixed(1).replace('.', ',');
}

export function computeDaysUntilRatingPrompt(firstSeenAtMs: number, nowMs: number = Date.now()): number {
  if (!Number.isFinite(firstSeenAtMs) || firstSeenAtMs <= 0) return 3;
  const remainingMs = THREE_DAYS_MS - (nowMs - firstSeenAtMs);
  if (remainingMs <= 0) return 0;
  return Math.ceil(remainingMs / (24 * 60 * 60 * 1000));
}
