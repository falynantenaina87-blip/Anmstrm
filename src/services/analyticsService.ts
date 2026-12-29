import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  increment,
  limit,
  orderBy,
  query,
  serverTimestamp,
  setDoc,
  Timestamp,
  updateDoc,
  writeBatch
} from 'firebase/firestore';
import { db, handleFirestoreError, OperationType } from '../firebase';
import { getVisitorIdentity } from '../utils/visitorIdentity';
import {
  AnalyticsDailyRecord,
  AnalyticsPlatform,
  AnalyticsUserRecord,
  AnalyticsWorkRecord,
  AppRatingRecord,
  buildMonthlyAwardNotificationId,
  DEFAULT_PUBLISHED_RATING,
  formatDayKey,
  formatMonthLabelFr,
  isFirestoreMissingOrDeniedError,
  MonthlyAwardRecord,
  PublishedRatingConfig,
  RATING_SNOOZE_MS,
  RatingSummary,
  shouldSkipWebAnalyticsHost,
  UserLeaderboardEntry
} from '../utils/analyticsLogic';
import { sanitizeId } from './communityService';
import {
  AnalyticsServerRecord,
  fetchAnalyticsServersForAdmin
} from './remoteControlService';

const FIRST_SEEN_KEY = 'animstream_first_seen_at';
const LAST_HEARTBEAT_DAY_KEY = 'animstream_last_heartbeat_day';
const RATING_SUBMITTED_KEY = 'animstream_rating_submitted';
const RATING_SNOOZED_UNTIL_KEY = 'animstream_rating_snoozed_until';
const TRACKED_DOWNLOADS_KEY = 'animstream_tracked_downloads_v1';

const sessionWatchedEpisodes = new Set<string>();
let analyticsWriteChain: Promise<void> = Promise.resolve();

function enqueueAnalyticsWrite<T>(task: () => Promise<T>): Promise<T> {
  const next = analyticsWriteChain.then(task, task);
  analyticsWriteChain = next.then(
    () => undefined,
    () => undefined
  );
  return next;
}

function toMillis(value: unknown): number {
  if (value instanceof Timestamp) return value.toMillis();
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  return 0;
}

function getAppVersion(): string {
  try {
    return typeof __APP_VERSION__ === 'string' && __APP_VERSION__.trim()
      ? __APP_VERSION__.trim().slice(0, 30)
      : '1.4.6';
  } catch {
    return '1.4.6';
  }
}

function cleanSingleLine(raw: string, maxLen: number): string {
  return raw.replace(/\r/g, ' ').replace(/\n/g, ' ').trim().slice(0, maxLen);
}

function cleanHttpsUrl(raw?: string): string {
  const cleaned = (raw || '').replace(/\r/g, '').replace(/\n/g, '').trim().slice(0, 500);
  return cleaned.startsWith('https://') ? cleaned : '';
}

function isMissingOrDeniedError(err: unknown): boolean {
  return isFirestoreMissingOrDeniedError(err);
}

export interface LocalRatingPromptState {
  firstSeenAt: number;
  snoozedUntil: number;
  submitted: boolean;
}

export function ensureLocalFirstSeenAt(nowMs: number = Date.now()): LocalRatingPromptState {
  try {
    const rawFirst = Number(localStorage.getItem(FIRST_SEEN_KEY) || 0);
    const firstSeenAt = Number.isFinite(rawFirst) && rawFirst > 0 ? rawFirst : nowMs;
    if (!(Number.isFinite(rawFirst) && rawFirst > 0)) {
      localStorage.setItem(FIRST_SEEN_KEY, String(firstSeenAt));
    }
    const rawSnooze = Number(localStorage.getItem(RATING_SNOOZED_UNTIL_KEY) || 0);
    const snoozedUntil = Number.isFinite(rawSnooze) && rawSnooze > 0 ? rawSnooze : 0;
    const submitted = localStorage.getItem(RATING_SUBMITTED_KEY) === '1';
    return { firstSeenAt, snoozedUntil, submitted };
  } catch {
    return { firstSeenAt: nowMs, snoozedUntil: 0, submitted: false };
  }
}

