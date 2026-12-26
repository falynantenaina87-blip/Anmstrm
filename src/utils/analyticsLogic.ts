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
  identifiedCount: number;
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
  const identifiedUsers = users.filter(user => user.visitorId.trim().length > 0);
  let active = 0;
  let webCount = 0;
  let androidCount = 0;

  for (const user of identifiedUsers) {
    if (nowMs - user.lastActiveAt <= activeWindowMs) {
      active++;
    }
    if (user.platform === 'android') {
      androidCount++;
    } else {
      webCount++;
    }
  }

  const total = identifiedUsers.length;
  const inactive = Math.max(0, total - active);
  const retentionRate = total > 0 ? Math.round((active / total) * 100) : 0;

  return {
    total,
    identifiedCount: total,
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

export type LeaderboardPeriod = '7d' | '30d' | 'all';

export interface UserLeaderboardEntry {
  rank: number;
  user: AnalyticsUserRecord;
  score: number;
}

const LEADERBOARD_WINDOW_MS: Record<Exclude<LeaderboardPeriod, 'all'>, number> = {
  '7d': 7 * 24 * 60 * 60 * 1000,
  '30d': 30 * 24 * 60 * 60 * 1000
};

export function computeUserActivityScore(
  user: Pick<AnalyticsUserRecord, 'watchedCount' | 'downloadedCount' | 'activeDaysCount'>
): number {
  const watched = Number.isFinite(user.watchedCount) ? Math.max(0, user.watchedCount) : 0;
  const downloaded = Number.isFinite(user.downloadedCount) ? Math.max(0, user.downloadedCount) : 0;
  const activeDays = Number.isFinite(user.activeDaysCount) ? Math.max(0, user.activeDaysCount) : 0;
  return watched * 1 + downloaded * 2 + activeDays * 3;
}

export function buildUserLeaderboard(
  users: AnalyticsUserRecord[],
  period: LeaderboardPeriod = '30d',
  nowMs: number = Date.now(),
  limit = 10
): UserLeaderboardEntry[] {
  const safeLimit = Math.max(1, Math.min(50, Math.floor(limit)));
  const maxAgeMs = period === 'all' ? null : LEADERBOARD_WINDOW_MS[period];

  const eligible = users.filter(user => {
    if (!user.visitorId || user.visitorId.trim().length === 0) return false;
    if (maxAgeMs === null) return true;
    if (!Number.isFinite(user.lastActiveAt) || user.lastActiveAt <= 0) return false;
    return nowMs - user.lastActiveAt <= maxAgeMs;
  });

  return eligible
    .map(user => ({
      user,
      score: computeUserActivityScore(user)
    }))
    .sort((a, b) => {
      const scoreDiff = b.score - a.score;
      if (scoreDiff !== 0) return scoreDiff;
      const watchDiff = b.user.watchedCount - a.user.watchedCount;
      if (watchDiff !== 0) return watchDiff;
      const dlDiff = b.user.downloadedCount - a.user.downloadedCount;
      if (dlDiff !== 0) return dlDiff;
      const daysDiff = b.user.activeDaysCount - a.user.activeDaysCount;
      if (daysDiff !== 0) return daysDiff;
      const recencyDiff = b.user.lastActiveAt - a.user.lastActiveAt;
      if (recencyDiff !== 0) return recencyDiff;
      return a.user.visitorLabel.localeCompare(b.user.visitorLabel, 'fr');
    })
    .slice(0, safeLimit)
    .map((entry, idx) => ({
      rank: idx + 1,
      user: entry.user,
      score: entry.score
    }));
}

export interface MonthlyAwardRecord {
  monthKey: string;
  winnerLabel: string;
  winnerShortId: string;
  platform: AnalyticsPlatform;
  winnerScore: number;
  message: string;
  awardedAt: number;
}

const FRENCH_MONTHS = [
  'Janvier',
  'Février',
  'Mars',
  'Avril',
  'Mai',
  'Juin',
  'Juillet',
  'Août',
  'Septembre',
  'Octobre',
  'Novembre',
  'Décembre'
];

export function formatMonthKey(nowMs: number = Date.now()): string {
  const date = new Date(nowMs);
  const year = date.getUTCFullYear();
  const month = String(date.getUTCMonth() + 1).padStart(2, '0');
  return `${year}-${month}`;
}

export function formatMonthLabelFr(monthKey: string): string {
  const match = /^(\d{4})-(\d{2})$/.exec(monthKey);
  if (!match) return monthKey;
  const idx = Number(match[2]) - 1;
  const monthName = FRENCH_MONTHS[idx] || match[2];
  return `${monthName} ${match[1]}`;
}

export function buildMonthlyAwardNotificationId(monthKey: string): string {
  const safeMonth = /^\d{4}-\d{2}$/.test(monthKey) ? monthKey : formatMonthKey();
  return `monthly_award_${safeMonth}`;
}

export function buildDefaultMonthlyAwardMessage(
  winnerLabel: string,
  monthKey: string,
  score: number
): string {
  const safeName = (winnerLabel || 'Utilisateur').trim().slice(0, 50) || 'Utilisateur';
  const monthLabel = formatMonthLabelFr(monthKey).toLowerCase();
  const safeScore = Number.isFinite(score) ? Math.max(0, Math.round(score)) : 0;
  return `Félicitations ${safeName} ! Vous êtes l’utilisateur le plus actif d’Animstream en ${monthLabel} (${safeScore} pts). Merci pour votre fidélité !`;
}

/**
 * Détecte si un échec de `updateDoc()` correspond à un document inexistant :
 * lorsque les règles Firestore limitent `get` à l'admin et lisent `existing()` dans `allow update`,
 * Firestore renvoie `permission-denied` au lieu de `not-found` pour un nouveau document.
 */
export function isFirestoreMissingOrDeniedError(err: unknown): boolean {
  const code = String((err as { code?: unknown } | null)?.code || '').toLowerCase();
  const msg = String((err as { message?: unknown } | null)?.message || '');
  return (
    code === 'not-found' ||
    code === 'permission-denied' ||
    /no document to update/i.test(msg) ||
    /missing or insufficient permissions/i.test(msg)
  );
}

export interface VersionBreakdownEntry {
  version: string;
  count: number;
  percent: number;
  androidCount: number;
  webCount: number;
}

export function computeVersionBreakdown(users: AnalyticsUserRecord[]): VersionBreakdownEntry[] {
  const map = new Map<string, { count: number; androidCount: number; webCount: number }>();
  let total = 0;
  for (const user of users) {
    if (!user.visitorId || user.visitorId.trim().length === 0) continue;
    const version = (user.appVersion || '').trim() || 'inconnue';
    const cur = map.get(version) || { count: 0, androidCount: 0, webCount: 0 };
    cur.count += 1;
    if (user.platform === 'android') cur.androidCount += 1;
    else cur.webCount += 1;
    map.set(version, cur);
    total += 1;
  }
  return Array.from(map.entries())
    .map(([version, stats]) => ({
      version,
      count: stats.count,
      percent: total > 0 ? Math.round((stats.count / total) * 100) : 0,
      androidCount: stats.androidCount,
      webCount: stats.webCount
    }))
    .sort((a, b) => b.count - a.count || b.version.localeCompare(a.version, 'fr'));
}

export interface ActivationMetrics {
  returningUsers: number;
  returningRate: number;
  activatedUsers: number;
  activationRate: number;
  avgWatchedPerUser: number;
  avgDownloadedPerUser: number;
}

export function computeActivationMetrics(users: AnalyticsUserRecord[]): ActivationMetrics {
  const identified = users.filter(u => u.visitorId && u.visitorId.trim().length > 0);
  const total = identified.length;
  if (total === 0) {
    return {
      returningUsers: 0,
      returningRate: 0,
      activatedUsers: 0,
      activationRate: 0,
      avgWatchedPerUser: 0,
      avgDownloadedPerUser: 0
    };
  }
  let returningUsers = 0;
  let activatedUsers = 0;
  let totalWatched = 0;
  let totalDownloaded = 0;
  for (const u of identified) {
    if (u.activeDaysCount >= 2) returningUsers += 1;
    if (u.watchedCount > 0 || u.downloadedCount > 0) activatedUsers += 1;
    totalWatched += Math.max(0, u.watchedCount);
    totalDownloaded += Math.max(0, u.downloadedCount);
  }
  return {
    returningUsers,
    returningRate: Math.round((returningUsers / total) * 100),
    activatedUsers,
    activationRate: Math.round((activatedUsers / total) * 100),
    avgWatchedPerUser: Math.round((totalWatched / total) * 10) / 10,
    avgDownloadedPerUser: Math.round((totalDownloaded / total) * 10) / 10
  };
}

export interface PeriodComparison {
  currentWatched: number;
  previousWatched: number;
  watchedDeltaPct: number | null;
  currentDownloaded: number;
  previousDownloaded: number;
  downloadedDeltaPct: number | null;
  currentActiveSum: number;
  previousActiveSum: number;
  activeDeltaPct: number | null;
}

function computeDeltaPct(current: number, previous: number): number | null {
  if (previous <= 0) return current > 0 ? 100 : null;
  return Math.round(((current - previous) / previous) * 100);
}

export function computePeriodComparison(
  dailyDocs: AnalyticsDailyRecord[],
  days: number,
  nowMs: number = Date.now()
): PeriodComparison {
  const safeDays = Math.max(1, Math.min(30, Math.floor(days)));
  const dayMs = 24 * 60 * 60 * 1000;
  const byDay = new Map<string, AnalyticsDailyRecord>();
  for (const d of dailyDocs) byDay.set(d.dayKey, d);

  let currentWatched = 0;
  let currentDownloaded = 0;
  let currentActiveSum = 0;
  let previousWatched = 0;
  let previousDownloaded = 0;
  let previousActiveSum = 0;

  for (let i = 0; i < safeDays; i++) {
    const cur = byDay.get(formatDayKey(nowMs - i * dayMs));
    if (cur) {
      currentWatched += Math.max(0, cur.watchedEpisodes);
      currentDownloaded += Math.max(0, cur.downloadedEpisodes);
      currentActiveSum += Math.max(0, cur.activeUsers);
    }
    const prev = byDay.get(formatDayKey(nowMs - (i + safeDays) * dayMs));
    if (prev) {
      previousWatched += Math.max(0, prev.watchedEpisodes);
      previousDownloaded += Math.max(0, prev.downloadedEpisodes);
      previousActiveSum += Math.max(0, prev.activeUsers);
    }
  }

  return {
    currentWatched,
    previousWatched,
    watchedDeltaPct: computeDeltaPct(currentWatched, previousWatched),
    currentDownloaded,
    previousDownloaded,
    downloadedDeltaPct: computeDeltaPct(currentDownloaded, previousDownloaded),
    currentActiveSum,
    previousActiveSum,
    activeDeltaPct: computeDeltaPct(currentActiveSum, previousActiveSum)
  };
}

export interface WeekdayActivityEntry {
  weekdayIndex: number; // 0 = Lun .. 6 = Dim
  label: string;
  activeUsers: number;
  interactions: number;
}

const WEEKDAY_LABELS = ['Lun', 'Mar', 'Mer', 'Jeu', 'Ven', 'Sam', 'Dim'];

export function computeWeekdayActivity(dailyDocs: AnalyticsDailyRecord[]): WeekdayActivityEntry[] {
  const buckets = WEEKDAY_LABELS.map((label, weekdayIndex) => ({
    weekdayIndex,
    label,
    activeUsers: 0,
    interactions: 0
  }));

  for (const doc of dailyDocs) {
    const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(doc.dayKey);
    if (!match) continue;
    const utcDay = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]))).getUTCDay();
    const mondayIdx = (utcDay + 6) % 7;
    buckets[mondayIdx].activeUsers += Math.max(0, doc.activeUsers);
    buckets[mondayIdx].interactions +=
      Math.max(0, doc.watchedEpisodes) + Math.max(0, doc.downloadedEpisodes);
  }

  return buckets;
}

