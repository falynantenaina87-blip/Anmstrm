import {
  collection,
  doc,
  getDoc,
  getDocs,
  increment,
  limit,
  onSnapshot,
  query,
  serverTimestamp,
  setDoc,
  Timestamp,
  updateDoc
} from 'firebase/firestore';
import { db, handleFirestoreError, OperationType } from '../firebase';
import { isFirestoreMissingOrDeniedError } from '../utils/analyticsLogic';
import {
  BroadcastNotificationConfig,
  DEFAULT_BROADCAST_CONFIG,
  DEFAULT_REMOTE_CONTROL_CONFIG,
  normalizeBroadcastPlatform,
  normalizeRemoteLevel,
  normalizeServerKey,
  parseBoundedTokenList,
  RemoteControlConfig,
  sanitizeHttpsUrl
} from '../utils/remoteControlLogic';

const REMOTE_CACHE_KEY = 'animstream_remote_control_cache_v1';
const BROADCAST_CACHE_KEY = 'animstream_broadcast_cache_v1';
const DISMISSED_BROADCASTS_KEY = 'animstream_dismissed_broadcasts_v1';
const SUPABASE_OVERRIDE_URL_KEY = 'animstream_supabase_override_url_v1';
const SUPABASE_OVERRIDE_KEY_KEY = 'animstream_supabase_override_key_v1';

const reportedServerErrorsSession = new Set<string>();

function toMillis(value: unknown): number {
  if (value instanceof Timestamp) return value.toMillis();
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  return 0;
}

function cleanSingleLine(raw: string, maxLen: number): string {
  return (raw || '').replace(/[\r\n]/g, ' ').trim().slice(0, maxLen);
}

function cleanText(raw: string, maxLen: number): string {
  return (raw || '').replace(/\r/g, '').trim().slice(0, maxLen);
}

function normalizeStringArray(
  raw: unknown,
  maxItems: number,
  maxItemLen: number,
  lowercase = false
): string[] {
  if (!Array.isArray(raw)) return [];
  return parseBoundedTokenList(
    raw.filter(item => typeof item === 'string').join('\n'),
    maxItems,
    maxItemLen,
    lowercase
  );
}

function persistSupabaseOverride(url: string, key: string): void {
  try {
    if (url) {
      localStorage.setItem(SUPABASE_OVERRIDE_URL_KEY, url);
    } else {
      localStorage.removeItem(SUPABASE_OVERRIDE_URL_KEY);
    }
    if (key) {
      localStorage.setItem(SUPABASE_OVERRIDE_KEY_KEY, key);
    } else {
      localStorage.removeItem(SUPABASE_OVERRIDE_KEY_KEY);
    }
  } catch {
    // Ignore storage failures
  }
}

export function getCachedRemoteControlConfig(): RemoteControlConfig {
  try {
    const raw = localStorage.getItem(REMOTE_CACHE_KEY);
    if (!raw) return DEFAULT_REMOTE_CONTROL_CONFIG;
    const parsed = JSON.parse(raw) as Partial<RemoteControlConfig>;
    return {
      ...DEFAULT_REMOTE_CONTROL_CONFIG,
      ...parsed,
      bannerLevel: normalizeRemoteLevel(parsed.bannerLevel),
      disabledServers: normalizeStringArray(parsed.disabledServers, 30, 60, true),
      serverPriorityOrder: normalizeStringArray(parsed.serverPriorityOrder, 30, 60, true),
      pinnedWorkIds: normalizeStringArray(parsed.pinnedWorkIds, 20, 160, false),
      hiddenWorkIds: normalizeStringArray(parsed.hiddenWorkIds, 100, 160, false),
      blockedVisitorIds: normalizeStringArray(parsed.blockedVisitorIds, 200, 128, false),
      supabaseUrlOverride: sanitizeHttpsUrl(String(parsed.supabaseUrlOverride || ''), 200),
      supabaseAnonKeyOverride: cleanSingleLine(String(parsed.supabaseAnonKeyOverride || ''), 400)
    };
  } catch {
    return DEFAULT_REMOTE_CONTROL_CONFIG;
  }
}

function saveCachedRemoteControlConfig(cfg: RemoteControlConfig): void {
  try {
    localStorage.setItem(REMOTE_CACHE_KEY, JSON.stringify(cfg));
    persistSupabaseOverride(cfg.supabaseUrlOverride, cfg.supabaseAnonKeyOverride);
  } catch {
    // Ignore
  }
}

