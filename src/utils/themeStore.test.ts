import test from 'node:test';
import assert from 'node:assert/strict';
import {
  APP_THEME_PRESETS,
  DEFAULT_THEME_COLORS,
  findMatchingPresetId,
  loadThemeConfig,
  normalizeHexColor,
  pickContrastText,
  resolveThemeTokens,
  saveThemeConfig,
  THEME_STORAGE_KEY
} from './themeStore';

function installMockLocalStorage() {
  const map = new Map<string, string>();
  (globalThis as unknown as { localStorage: Storage }).localStorage = {
    get length() {
      return map.size;
    },
    clear() {
      map.clear();
    },
    getItem(key: string) {
      return map.has(key) ? map.get(key)! : null;
    },
    key(index: number) {
      return Array.from(map.keys())[index] ?? null;
    },
    removeItem(key: string) {
      map.delete(key);
    },
    setItem(key: string, value: string) {
      map.set(key, String(value));
    }
  };
  return map;
}

test('normalizeHexColor validates 3-digit, 6-digit, and invalid values cleanly', () => {
  assert.equal(normalizeHexColor('#abc', '#000000'), '#AABBCC');
  assert.equal(normalizeHexColor('3a2338', '#000000'), '#3A2338');
  assert.equal(normalizeHexColor('not-a-color', '#585776'), '#585776');
});

test('resolveThemeTokens preserves exact Animstream default hex palette', () => {
  const tokens = resolveThemeTokens(DEFAULT_THEME_COLORS);
  assert.equal(tokens.bg, '#585776');
  assert.equal(tokens.surface, '#3A2338');
  assert.equal(tokens.surfaceMuted, '#2B192A');
  assert.equal(tokens.pill, '#3D243A');
  assert.equal(tokens.pillHover, '#4B2D47');
  assert.equal(tokens.accent, '#5F222A');
  assert.equal(tokens.accentHover, '#7A2B36');
  assert.equal(tokens.gold, '#EAB84B');
});

test('resolveThemeTokens computes accessible contrast text for dark and light custom colors', () => {
  assert.equal(pickContrastText('#111827'), '#FFFFFF');
  assert.equal(pickContrastText('#F8FAFC'), '#14111A');

  const customTokens = resolveThemeTokens({
    bg: '#F1F5F9',
    surface: '#FFFFFF',
    accent: '#2563EB',
    gold: '#FACC15'
  });
  assert.equal(customTokens.textOnBg, '#14111A');
  assert.equal(customTokens.textOnSurface, '#14111A');
  assert.equal(customTokens.textOnAccent, '#FFFFFF');
  assert.equal(customTokens.textOnGold, '#14111A');
});

test('findMatchingPresetId identifies known presets and custom overrides', () => {
  const cobalt = APP_THEME_PRESETS.find(p => p.id === 'midnight-cobalt')!;
  assert.equal(findMatchingPresetId(cobalt.colors), 'midnight-cobalt');
  assert.equal(
    findMatchingPresetId({ ...cobalt.colors, accent: '#123456' }),
    'custom'
  );
});

test('saveThemeConfig and loadThemeConfig round-trip custom and preset themes in localStorage', () => {
  const store = installMockLocalStorage();
  const saved = saveThemeConfig({
    presetId: 'emerald-night',
    colors: APP_THEME_PRESETS.find(p => p.id === 'emerald-night')!.colors
  });
  assert.equal(saved.presetId, 'emerald-night');
  assert.ok(store.has(THEME_STORAGE_KEY));

  const loaded = loadThemeConfig();
  assert.equal(loaded.presetId, 'emerald-night');
  assert.equal(loaded.colors.accent, '#059669');
});