export function snoozeLocalRatingPrompt(nowMs: number = Date.now()): number {
  const until = nowMs + RATING_SNOOZE_MS;
  try {
    localStorage.setItem(RATING_SNOOZED_UNTIL_KEY, String(until));
  } catch {
    // Ignorer
  }
  return until;
}

export function markLocalRatingSubmitted(): void {
  try {
    localStorage.setItem(RATING_SUBMITTED_KEY, '1');
  } catch {
    // Ignorer
  }
}

async function upsertUserStatsDelta(
  platform: AnalyticsPlatform,
  dayKey: string,
  deltas: { activeDay?: boolean; watch?: boolean; download?: boolean }
): Promise<boolean> {
  const { visitorId, visitorLabel } = getVisitorIdentity();
  const appVersion = getAppVersion();
  const ref = doc(db, 'analytics_users', visitorId);

  const updatePayload: Record<string, unknown> = {
    visitorLabel: cleanSingleLine(visitorLabel, 40) || 'Visiteur',
    platform,
    appVersion,
    lastActiveAt: serverTimestamp(),
    lastDayKey: dayKey
  };
  if (deltas.activeDay) updatePayload.activeDaysCount = increment(1);
  if (deltas.watch) updatePayload.watchedCount = increment(1);
  if (deltas.download) updatePayload.downloadedCount = increment(1);

  try {
    await updateDoc(ref, updatePayload);
    return false;
  } catch (err) {
    if (!isMissingOrDeniedError(err)) {
      throw err;
    }
    await setDoc(ref, {
      visitorId,
      visitorLabel: cleanSingleLine(visitorLabel, 40) || 'Visiteur',
      platform,
      appVersion,
      firstSeenAt: serverTimestamp(),
      lastActiveAt: serverTimestamp(),
      lastDayKey: dayKey,
      activeDaysCount: 1,
      watchedCount: deltas.watch ? 1 : 0,
      downloadedCount: deltas.download ? 1 : 0
    });
    return true;
  }
}

async function upsertDailyDelta(
  dayKey: string,
  deltas: { activeUsers?: boolean; newUsers?: boolean; watched?: boolean; downloaded?: boolean }
): Promise<void> {
  const ref = doc(db, 'analytics_daily', dayKey);
  const updatePayload: Record<string, unknown> = {
    updatedAt: serverTimestamp()
  };
  if (deltas.activeUsers) updatePayload.activeUsers = increment(1);
  if (deltas.newUsers) updatePayload.newUsers = increment(1);
  if (deltas.watched) updatePayload.watchedEpisodes = increment(1);
  if (deltas.downloaded) updatePayload.downloadedEpisodes = increment(1);

  try {
    await updateDoc(ref, updatePayload);
  } catch (err) {
    if (!isMissingOrDeniedError(err)) throw err;
    await setDoc(ref, {
      dayKey,
      activeUsers: deltas.activeUsers ? 1 : 0,
      newUsers: deltas.newUsers ? 1 : 0,
      watchedEpisodes: deltas.watched ? 1 : 0,
      downloadedEpisodes: deltas.downloaded ? 1 : 0,
      updatedAt: serverTimestamp()
    });
  }
}

async function upsertWorkDelta(
  rawWorkId: string,
  rawWorkTitle: string,
  posterUrl: string | undefined,
  deltas: { watch?: boolean; download?: boolean }
): Promise<void> {
  const workId = sanitizeId(rawWorkId, 128);
  if (!workId) return;
  const workTitle = cleanSingleLine(rawWorkTitle, 180) || workId;
  const safePoster = cleanHttpsUrl(posterUrl);
  const ref = doc(db, 'analytics_works', workId);

  const updatePayload: Record<string, unknown> = {
    workTitle,
    updatedAt: serverTimestamp()
  };
  if (safePoster) updatePayload.posterUrl = safePoster;
  if (deltas.watch) updatePayload.watchCount = increment(1);
  if (deltas.download) updatePayload.downloadCount = increment(1);

  try {
    await updateDoc(ref, updatePayload);
  } catch (err) {
    if (!isMissingOrDeniedError(err)) throw err;
    await setDoc(ref, {
      workId,
      workTitle,
      posterUrl: safePoster,
      watchCount: deltas.watch ? 1 : 0,
      downloadCount: deltas.download ? 1 : 0,
      updatedAt: serverTimestamp()
    });
  }
}

