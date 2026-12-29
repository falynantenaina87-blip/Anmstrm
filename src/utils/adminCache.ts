import { AdminAnalyticsBundle } from '../services/analyticsService';
import {
  AnimeComment,
  AnimeReport,
  AppUpdateConfig,
  DEFAULT_APP_UPDATE,
  DEFAULT_MONETIZATION,
  MonetizationConfig
} from '../services/communityService';

import {
  BroadcastNotificationConfig,
  DEFAULT_BROADCAST_CONFIG,
  DEFAULT_REMOTE_CONTROL_CONFIG,
  RemoteControlConfig
} from '../utils/remoteControlLogic';

export const ADMIN_EMAIL = 'julianomail08@gmail.com';
export const ADMIN_CACHE_TTL_MS = 15 * 60 * 1000;

export interface AdminCacheState {
  reports: AnimeReport[];
  comments: AnimeComment[];
  monetizationConfig: MonetizationConfig;
  updateConfig: AppUpdateConfig;
  remoteControlConfig: RemoteControlConfig;
  broadcastConfig: BroadcastNotificationConfig;
  analyticsBundle: AdminAnalyticsBundle | null;
  loadedAt: number;
}

const INITIAL_CACHE_STATE: AdminCacheState = {
  reports: [],
  comments: [],
  monetizationConfig: DEFAULT_MONETIZATION,
  updateConfig: { ...DEFAULT_APP_UPDATE, latestVersionCode: 14, latestVersionName: '1.4.7' },
  remoteControlConfig: DEFAULT_REMOTE_CONTROL_CONFIG,
  broadcastConfig: DEFAULT_BROADCAST_CONFIG,
  analyticsBundle: null,
  loadedAt: 0
};

let cacheState: AdminCacheState = { ...INITIAL_CACHE_STATE };
let inFlightLoad: Promise<AdminCacheState> | null = null;
const listeners = new Set<(state: AdminCacheState) => void>();

function emit(): void {
  for (const listener of listeners) {
    listener(cacheState);
  }
}

export function isAdminEmail(email?: string | null): boolean {
  return (email || '').trim().toLowerCase() === ADMIN_EMAIL;
}

export function getAdminCacheSnapshot(): AdminCacheState {
  return cacheState;
}

export function isAdminCacheFresh(nowMs: number = Date.now(), ttlMs: number = ADMIN_CACHE_TTL_MS): boolean {
  return cacheState.loadedAt > 0 && nowMs - cacheState.loadedAt < ttlMs;
}

export function subscribeAdminCache(listener: (state: AdminCacheState) => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function updateAdminCache(partial: Partial<AdminCacheState>): void {
  cacheState = { ...cacheState, ...partial };
  emit();
}

export function clearAdminCache(): void {
  inFlightLoad = null;
  cacheState = { ...INITIAL_CACHE_STATE };
  emit();
}

export function loadAdminCacheWithDedupe(
  loader: () => Promise<Partial<AdminCacheState>>,
  force = false,
  nowMs: number = Date.now()
): Promise<AdminCacheState> {
  if (inFlightLoad && !force) {
    return inFlightLoad;
  }
  if (!force && isAdminCacheFresh(nowMs)) {
    return Promise.resolve(cacheState);
  }

  const run = loader()
    .then(partial => {
      cacheState = {
        ...cacheState,
        ...partial,
        loadedAt: Date.now()
      };
      emit();
      return cacheState;
    })
    .finally(() => {
      if (inFlightLoad === run) {
        inFlightLoad = null;
      }
    });

  inFlightLoad = run;
  return run;
}