export interface ReportedWorkSummary {
  workId: string;
  workTitle: string;
  totalCount: number;
  openCount: number;
  topReason: string;
}

export function buildTopReportedWorks(
  reports: Array<{ workId: string; workTitle: string; reason: string; status: string }>,
  limit = 6
): ReportedWorkSummary[] {
  const map = new Map<
    string,
    { workTitle: string; totalCount: number; openCount: number; reasons: Map<string, number> }
  >();
  for (const r of reports) {
    const key = r.workId || r.workTitle;
    if (!key) continue;
    const cur = map.get(key) || {
      workTitle: r.workTitle || r.workId,
      totalCount: 0,
      openCount: 0,
      reasons: new Map<string, number>()
    };
    cur.totalCount += 1;
    if (r.status === 'open') cur.openCount += 1;
    cur.reasons.set(r.reason, (cur.reasons.get(r.reason) || 0) + 1);
    map.set(key, cur);
  }
  return Array.from(map.entries())
    .map(([workId, data]) => {
      let topReason = 'autre';
      let topReasonCount = -1;
      for (const [reason, count] of data.reasons.entries()) {
        if (count > topReasonCount) {
          topReason = reason;
          topReasonCount = count;
        }
      }
      return {
        workId,
        workTitle: data.workTitle,
        totalCount: data.totalCount,
        openCount: data.openCount,
        topReason
      };
    })
    .sort((a, b) => b.openCount - a.openCount || b.totalCount - a.totalCount)
    .slice(0, Math.max(1, limit));
}

export type PlatformFilter = 'all' | 'android' | 'web';

export function filterUsersByPlatform(
  users: AnalyticsUserRecord[],
  filter: PlatformFilter
): AnalyticsUserRecord[] {
  if (filter === 'all') return users;
  if (filter === 'android') return users.filter(u => u.platform === 'android');
  return users.filter(u => u.platform !== 'android');
}

export function shouldSkipWebAnalyticsHost(hostname: string): boolean {
  const host = (hostname || '').trim().toLowerCase();
  if (!host) return false;
  if (
    host === 'localhost' ||
    host === '127.0.0.1' ||
    host === '0.0.0.0' ||
    host === '::1' ||
    host === '[::1]'
  ) {
    return true;
  }
  // Skip AI Studio dev preview reloads so test opens don't inflate user counts.
  if (host.startsWith('ais-dev-') && host.endsWith('.run.app')) {
    return true;
  }
  return false;
}