function isSkippedWebAnalyticsContext(): boolean {
  if (typeof window === 'undefined') return false;
  return shouldSkipWebAnalyticsHost(window.location.hostname);
}

export async function recordVisitorHeartbeat(platform: AnalyticsPlatform = 'web'): Promise<void> {
  if (platform === 'web' && isSkippedWebAnalyticsContext()) return;
  const dayKey = formatDayKey();
  try {
    const lastRecorded = localStorage.getItem(LAST_HEARTBEAT_DAY_KEY);
    if (lastRecorded === dayKey) return;
  } catch {
    // Continuer si localStorage est indisponible
  }

  await enqueueAnalyticsWrite(async () => {
    try {
      try {
        if (localStorage.getItem(LAST_HEARTBEAT_DAY_KEY) === dayKey) return;
      } catch {
        // Ignorer
      }
      const isNewUser = await upsertUserStatsDelta(platform, dayKey, { activeDay: true });
      await upsertDailyDelta(dayKey, { activeUsers: true, newUsers: isNewUser });
      try {
        localStorage.setItem(LAST_HEARTBEAT_DAY_KEY, dayKey);
      } catch {
        // Ignorer
      }
    } catch {
      // Télémétrie silencieuse : ne bloque jamais l'expérience utilisateur
    }
  });
}

export async function syncVisitorNickname(platform: AnalyticsPlatform = 'web'): Promise<void> {
  if (platform === 'web' && isSkippedWebAnalyticsContext()) return;
  const dayKey = formatDayKey();
  await enqueueAnalyticsWrite(async () => {
    try {
      await upsertUserStatsDelta(platform, dayKey, { activeDay: false });
    } catch {
      // Silent best-effort sync
    }
  });
}

export async function trackEpisodeWatched(
  workId: string,
  workTitle: string,
  episodeKey: string,
  posterUrl?: string
): Promise<void> {
  if (isSkippedWebAnalyticsContext()) return;
  const dayKey = formatDayKey();
  const dedupeKey = `${dayKey}::${episodeKey}`;
  if (sessionWatchedEpisodes.has(dedupeKey)) return;

  await enqueueAnalyticsWrite(async () => {
    if (sessionWatchedEpisodes.has(dedupeKey)) return;
    try {
      await upsertUserStatsDelta('web', dayKey, { watch: true });
      await upsertDailyDelta(dayKey, { watched: true });
      await upsertWorkDelta(workId, workTitle, posterUrl, { watch: true });
      sessionWatchedEpisodes.add(dedupeKey);
    } catch {
      // Silencieux — réessayable plus tard
    }
  });
}

function readTrackedDownloadsSet(): Set<string> {
  try {
    const raw = localStorage.getItem(TRACKED_DOWNLOADS_KEY);
    if (!raw) return new Set();
    const arr = JSON.parse(raw);
    return Array.isArray(arr) ? new Set(arr.filter(v => typeof v === 'string')) : new Set();
  } catch {
    return new Set();
  }
}

function writeTrackedDownloadsSet(set: Set<string>): void {
  try {
    const trimmed = Array.from(set).slice(-300);
    localStorage.setItem(TRACKED_DOWNLOADS_KEY, JSON.stringify(trimmed));
  } catch {
    // Ignorer
  }
}

export async function trackEpisodeDownloaded(
  workId: string,
  workTitle: string,
  episodeKey: string,
  posterUrl?: string
): Promise<void> {
  if (isSkippedWebAnalyticsContext()) return;
  const initialTracked = readTrackedDownloadsSet();
  if (initialTracked.has(episodeKey)) return;

  const dayKey = formatDayKey();
  await enqueueAnalyticsWrite(async () => {
    const tracked = readTrackedDownloadsSet();
    if (tracked.has(episodeKey)) return;
    try {
      await upsertUserStatsDelta('web', dayKey, { download: true });
      await upsertDailyDelta(dayKey, { downloaded: true });
      await upsertWorkDelta(workId, workTitle, posterUrl, { download: true });
      tracked.add(episodeKey);
      writeTrackedDownloadsSet(tracked);
    } catch {
      // Silencieux — réessayable au prochain téléchargement
    }
  });
}

