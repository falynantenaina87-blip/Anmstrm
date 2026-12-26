export type RemoteNoticeLevel = 'info' | 'promo' | 'alert';
export type BroadcastTargetPlatform = 'all' | 'android' | 'web';

export interface RemoteControlConfig {
  bannerEnabled: boolean;
  bannerText: string;
  bannerLevel: RemoteNoticeLevel;
  bannerActionLabel: string;
  bannerActionUrl: string;
  maintenanceEnabled: boolean;
  maintenanceMessage: string;
  superSpeedEnabled: boolean;
  socialEnabled: boolean;
  commentsEnabled: boolean;
  transferEnabled: boolean;
  ratingPromptEnabled: boolean;
  disabledServers: string[];
  serverPriorityOrder: string[];
  pinnedWorkIds: string[];
  hiddenWorkIds: string[];
  blockedVisitorIds: string[];
  supabaseUrlOverride: string;
  supabaseAnonKeyOverride: string;
  updatedAt: number;
}

export const DEFAULT_REMOTE_CONTROL_CONFIG: RemoteControlConfig = {
  bannerEnabled: false,
  bannerText: '',
  bannerLevel: 'info',
  bannerActionLabel: '',
  bannerActionUrl: '',
  maintenanceEnabled: false,
  maintenanceMessage:
    'Animstream est temporairement en maintenance. Nous revenons très vite !',
  superSpeedEnabled: true,
  socialEnabled: true,
  commentsEnabled: true,
  transferEnabled: true,
  ratingPromptEnabled: true,
  disabledServers: [],
  serverPriorityOrder: [],
  pinnedWorkIds: [],
  hiddenWorkIds: [],
  blockedVisitorIds: [],
  supabaseUrlOverride: '',
  supabaseAnonKeyOverride: '',
  updatedAt: 0
};

export interface BroadcastNotificationConfig {
  broadcastId: string;
  enabled: boolean;
  title: string;
  message: string;
  level: RemoteNoticeLevel;
  targetPlatform: BroadcastTargetPlatform;
  actionLabel: string;
  actionUrl: string;
  publishedAt: number;
  updatedAt: number;
}

export const DEFAULT_BROADCAST_CONFIG: BroadcastNotificationConfig = {
  broadcastId: 'broadcast_init',
  enabled: false,
  title: '',
  message: '',
  level: 'info',
  targetPlatform: 'all',
  actionLabel: '',
  actionUrl: '',
  publishedAt: 0,
  updatedAt: 0
};

export function sanitizeHttpsUrl(raw: string, maxLen = 500): string {
  const cleaned = (raw || '').replace(/[\r\n]/g, '').trim().slice(0, maxLen);
  if (!cleaned) return '';
  try {
    const parsed = new URL(cleaned);
    if (parsed.protocol !== 'https:') return '';
    return parsed.toString().slice(0, maxLen);
  } catch {
    return '';
  }
}

export function parseBoundedTokenList(
  raw: string,
  maxItems: number,
  maxItemLen: number,
  lowercase = false
): string[] {
  const tokens = (raw || '')
    .split(/[\n,;]+/)
    .map(t => (lowercase ? t.trim().toLowerCase() : t.trim()).slice(0, maxItemLen))
    .filter(Boolean);
  const seen = new Set<string>();
  const result: string[] = [];
  for (const token of tokens) {
    if (seen.has(token)) continue;
    seen.add(token);
    result.push(token);
    if (result.length >= maxItems) break;
  }
  return result;
}

export function normalizeRemoteLevel(raw: unknown): RemoteNoticeLevel {
  if (raw === 'promo' || raw === 'alert') return raw;
  return 'info';
}

export function normalizeBroadcastPlatform(raw: unknown): BroadcastTargetPlatform {
  if (raw === 'android' || raw === 'web') return raw;
  return 'all';
}

export function isVisitorBlocked(
  config: Pick<RemoteControlConfig, 'blockedVisitorIds'>,
  visitorId: string
): boolean {
  const target = (visitorId || '').trim();
  if (!target) return false;
  return config.blockedVisitorIds.some(id => id.trim() === target);
}

export function isWorkHidden(
  config: Pick<RemoteControlConfig, 'hiddenWorkIds'>,
  workId: string
): boolean {
  const needle = (workId || '').trim().toLowerCase();
  if (!needle) return false;
  return config.hiddenWorkIds.some(id => id.trim().toLowerCase() === needle);
}

export function isWorkPinned(
  config: Pick<RemoteControlConfig, 'pinnedWorkIds'>,
  workId: string
): boolean {
  const needle = (workId || '').trim().toLowerCase();
  if (!needle) return false;
  return config.pinnedWorkIds.some(id => id.trim().toLowerCase() === needle);
}

export function isServerDisabled(
  config: Pick<RemoteControlConfig, 'disabledServers'>,
  serverLabelOrUrl: string
): boolean {
  const haystack = (serverLabelOrUrl || '').trim().toLowerCase();
  if (!haystack) return false;
  return config.disabledServers.some(token => {
    const clean = token.trim().toLowerCase();
    return clean.length > 0 && haystack.includes(clean);
  });
}

export function getServerPriorityRank(
  config: Pick<RemoteControlConfig, 'serverPriorityOrder'>,
  serverLabelOrUrl: string
): number {
  const haystack = (serverLabelOrUrl || '').trim().toLowerCase();
  if (!haystack || config.serverPriorityOrder.length === 0) return Number.MAX_SAFE_INTEGER;
  for (let i = 0; i < config.serverPriorityOrder.length; i++) {
    const token = config.serverPriorityOrder[i].trim().toLowerCase();
    if (token && haystack.includes(token)) return i;
  }
  return Number.MAX_SAFE_INTEGER;
}

export function shouldShowBroadcast(
  config: BroadcastNotificationConfig | null | undefined,
  currentPlatform: 'web' | 'android',
  dismissedIds: string[]
): boolean {
  if (!config || !config.enabled) return false;
  if (!config.broadcastId || (!config.title.trim() && !config.message.trim())) return false;
  if (config.targetPlatform !== 'all' && config.targetPlatform !== currentPlatform) {
    return false;
  }
  return !dismissedIds.includes(config.broadcastId);
}

export function normalizeServerKey(raw: string): { serverId: string; serverName: string } {
  const cleanName = (raw || '')
    .replace(/[\r\n]/g, ' ')
    .trim()
    .slice(0, 80);
  const fallback = cleanName || 'inconnu';
  const id = fallback
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 64);
  return {
    serverId: id || 'inconnu',
    serverName: fallback
  };
}