function parseRemoteControlData(d: Record<string, unknown>): RemoteControlConfig {
  return {
    bannerEnabled: Boolean(d.bannerEnabled),
    bannerText: cleanSingleLine(String(d.bannerText || ''), 240),
    bannerLevel: normalizeRemoteLevel(d.bannerLevel),
    bannerActionLabel: cleanSingleLine(String(d.bannerActionLabel || ''), 40),
    bannerActionUrl: sanitizeHttpsUrl(String(d.bannerActionUrl || ''), 500),
    maintenanceEnabled: Boolean(d.maintenanceEnabled),
    maintenanceMessage:
      cleanText(String(d.maintenanceMessage || ''), 500) ||
      DEFAULT_REMOTE_CONTROL_CONFIG.maintenanceMessage,
    superSpeedEnabled: d.superSpeedEnabled !== false,
    socialEnabled: d.socialEnabled !== false,
    commentsEnabled: d.commentsEnabled !== false,
    transferEnabled: d.transferEnabled !== false,
    ratingPromptEnabled: d.ratingPromptEnabled !== false,
    disabledServers: normalizeStringArray(d.disabledServers, 30, 60, true),
    serverPriorityOrder: normalizeStringArray(d.serverPriorityOrder, 30, 60, true),
    pinnedWorkIds: normalizeStringArray(d.pinnedWorkIds, 20, 160, false),
    hiddenWorkIds: normalizeStringArray(d.hiddenWorkIds, 100, 160, false),
    blockedVisitorIds: normalizeStringArray(d.blockedVisitorIds, 200, 128, false),
    supabaseUrlOverride: sanitizeHttpsUrl(String(d.supabaseUrlOverride || ''), 200),
    supabaseAnonKeyOverride: cleanSingleLine(String(d.supabaseAnonKeyOverride || ''), 400),
    updatedAt: toMillis(d.updatedAt)
  };
}

export async function fetchRemoteControlConfig(): Promise<RemoteControlConfig> {
  try {
    const snap = await getDoc(doc(db, 'app_config', 'remote_control'));
    if (!snap.exists()) {
      return DEFAULT_REMOTE_CONTROL_CONFIG;
    }
    const cfg = parseRemoteControlData(snap.data() as Record<string, unknown>);
    saveCachedRemoteControlConfig(cfg);
    return cfg;
  } catch {
    return getCachedRemoteControlConfig();
  }
}

export function subscribeRemoteControlConfig(
  onUpdate: (cfg: RemoteControlConfig) => void
): () => void {
  return onSnapshot(
    doc(db, 'app_config', 'remote_control'),
    snap => {
      if (!snap.exists()) {
        onUpdate(DEFAULT_REMOTE_CONTROL_CONFIG);
        return;
      }
      const cfg = parseRemoteControlData(snap.data() as Record<string, unknown>);
      saveCachedRemoteControlConfig(cfg);
      onUpdate(cfg);
    },
    () => {
      // Keep cached/current config silently if offline or denied
    }
  );
}