export async function submitAppRating(stars: number, comment: string): Promise<void> {
  const { visitorId, visitorLabel } = getVisitorIdentity();
  const safeStars = Math.max(1, Math.min(5, Math.round(stars)));
  const safeComment = comment.replace(/\r/g, '').trim().slice(0, 500);
  const path = `app_ratings/${visitorId}`;
  try {
    await setDoc(doc(db, 'app_ratings', visitorId), {
      visitorId,
      visitorLabel: cleanSingleLine(visitorLabel, 40) || 'Visiteur',
      stars: safeStars,
      comment: safeComment,
      platform: 'web',
      appVersion: getAppVersion(),
      createdAt: serverTimestamp()
    });
    markLocalRatingSubmitted();
  } catch (err) {
    // Si l'utilisateur a déjà soumis une note, marquer soumis localement pour ne plus le déranger
    if ((err as { code?: string } | null)?.code === 'permission-denied') {
      markLocalRatingSubmitted();
      return;
    }
    handleFirestoreError(err, OperationType.CREATE, path);
  }
}

const PUBLISHED_RATING_TTL_MS = 30 * 60 * 1000;
let publishedRatingCacheMem: { value: PublishedRatingConfig; at: number } | null = null;

export async function fetchPublishedRating(
  forceRefresh = false
): Promise<PublishedRatingConfig> {
  if (
    !forceRefresh &&
    publishedRatingCacheMem &&
    Date.now() - publishedRatingCacheMem.at < PUBLISHED_RATING_TTL_MS
  ) {
    return publishedRatingCacheMem.value;
  }
  const path = 'app_config/published_rating';
  try {
    const snap = await getDoc(doc(db, 'app_config', 'published_rating'));
    if (!snap.exists()) {
      publishedRatingCacheMem = { value: DEFAULT_PUBLISHED_RATING, at: Date.now() };
      return DEFAULT_PUBLISHED_RATING;
    }
    const data = snap.data();
    const rawCounts = Array.isArray(data.starCounts) ? data.starCounts : [0, 0, 0, 0, 0];
    const starCounts: [number, number, number, number, number] = [
      Math.max(0, Number(rawCounts[0] || 0)),
      Math.max(0, Number(rawCounts[1] || 0)),
      Math.max(0, Number(rawCounts[2] || 0)),
      Math.max(0, Number(rawCounts[3] || 0)),
      Math.max(0, Number(rawCounts[4] || 0))
    ];
    const cfg: PublishedRatingConfig = {
      enabled: Boolean(data.enabled),
      averageRating: Math.max(0, Math.min(5, Number(data.averageRating || 0))),
      totalRatings: Math.max(0, Math.round(Number(data.totalRatings || 0))),
      starCounts,
      message: cleanSingleLine(String(data.message || ''), 300),
      publishedAt: toMillis(data.publishedAt),
      updatedAt: toMillis(data.updatedAt)
    };
    publishedRatingCacheMem = { value: cfg, at: Date.now() };
    return cfg;
  } catch {
    return publishedRatingCacheMem?.value ?? DEFAULT_PUBLISHED_RATING;
  }
}

export async function fetchMonthlyAwardConfig(): Promise<MonthlyAwardRecord | null> {
  try {
    const snap = await getDoc(doc(db, 'app_config', 'monthly_award'));
    if (!snap.exists()) return null;
    const data = snap.data();
    const monthKey = String(data.monthKey || '');
    if (!/^\d{4}-\d{2}$/.test(monthKey)) return null;
    return {
      monthKey,
      winnerLabel: String(data.winnerLabel || 'Utilisateur'),
      winnerShortId: String(data.winnerShortId || ''),
      platform: data.platform === 'android' ? 'android' : 'web',
      winnerScore: Math.max(0, Math.round(Number(data.winnerScore || 0))),
      message: String(data.message || ''),
      awardedAt: toMillis(data.awardedAt)
    };
  } catch {
    return null;
  }
}

