import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  clearAdminCache,
  getAdminCacheSnapshot,
  isAdminCacheFresh,
  isAdminEmail,
  loadAdminCacheWithDedupe,
  updateAdminCache
} from './adminCache';

describe('adminCache', () => {
  it('validates admin email case-insensitively', () => {
    assert.equal(isAdminEmail('julianomail08@gmail.com'), true);
    assert.equal(isAdminEmail('  Julianomail08@Gmail.COM  '), true);
    assert.equal(isAdminEmail('other@example.com'), false);
    assert.equal(isAdminEmail(null), false);
  });

  it('deduplicates concurrent loads and respects cache freshness', async () => {
    clearAdminCache();
    let calls = 0;
    const loader = async () => {
      calls++;
      await new Promise(resolve => setTimeout(resolve, 15));
      return { reports: [], comments: [] };
    };

    const [a, b] = await Promise.all([
      loadAdminCacheWithDedupe(loader, false),
      loadAdminCacheWithDedupe(loader, false)
    ]);
    assert.equal(calls, 1);
    assert.ok(a.loadedAt > 0);
    assert.equal(a.loadedAt, b.loadedAt);
    assert.equal(isAdminCacheFresh(), true);

    // Subsequent non-forced call reuses fresh snapshot
    await loadAdminCacheWithDedupe(loader, false);
    assert.equal(calls, 1);

    // Forced refresh triggers a new call
    await loadAdminCacheWithDedupe(loader, true);
    assert.equal(calls, 2);

    updateAdminCache({ reports: [] });
    assert.equal(getAdminCacheSnapshot().reports.length, 0);
    clearAdminCache();
    assert.equal(isAdminCacheFresh(), false);
  });
});