export async function saveRemoteControlConfigAsAdmin(
  input: RemoteControlConfig
): Promise<RemoteControlConfig> {
  const cleanUrl = input.bannerActionUrl.trim();
  if (cleanUrl && !sanitizeHttpsUrl(cleanUrl, 500)) {
    throw new Error('Le lien de la bannière doit commencer par https://.');
  }
  const cleanSupaUrl = input.supabaseUrlOverride.trim();
  if (cleanSupaUrl && !sanitizeHttpsUrl(cleanSupaUrl, 200)) {
    throw new Error("L'URL Supabase de secours doit commencer par https://.");
  }

  const normalized: RemoteControlConfig = {
    bannerEnabled: Boolean(input.bannerEnabled),
    bannerText: cleanSingleLine(input.bannerText, 240),
    bannerLevel: normalizeRemoteLevel(input.bannerLevel),
    bannerActionLabel: cleanSingleLine(input.bannerActionLabel, 40),
    bannerActionUrl: cleanUrl ? sanitizeHttpsUrl(cleanUrl, 500) : '',
    maintenanceEnabled: Boolean(input.maintenanceEnabled),
    maintenanceMessage:
      cleanText(input.maintenanceMessage, 500) ||
      DEFAULT_REMOTE_CONTROL_CONFIG.maintenanceMessage,
    superSpeedEnabled: Boolean(input.superSpeedEnabled),
    socialEnabled: Boolean(input.socialEnabled),
    commentsEnabled: Boolean(input.commentsEnabled),
    transferEnabled: Boolean(input.transferEnabled),
    ratingPromptEnabled: Boolean(input.ratingPromptEnabled),
    disabledServers: normalizeStringArray(input.disabledServers, 30, 60, true),
    serverPriorityOrder: normalizeStringArray(input.serverPriorityOrder, 30, 60, true),
    pinnedWorkIds: normalizeStringArray(input.pinnedWorkIds, 20, 160, false),
    hiddenWorkIds: normalizeStringArray(input.hiddenWorkIds, 100, 160, false),
    blockedVisitorIds: normalizeStringArray(input.blockedVisitorIds, 200, 128, false),
    supabaseUrlOverride: cleanSupaUrl ? sanitizeHttpsUrl(cleanSupaUrl, 200) : '',
    supabaseAnonKeyOverride: cleanSingleLine(input.supabaseAnonKeyOverride, 400),
    updatedAt: Date.now()
  };

  try {
    await setDoc(doc(db, 'app_config', 'remote_control'), {
      ...normalized,
      updatedAt: serverTimestamp()
    });
    saveCachedRemoteControlConfig(normalized);
    return normalized;
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, 'app_config/remote_control');
  }
}

export function getDismissedBroadcastIds(): string[] {
  try {
    const raw = localStorage.getItem(DISMISSED_BROADCASTS_KEY);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    return Array.isArray(arr) ? arr.filter(v => typeof v === 'string') : [];
  } catch {
    return [];
  }
}

export function dismissBroadcastId(broadcastId: string): string[] {
  const clean = cleanSingleLine(broadcastId, 64);
  if (!clean) return getDismissedBroadcastIds();
  const next = Array.from(new Set([...getDismissedBroadcastIds(), clean])).slice(-30);
  try {
    localStorage.setItem(DISMISSED_BROADCASTS_KEY, JSON.stringify(next));
  } catch {
    // Ignore
  }
  return next;
}

export function getCachedBroadcastConfig(): BroadcastNotificationConfig {
  try {
    const raw = localStorage.getItem(BROADCAST_CACHE_KEY);
    if (!raw) return DEFAULT_BROADCAST_CONFIG;
    const d = JSON.parse(raw) as Partial<BroadcastNotificationConfig>;
    return {
      ...DEFAULT_BROADCAST_CONFIG,
      ...d,
      level: normalizeRemoteLevel(d.level),
      targetPlatform: normalizeBroadcastPlatform(d.targetPlatform)
    };
  } catch {
    return DEFAULT_BROADCAST_CONFIG;
  }
}

const BROADCAST_TTL_MS = 30 * 60 * 1000;
let broadcastCacheMem: { value: BroadcastNotificationConfig; at: number } | null = null;

export async function fetchBroadcastConfig(
  forceRefresh = false
): Promise<BroadcastNotificationConfig> {
  if (!forceRefresh && broadcastCacheMem && Date.now() - broadcastCacheMem.at < BROADCAST_TTL_MS) {
    return broadcastCacheMem.value;
  }
  try {
    const snap = await getDoc(doc(db, 'app_config', 'broadcast'));
    if (!snap.exists()) {
      broadcastCacheMem = { value: DEFAULT_BROADCAST_CONFIG, at: Date.now() };
      return DEFAULT_BROADCAST_CONFIG;
    }
    const d = snap.data();
    const cfg: BroadcastNotificationConfig = {
      broadcastId: cleanSingleLine(String(d.broadcastId || 'broadcast_init'), 64) || 'broadcast_init',
      enabled: Boolean(d.enabled),
      title: cleanSingleLine(String(d.title || ''), 100),
      message: cleanText(String(d.message || ''), 500),
      level: normalizeRemoteLevel(d.level),
      targetPlatform: normalizeBroadcastPlatform(d.targetPlatform),
      actionLabel: cleanSingleLine(String(d.actionLabel || ''), 40),
      actionUrl: sanitizeHttpsUrl(String(d.actionUrl || ''), 500),
      publishedAt: toMillis(d.publishedAt),
      updatedAt: toMillis(d.updatedAt)
    };
    broadcastCacheMem = { value: cfg, at: Date.now() };
    try {
      localStorage.setItem(BROADCAST_CACHE_KEY, JSON.stringify(cfg));
    } catch {
      // Ignore
    }
    return cfg;
  } catch {
    return broadcastCacheMem?.value ?? getCachedBroadcastConfig();
  }
}

