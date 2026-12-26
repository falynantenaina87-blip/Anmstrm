export interface AppThemeColors {
  bg: string;
  surface: string;
  accent: string;
  gold: string;
}

export interface AppThemePreset {
  id: string;
  name: string;
  description: string;
  colors: AppThemeColors;
}

export interface StoredThemeConfig {
  presetId: string;
  colors: AppThemeColors;
}

export interface ResolvedThemeTokens extends AppThemeColors {
  surfaceMuted: string;
  pill: string;
  pillHover: string;
  accentHover: string;
  searchBg: string;
  searchBorder: string;
  textOnBg: string;
  textOnSurface: string;
  textOnAccent: string;
  textOnGold: string;
  backdropFade: string;
}

export const THEME_STORAGE_KEY = 'animstream_theme_config_v1';

export const DEFAULT_THEME_COLORS: AppThemeColors = {
  bg: '#585776',
  surface: '#3A2338',
  accent: '#5F222A',
  gold: '#EAB84B'
};

export const APP_THEME_PRESETS: AppThemePreset[] = [
  {
    id: 'default-plum',
    name: 'Prune & Or',
    description: 'Thème officiel Animstream',
    colors: { ...DEFAULT_THEME_COLORS }
  },
  {
    id: 'midnight-cobalt',
    name: 'Océan Cobalt',
    description: 'Bleu nuit & ciel électrique',
    colors: {
      bg: '#131C31',
      surface: '#1D2944',
      accent: '#2563EB',
      gold: '#38BDF8'
    }
  },
  {
    id: 'emerald-night',
    name: 'Nuit Émeraude',
    description: 'Vert forêt & menthe dorée',
    colors: {
      bg: '#122623',
      surface: '#193530',
      accent: '#059669',
      gold: '#34D399'
    }
  },
  {
    id: 'crimson-noir',
    name: 'Carmin Nocturne',
    description: 'Bordeaux sombre & ambre vif',
    colors: {
      bg: '#23141A',
      surface: '#331A22',
      accent: '#BE123C',
      gold: '#FBBF24'
    }
  },
  {
    id: 'amethyst-dusk',
    name: 'Améthyste',
    description: 'Violet crépuscule & or doux',
    colors: {
      bg: '#201936',
      surface: '#2E224C',
      accent: '#7C3AED',
      gold: '#F59E0B'
    }
  },
  {
    id: 'oled-obsidian',
    name: 'Noir OLED',
    description: 'Contraste profond & or pur',
    colors: {
      bg: '#09090D',
      surface: '#16161D',
      accent: '#B45309',
      gold: '#FACC15'
    }
  },
  {
    id: 'icon-crimson',
    name: 'Obsidienne & Carmin',
    description: 'Style officiel de l’icône',
    colors: {
      bg: '#0B0C10',
      surface: '#15171F',
      accent: '#E11D48',
      gold: '#FB7185'
    }
  }
];

export function normalizeHexColor(raw: unknown, fallback: string): string {
  if (typeof raw !== 'string') return fallback;
  const trimmed = raw.trim().toUpperCase();
  const match6 = /^#?([0-9A-F]{6})$/.exec(trimmed);
  if (match6) return `#${match6[1]}`;
  const match3 = /^#?([0-9A-F]{3})$/.exec(trimmed);
  if (match3) {
    const [r, g, b] = match3[1].split('');
    return `#${r}${r}${g}${g}${b}${b}`;
  }
  return fallback;
}

export function hexToRgb(hex: string): [number, number, number] {
  const clean = normalizeHexColor(hex, '#000000').slice(1);
  const num = parseInt(clean, 16);
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
}

export function rgbToHex(r: number, g: number, b: number): string {
  const clamp = (v: number) => Math.max(0, Math.min(255, Math.round(v)));
  return (
    '#' +
    [clamp(r), clamp(g), clamp(b)]
      .map(v => v.toString(16).padStart(2, '0').toUpperCase())
      .join('')
  );
}