export interface AdminAnalyticsBundle {
  users: AnalyticsUserRecord[];
  daily: AnalyticsDailyRecord[];
  works: AnalyticsWorkRecord[];
  ratings: AppRatingRecord[];
  servers: AnalyticsServerRecord[];
  publishedRating: PublishedRatingConfig;
  monthlyAward: MonthlyAwardRecord | null;
  loadedAt: number;
}

export async function fetchAdminAnalyticsBundle(): Promise<AdminAnalyticsBundle> {
  try {
    const [usersSnap, dailySnap, worksSnap, ratingsSnap, servers, publishedRating, monthlyAward] =
      await Promise.all([
        getDocs(query(collection(db, 'analytics_users'), limit(500))),
        getDocs(query(collection(db, 'analytics_daily'), orderBy('dayKey', 'desc'), limit(60))),
        getDocs(query(collection(db, 'analytics_works'), limit(250))),
        getDocs(query(collection(db, 'app_ratings'), limit(300))),
        fetchAnalyticsServersForAdmin(),
        fetchPublishedRating(),
        fetchMonthlyAwardConfig()
      ]);

    const users: AnalyticsUserRecord[] = usersSnap.docs.map(d => {
      const data = d.data();
      return {
        visitorId: String(data.visitorId || d.id),
        visitorLabel: String(data.visitorLabel || 'Visiteur'),
        platform: data.platform === 'android' ? 'android' : 'web',
        appVersion: String(data.appVersion || ''),
        firstSeenAt: toMillis(data.firstSeenAt),
        lastActiveAt: toMillis(data.lastActiveAt),
        lastDayKey: String(data.lastDayKey || ''),
        activeDaysCount: Math.max(1, Number(data.activeDaysCount || 1)),
        watchedCount: Math.max(0, Number(data.watchedCount || 0)),
        downloadedCount: Math.max(0, Number(data.downloadedCount || 0))
      };
    });

    const daily: AnalyticsDailyRecord[] = dailySnap.docs.map(d => {
      const data = d.data();
      return {
        dayKey: String(data.dayKey || d.id),
        activeUsers: Math.max(0, Number(data.activeUsers || 0)),
        newUsers: Math.max(0, Number(data.newUsers || 0)),
        watchedEpisodes: Math.max(0, Number(data.watchedEpisodes || 0)),
        downloadedEpisodes: Math.max(0, Number(data.downloadedEpisodes || 0)),
        updatedAt: toMillis(data.updatedAt)
      };
    });

    const works: AnalyticsWorkRecord[] = worksSnap.docs.map(d => {
      const data = d.data();
      return {
        workId: String(data.workId || d.id),
        workTitle: String(data.workTitle || d.id),
        posterUrl: cleanHttpsUrl(String(data.posterUrl || '')),
        watchCount: Math.max(0, Number(data.watchCount || 0)),
        downloadCount: Math.max(0, Number(data.downloadCount || 0)),
        updatedAt: toMillis(data.updatedAt)
      };
    });

    const ratings: AppRatingRecord[] = ratingsSnap.docs
      .map(d => {
        const data = d.data();
        return {
          visitorId: String(data.visitorId || d.id),
          visitorLabel: String(data.visitorLabel || 'Visiteur'),
          stars: Math.max(1, Math.min(5, Math.round(Number(data.stars || 0)))),
          comment: String(data.comment || ''),
          platform: data.platform === 'android' ? 'android' : ('web' as AnalyticsPlatform),
          appVersion: String(data.appVersion || ''),
          createdAt: toMillis(data.createdAt)
        };
      })
      .sort((a, b) => b.createdAt - a.createdAt);

    return {
      users,
      daily,
      works,
      ratings,
      servers,
      publishedRating,
      monthlyAward,
      loadedAt: Date.now()
    };
  } catch (err) {
    handleFirestoreError(err, OperationType.LIST, 'analytics');
  }
}