export async function publishBroadcastConfigAsAdmin(input: {
  enabled: boolean;
  title: string;
  message: string;
  level: BroadcastNotificationConfig['level'];
  targetPlatform: BroadcastNotificationConfig['targetPlatform'];
  actionLabel: string;
  actionUrl: string;
  newBroadcastId?: boolean;
  existingBroadcastId?: string;
}): Promise<BroadcastNotificationConfig> {
  const safeTitle = cleanSingleLine(input.title, 100);
  const safeMessage = cleanText(input.message, 500);
  if (input.enabled && !safeTitle && !safeMessage) {
    throw new Error('Ajoutez un titre ou un message avant de publier.');
  }
  const rawActionUrl = input.actionUrl.trim();
  if (rawActionUrl && !sanitizeHttpsUrl(rawActionUrl, 500)) {
    throw new Error('Le lien de la notification doit commencer par https://.');
  }
  const broadcastId = input.newBroadcastId
    ? `bc_${Date.now()}`
    : (input.existingBroadcastId || `bc_${Date.now()}`).replace(/[^a-zA-Z0-9_-]/g, '_').slice(0, 64);

  const now = Date.now();
  const payload: BroadcastNotificationConfig = {
    broadcastId,
    enabled: Boolean(input.enabled),
    title: safeTitle,
    message: safeMessage,
    level: normalizeRemoteLevel(input.level),
    targetPlatform: normalizeBroadcastPlatform(input.targetPlatform),
    actionLabel: cleanSingleLine(input.actionLabel, 40),
    actionUrl: rawActionUrl ? sanitizeHttpsUrl(rawActionUrl, 500) : '',
    publishedAt: now,
    updatedAt: now
  };

  try {
    await setDoc(doc(db, 'app_config', 'broadcast'), {
      broadcastId: payload.broadcastId,
      enabled: payload.enabled,
      title: payload.title,
      message: payload.message,
      level: payload.level,
      targetPlatform: payload.targetPlatform,
      actionLabel: payload.actionLabel,
      actionUrl: payload.actionUrl,
      publishedAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    broadcastCacheMem = { value: payload, at: Date.now() };
    try {
      localStorage.setItem(BROADCAST_CACHE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore
    }
    return payload;
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, 'app_config/broadcast');
  }
}

export interface AnalyticsServerRecord {
  serverId: string;
  serverName: string;
  failCount: number;
  lastContext: 'playback' | 'download';
  updatedAt: number;
}

export async function recordServerFailure(
  rawServerName: string,
  context: 'playback' | 'download'
): Promise<void> {
  const { serverId, serverName } = normalizeServerKey(rawServerName);
  const dedupeKey = `${serverId}::${context}`;
  if (reportedServerErrorsSession.has(dedupeKey)) return;
  reportedServerErrorsSession.add(dedupeKey);

  const ref = doc(db, 'analytics_servers', serverId);
  try {
    await updateDoc(ref, {
      serverName,
      failCount: increment(1),
      lastContext: context,
      updatedAt: serverTimestamp()
    });
  } catch (err) {
    if (!isFirestoreMissingOrDeniedError(err)) return;
    try {
      await setDoc(ref, {
        serverId,
        serverName,
        failCount: 1,
        lastContext: context,
        updatedAt: serverTimestamp()
      });
    } catch {
      // Silent best-effort telemetry
    }
  }
}

export async function fetchAnalyticsServersForAdmin(): Promise<AnalyticsServerRecord[]> {
  try {
    const snap = await getDocs(query(collection(db, 'analytics_servers'), limit(50)));
    return snap.docs
      .map(d => {
        const data = d.data() as Record<string, unknown>;
        return {
          serverId: String(data.serverId || d.id),
          serverName: String(data.serverName || d.id),
          failCount: Math.max(0, Number(data.failCount || 0)),
          lastContext: (data.lastContext === 'download' ? 'download' : 'playback') as 'playback' | 'download',
          updatedAt: toMillis(data.updatedAt)
        };
      })
      .sort((a, b) => b.failCount - a.failCount);
  } catch {
    return [];
  }
}
