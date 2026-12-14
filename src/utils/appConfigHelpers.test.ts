import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DEFAULT_APP_UPDATE_CONFIG,
  DEFAULT_MONETIZATION_CONFIG,
  hasDonateInfo,
  isAppObsolete,
  isAppUpdateAvailable,
  normalizeAdminUpdateConfig
} from './appConfigHelpers';

test('hasDonateInfo is false by default and true whenever donations are enabled', () => {
  assert.equal(hasDonateInfo(DEFAULT_MONETIZATION_CONFIG), false);
  assert.equal(
    hasDonateInfo({ ...DEFAULT_MONETIZATION_CONFIG, enabled: true }),
    true
  );
  assert.equal(
    hasDonateInfo({
      ...DEFAULT_MONETIZATION_CONFIG,
      enabled: false,
      binancePayId: '123456'
    }),
    false
  );
});

test('isAppObsolete blocks older versions and blocks current version even without apkUrl', () => {
  assert.equal(isAppObsolete(DEFAULT_APP_UPDATE_CONFIG, 14), false);

  // Min supported > current (no APK URL needed)
  assert.equal(
    isAppObsolete(
      { ...DEFAULT_APP_UPDATE_CONFIG, minSupportedVersionCode: 15, apkUrl: '' },
      14
    ),
    true
  );

  // forceUpdate + higher target latestVersionCode without APK URL
  assert.equal(
    isAppObsolete(
      {
        ...DEFAULT_APP_UPDATE_CONFIG,
        latestVersionCode: 15,
        minSupportedVersionCode: 1,
        forceUpdate: true,
        apkUrl: ''
      },
      14
    ),
    true
  );
});

test('normalizeAdminUpdateConfig never clamps minSupportedVersionCode down to latestVersionCode', () => {
  const normalized = normalizeAdminUpdateConfig({
    ...DEFAULT_APP_UPDATE_CONFIG,
    latestVersionCode: 1,
    latestVersionName: '1.4.7',
    minSupportedVersionCode: 15,
    apkUrl: '',
    forceUpdate: true
  });

  assert.equal(normalized.minSupportedVersionCode, 15);
  assert.equal(normalized.latestVersionCode, 15);
  assert.equal(isAppObsolete(normalized, 14), true);
  assert.equal(isAppUpdateAvailable(normalized, 14), false);
});

test('isAppUpdateAvailable requires both higher versionCode and HTTPS apkUrl', () => {
  assert.equal(
    isAppUpdateAvailable(
      { ...DEFAULT_APP_UPDATE_CONFIG, latestVersionCode: 15, apkUrl: '' },
      14
    ),
    false
  );
  assert.equal(
    isAppUpdateAvailable(
      {
        ...DEFAULT_APP_UPDATE_CONFIG,
        latestVersionCode: 15,
        apkUrl: 'https://example.supabase.co/storage/v1/object/public/app-updates/app.apk'
      },
      14
    ),
    true
  );
});
