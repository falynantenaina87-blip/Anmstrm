import assert from 'node:assert/strict';
import test from 'node:test';
import {
  DEFAULT_BROADCAST_CONFIG,
  DEFAULT_REMOTE_CONTROL_CONFIG,
  getServerPriorityRank,
  isServerDisabled,
  isVisitorBlocked,
  isWorkHidden,
  isWorkPinned,
  normalizeServerKey,
  parseBoundedTokenList,
  sanitizeHttpsUrl,
  shouldShowBroadcast
} from './remoteControlLogic.ts';

test('sanitizeHttpsUrl accepts only valid https URLs and rejects http/javascript', () => {
  assert.equal(sanitizeHttpsUrl('https://example.com/path'), 'https://example.com/path');
  assert.equal(sanitizeHttpsUrl('http://example.com'), '');
  assert.equal(sanitizeHttpsUrl('javascript:alert(1)'), '');
  assert.equal(sanitizeHttpsUrl(''), '');
});

test('parseBoundedTokenList trims, deduplicates, lowercases optionally, and caps size', () => {
  assert.deepEqual(
    parseBoundedTokenList('VOE, sibnet\nvoe; sendvid, extra', 3, 20, true),
    ['voe', 'sibnet', 'sendvid']
  );
  assert.deepEqual(
    parseBoundedTokenList('vis_abc, vis_def\nvis_abc', 5, 40, false),
    ['vis_abc', 'vis_def']
  );
});

test('isVisitorBlocked, isWorkHidden, and isWorkPinned match accurately', () => {
  const cfg = {
    ...DEFAULT_REMOTE_CONTROL_CONFIG,
    blockedVisitorIds: ['vis_spammer_123456'],
    hiddenWorkIds: ['anime::broken_show'],
    pinnedWorkIds: ['anime::solo_leveling']
  };
  assert.equal(isVisitorBlocked(cfg, 'vis_spammer_123456'), true);
  assert.equal(isVisitorBlocked(cfg, 'vis_normal_123456'), false);
  assert.equal(isWorkHidden(cfg, 'ANIME::BROKEN_SHOW'), true);
  assert.equal(isWorkPinned(cfg, 'anime::solo_leveling'), true);
});

test('isServerDisabled and getServerPriorityRank evaluate server names and URLs', () => {
  const cfg = {
    ...DEFAULT_REMOTE_CONTROL_CONFIG,
    disabledServers: ['sibnet'],
    serverPriorityOrder: ['voe', 'sendvid']
  };
  assert.equal(isServerDisabled(cfg, 'https://video.sibnet.ru/shell.php'), true);
  assert.equal(isServerDisabled(cfg, 'VOE HD'), false);
  assert.equal(getServerPriorityRank(cfg, 'VOE 1080p'), 0);
  assert.equal(getServerPriorityRank(cfg, 'SendVid'), 1);
  assert.ok(getServerPriorityRank(cfg, 'UnknownHost') > 100);
});

test('shouldShowBroadcast respects enabled flag, target platform, and dismissed IDs', () => {
  const broadcast = {
    ...DEFAULT_BROADCAST_CONFIG,
    broadcastId: 'bc_2026_12_26',
    enabled: true,
    title: 'Nouvelle sortie',
    message: 'Un nouvel épisode est dispo !',
    targetPlatform: 'web' as const
  };
  assert.equal(shouldShowBroadcast(broadcast, 'web', []), true);
  assert.equal(shouldShowBroadcast(broadcast, 'android', []), false);
  assert.equal(shouldShowBroadcast(broadcast, 'web', ['bc_2026_12_26']), false);
  assert.equal(
    shouldShowBroadcast({ ...broadcast, enabled: false }, 'web', []),
    false
  );
});

test('normalizeServerKey creates Firestore-safe serverId', () => {
  assert.deepEqual(normalizeServerKey('VOE / Embed HD'), {
    serverId: 'voe_embed_hd',
    serverName: 'VOE / Embed HD'
  });
});