export function mixHexColors(hexA: string, hexB: string, ratioB: number): string {
  const t = Math.max(0, Math.min(1, ratioB));
  const [r1, g1, b1] = hexToRgb(hexA);
  const [r2, g2, b2] = hexToRgb(hexB);
  return rgbToHex(r1 + (r2 - r1) * t, g1 + (g2 - g1) * t, b1 + (b2 - b1) * t);
}

export function relativeLuminance(hex: string): number {
  const [r, g, b] = hexToRgb(hex).map(channel => {
    const s = channel / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function pickContrastText(bgHex: string): string {
  return relativeLuminance(bgHex) > 0.42 ? '#14111A' : '#FFFFFF';
}

export function hexWithAlpha(hex: string, alpha: number): string {
  const [r, g, b] = hexToRgb(hex);
  const a = Math.max(0, Math.min(1, alpha));
  return `rgba(${r}, ${g}, ${b}, ${a})`;
}

export function resolveThemeTokens(colors: AppThemeColors): ResolvedThemeTokens {
  const bg = normalizeHexColor(colors.bg, DEFAULT_THEME_COLORS.bg);
  const surface = normalizeHexColor(colors.surface, DEFAULT_THEME_COLORS.surface);
  const accent = normalizeHexColor(colors.accent, DEFAULT_THEME_COLORS.accent);
  const gold = normalizeHexColor(colors.gold, DEFAULT_THEME_COLORS.gold);

  const isDefault =
    bg === DEFAULT_THEME_COLORS.bg &&
    surface === DEFAULT_THEME_COLORS.surface &&
    accent === DEFAULT_THEME_COLORS.accent &&
    gold === DEFAULT_THEME_COLORS.gold;

  if (isDefault) {
    return {
      bg,
      surface,
      accent,
      gold,
      surfaceMuted: '#2B192A',
      pill: '#3D243A',
      pillHover: '#4B2D47',
      accentHover: '#7A2B36',
      searchBg: 'rgba(108, 107, 138, 0.55)',
      searchBorder: '#362034',
      textOnBg: '#FFFFFF',
      textOnSurface: '#FFFFFF',
      textOnAccent: '#FFFFFF',
      textOnGold: '#2B192A',
      backdropFade: '#1F1220'
    };
  }

  const surfaceIsLight = relativeLuminance(surface) > 0.42;
  const bgIsLight = relativeLuminance(bg) > 0.42;

  return {
    bg,
    surface,
    accent,
    gold,
    surfaceMuted: surfaceIsLight
      ? mixHexColors(surface, '#000000', 0.1)
      : mixHexColors(surface, '#000000', 0.25),
    pill: surfaceIsLight
      ? mixHexColors(surface, '#000000', 0.05)
      : mixHexColors(surface, '#FFFFFF', 0.04),
    pillHover: surfaceIsLight
      ? mixHexColors(surface, '#000000', 0.12)
      : mixHexColors(surface, '#FFFFFF', 0.12),
    accentHover: mixHexColors(accent, '#FFFFFF', 0.18),
    searchBg: hexWithAlpha(
      bgIsLight ? mixHexColors(bg, '#000000', 0.08) : mixHexColors(bg, '#FFFFFF', 0.12),
      0.6
    ),
    searchBorder: mixHexColors(surface, '#000000', 0.1),
    textOnBg: pickContrastText(bg),
    textOnSurface: pickContrastText(surface),
    textOnAccent: pickContrastText(accent),
    textOnGold: pickContrastText(gold),
    backdropFade: mixHexColors(surface, '#000000', 0.42)
  };
}

export function findMatchingPresetId(colors: AppThemeColors): string {
  const normalized: AppThemeColors = {
    bg: normalizeHexColor(colors.bg, DEFAULT_THEME_COLORS.bg),
    surface: normalizeHexColor(colors.surface, DEFAULT_THEME_COLORS.surface),
    accent: normalizeHexColor(colors.accent, DEFAULT_THEME_COLORS.accent),
    gold: normalizeHexColor(colors.gold, DEFAULT_THEME_COLORS.gold)
  };
  const found = APP_THEME_PRESETS.find(
    p =>
      p.colors.bg === normalized.bg &&
      p.colors.surface === normalized.surface &&
      p.colors.accent === normalized.accent &&
      p.colors.gold === normalized.gold
  );
  return found ? found.id : 'custom';
}

export function loadThemeConfig(): StoredThemeConfig {
  try {
    const raw = localStorage.getItem(THEME_STORAGE_KEY);
    if (!raw) {
      return {
        presetId: 'default-plum',
        colors: { ...DEFAULT_THEME_COLORS }
      };
    }
    const parsed = JSON.parse(raw) as Partial<StoredThemeConfig>;
    const colors: AppThemeColors = {
      bg: normalizeHexColor(parsed.colors?.bg, DEFAULT_THEME_COLORS.bg),
      surface: normalizeHexColor(parsed.colors?.surface, DEFAULT_THEME_COLORS.surface),
      accent: normalizeHexColor(parsed.colors?.accent, DEFAULT_THEME_COLORS.accent),
      gold: normalizeHexColor(parsed.colors?.gold, DEFAULT_THEME_COLORS.gold)
    };
    return {
      presetId: findMatchingPresetId(colors),
      colors
    };
  } catch {
    return {
      presetId: 'default-plum',
      colors: { ...DEFAULT_THEME_COLORS }
    };
  }
}

export function saveThemeConfig(config: StoredThemeConfig): StoredThemeConfig {
  const colors: AppThemeColors = {
    bg: normalizeHexColor(config.colors.bg, DEFAULT_THEME_COLORS.bg),
    surface: normalizeHexColor(config.colors.surface, DEFAULT_THEME_COLORS.surface),
    accent: normalizeHexColor(config.colors.accent, DEFAULT_THEME_COLORS.accent),
    gold: normalizeHexColor(config.colors.gold, DEFAULT_THEME_COLORS.gold)
  };
  const clean: StoredThemeConfig = {
    presetId: findMatchingPresetId(colors),
    colors
  };
  try {
    localStorage.setItem(THEME_STORAGE_KEY, JSON.stringify(clean));
  } catch {
    // Ignore storage quota errors
  }
  return clean;
}

export function applyThemeToDocument(colors: AppThemeColors): ResolvedThemeTokens {
  const tokens = resolveThemeTokens(colors);
  if (typeof document !== 'undefined') {
    const root = document.documentElement;
    root.style.setProperty('--as-bg', tokens.bg);
    root.style.setProperty('--as-surface', tokens.surface);
    root.style.setProperty('--as-surface-muted', tokens.surfaceMuted);
    root.style.setProperty('--as-pill', tokens.pill);
    root.style.setProperty('--as-pill-hover', tokens.pillHover);
    root.style.setProperty('--as-accent', tokens.accent);
    root.style.setProperty('--as-accent-hover', tokens.accentHover);
    root.style.setProperty('--as-gold', tokens.gold);
    root.style.setProperty('--as-search-bg', tokens.searchBg);
    root.style.setProperty('--as-search-border', tokens.searchBorder);
    root.style.setProperty('--as-text', tokens.textOnBg);
    root.style.setProperty('--as-surface-text', tokens.textOnSurface);
    root.style.setProperty('--as-accent-text', tokens.textOnAccent);
    root.style.setProperty('--as-gold-text', tokens.textOnGold);
    root.style.setProperty('--as-backdrop-fade', tokens.backdropFade);

    const themeMeta = document.querySelector('meta[name="theme-color"]');
    if (themeMeta) {
      themeMeta.setAttribute('content', tokens.surface);
    }
  }
  return tokens;
}