export async function publishRatingSnapshot(
  summary: RatingSummary,
  message: string,
  enabled: boolean
): Promise<PublishedRatingConfig> {
  const safeMessage = cleanSingleLine(message, 300);
  const payload = {
    enabled,
    averageRating: Math.max(0, Math.min(5, Number(summary.averageRating.toFixed(2)))),
    totalRatings: Math.max(0, Math.round(summary.totalRatings)),
    starCounts: [
      Math.max(0, Math.round(summary.starCounts[0] || 0)),
      Math.max(0, Math.round(summary.starCounts[1] || 0)),
      Math.max(0, Math.round(summary.starCounts[2] || 0)),
      Math.max(0, Math.round(summary.starCounts[3] || 0)),
      Math.max(0, Math.round(summary.starCounts[4] || 0))
    ] as [number, number, number, number, number],
    message: safeMessage,
    publishedAt: serverTimestamp(),
    updatedAt: serverTimestamp()
  };

  try {
    await setDoc(doc(db, 'app_config', 'published_rating'), payload);
    const now = Date.now();
    const saved: PublishedRatingConfig = {
      enabled: payload.enabled,
      averageRating: payload.averageRating,
      totalRatings: payload.totalRatings,
      starCounts: payload.starCounts,
      message: payload.message,
      publishedAt: now,
      updatedAt: now
    };
    publishedRatingCacheMem = { value: saved, at: now };
    return saved;
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, 'app_config/published_rating');
  }
}

export async function sendMonthlyAwardNotification(
  entry: UserLeaderboardEntry,
  monthKey: string,
  message: string
): Promise<MonthlyAwardRecord> {
  const safeVisitorId = sanitizeId(entry.user.visitorId, 128);
  const safeMessage = cleanSingleLine(message, 500);
  if (safeVisitorId.length < 16) {
    throw new Error('Identifiant utilisateur invalide.');
  }
  if (!safeMessage) {
    throw new Error('Le message de félicitations ne peut pas être vide.');
  }
  const safeMonthKey = /^\d{4}-\d{2}$/.test(monthKey) ? monthKey : formatDayKey().slice(0, 7);
  const notificationId = buildMonthlyAwardNotificationId(safeMonthKey);
  const monthLabel = formatMonthLabelFr(safeMonthKey);
  const winnerLabel = cleanSingleLine(entry.user.visitorLabel || 'Utilisateur', 60) || 'Utilisateur';
  const winnerShortId = safeVisitorId.slice(-4);
  const winnerScore = Math.max(0, Math.round(entry.score));
  const platform: AnalyticsPlatform = entry.user.platform === 'android' ? 'android' : 'web';
  const expiresAt = Timestamp.fromMillis(Date.now() + 30 * 24 * 60 * 60 * 1000);

  const notifRef = doc(db, 'visitors', safeVisitorId, 'notifications', notificationId);
  const configRef = doc(db, 'app_config', 'monthly_award');

  try {
    const batch = writeBatch(db);
    batch.set(notifRef, {
      visitorId: safeVisitorId,
      reportId: notificationId,
      workId: 'monthly_award',
      workTitle: 'Utilisateur du mois',
      episodeLabel: monthLabel,
      message: safeMessage,
      read: false,
      createdAt: serverTimestamp(),
      expiresAt
    });
    batch.set(configRef, {
      monthKey: safeMonthKey,
      winnerLabel,
      winnerShortId,
      platform,
      winnerScore,
      message: safeMessage,
      awardedAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    await batch.commit();
    return {
      monthKey: safeMonthKey,
      winnerLabel,
      winnerShortId,
      platform,
      winnerScore,
      message: safeMessage,
      awardedAt: Date.now()
    };
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, `visitors/${safeVisitorId}/notifications/${notificationId}`);
  }
}

export async function deleteAnalyticsUserAsAdmin(visitorId: string): Promise<void> {
  const safeId = sanitizeId(visitorId, 128);
  if (safeId.length < 16) {
    throw new Error('Identifiant utilisateur invalide.');
  }
  const path = `analytics_users/${safeId}`;
  try {
    await deleteDoc(doc(db, 'analytics_users', safeId));
  } catch (err) {
    handleFirestoreError(err, OperationType.DELETE, path);
  }
}
