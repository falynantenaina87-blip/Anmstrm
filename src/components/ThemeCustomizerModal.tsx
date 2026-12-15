import React, { useEffect } from 'react';
import { Check, Palette, RotateCcw, Sparkles, X } from 'lucide-react';
import {
  APP_THEME_PRESETS,
  AppThemeColors,
  DEFAULT_THEME_COLORS,
  normalizeHexColor,
  resolveThemeTokens,
  StoredThemeConfig
} from '../utils/themeStore';

interface ThemeCustomizerModalProps {
  isOpen: boolean;
  themeConfig: StoredThemeConfig;
  onUpdateColors: (colors: AppThemeColors) => void;
  onReset: () => void;
  onClose: () => void;
}

const COLOR_SLOTS: Array<{
  key: keyof AppThemeColors;
  label: string;
  hint: string;
}> = [
  {
    key: 'bg',
    label: 'Fond principal',
    hint: 'Arrière-plan de l’app'
  },
  {
    key: 'surface',
    label: 'Surfaces & barres',
    hint: 'En-tête, cartes et menus'
  },
  {
    key: 'accent',
    label: 'Couleur d’accent',
    hint: 'Boutons et onglet actif'
  },
  {
    key: 'gold',
    label: 'Icônes & titres',
    hint: 'Logo, icônes et repères'
  }
];

export const ThemeCustomizerModal: React.FC<ThemeCustomizerModalProps> = ({
  isOpen,
  themeConfig,
  onUpdateColors,
  onReset,
  onClose
}) => {
  useEffect(() => {
    if (!isOpen) return;
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const currentColors = themeConfig.colors;
  const resolved = resolveThemeTokens(currentColors);
  const isDefault =
    currentColors.bg === DEFAULT_THEME_COLORS.bg &&
    currentColors.surface === DEFAULT_THEME_COLORS.surface &&
    currentColors.accent === DEFAULT_THEME_COLORS.accent &&
    currentColors.gold === DEFAULT_THEME_COLORS.gold;

  const handleSlotChange = (key: keyof AppThemeColors, rawValue: string) => {
    const nextHex = normalizeHexColor(rawValue, currentColors[key]);
    onUpdateColors({
      ...currentColors,
      [key]: nextHex
    });
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="theme-customizer-title"
      className="fixed inset-0 z-50 flex items-center justify-center p-3 sm:p-4 bg-black/75 backdrop-blur-md overflow-y-auto"
      onClick={e => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="w-full max-w-xl bg-[var(--as-surface-muted)] border border-white/15 rounded-3xl shadow-2xl overflow-hidden my-auto text-[var(--as-surface-text)]">
        {/* Header */}
        <div className="px-4 sm:px-6 py-3.5 sm:py-4 bg-[var(--as-surface)] border-b border-white/10 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-full bg-[var(--as-gold)]/15 text-[var(--as-gold)] flex items-center justify-center shrink-0">
              <Palette className="w-5 h-5" />
            </div>
            <div className="min-w-0">
              <h2
                id="theme-customizer-title"
                className="font-display text-base sm:text-lg font-extrabold text-[var(--as-surface-text)] leading-tight"
              >
                Couleurs de l’application
              </h2>
              <p className="text-xs text-[var(--as-surface-text)]/70 leading-snug mt-0.5">
                Thèmes prédéfinis ou palette sur mesure
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer la personnalisation des couleurs"
            className="w-10 h-10 rounded-full text-[var(--as-surface-text)]/75 hover:text-[var(--as-surface-text)] hover:bg-white/10 flex items-center justify-center transition-colors cursor-pointer shrink-0"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Body */}
        <div className="p-4 sm:p-6 space-y-4 sm:space-y-5 max-h-[78vh] overflow-y-auto">
          {/* Live mini-preview */}
          <div
            aria-label="Aperçu du thème"
            className="rounded-2xl border border-white/15 overflow-hidden shadow-inner"
            style={{ backgroundColor: resolved.bg, color: resolved.textOnBg }}
          >
            <div
              className="px-4 py-2.5 flex items-center justify-between border-b border-black/20"
              style={{ backgroundColor: resolved.surface, color: resolved.textOnSurface }}
            >
              <span
                className="font-display text-xs font-black italic tracking-wider"
                style={{ color: resolved.gold }}
              >
                ANIMESTREAM
              </span>
              <span className="inline-flex items-center gap-1.5 text-[11px] font-semibold opacity-85">
                <Sparkles className="w-3.5 h-3.5" style={{ color: resolved.gold }} />
                Aperçu en direct
              </span>
            </div>

            <div className="p-4 flex items-center justify-between gap-3 flex-wrap">
              <div className="flex items-center gap-2">
                <span
                  className="px-3 py-1.5 rounded-full text-xs font-semibold"
                  style={{ backgroundColor: resolved.accent, color: resolved.textOnAccent }}
                >
                  Découvrir
                </span>
                <span
                  className="px-3 py-1.5 rounded-full text-xs font-medium"
                  style={{ backgroundColor: resolved.pill, color: resolved.textOnSurface }}
                >
                  Populaire
                </span>
              </div>
              <span
                className="px-3 py-1.5 rounded-full text-xs font-bold"
                style={{ backgroundColor: resolved.gold, color: resolved.textOnGold }}
              >
                Action
              </span>
            </div>
          </div>

          {/* Curated Presets */}
          <div className="space-y-2">
            <h3 className="font-display text-sm font-bold text-[var(--as-surface-text)]">
              Thèmes prédéfinis
            </h3>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
              {APP_THEME_PRESETS.map(preset => {
                const isSelected = themeConfig.presetId === preset.id;
                return (
                  <button
                    key={preset.id}
                    type="button"
                    onClick={() => onUpdateColors(preset.colors)}
                    aria-pressed={isSelected}
                    className={`text-left p-2.5 sm:p-3 rounded-2xl border transition-all cursor-pointer flex items-center justify-between gap-3 ${
                      isSelected
                        ? 'bg-[var(--as-surface)] border-[var(--as-gold)] shadow-md'
                        : 'bg-[var(--as-surface)]/70 border-white/10 hover:border-white/25 hover:bg-[var(--as-surface)]'
                    }`}
                  >
                    <div className="min-w-0">
                      <div className="flex items-center gap-1.5">
                        <span className="font-display text-sm font-bold text-[var(--as-surface-text)] truncate">
                          {preset.name}
                        </span>
                        {isSelected && (
                          <Check className="w-4 h-4 text-[var(--as-gold)] shrink-0" />
                        )}
                      </div>
                      <p className="text-[11px] text-[var(--as-surface-text)]/70 leading-snug mt-0.5">
                        {preset.description}
                      </p>
                    </div>

                    <div className="flex items-center -space-x-1.5 shrink-0" aria-hidden="true">
                      {[
                        preset.colors.bg,
                        preset.colors.surface,
                        preset.colors.accent,
                        preset.colors.gold
                      ].map((hex, i) => (
                        <span
                          key={`${preset.id}-sw-${i}`}
                          className="w-5 h-5 rounded-full border border-white/25 shadow-sm"
                          style={{ backgroundColor: hex }}
                        />
                      ))}
                    </div>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Custom Color Pickers */}
          <div className="space-y-2">
            <div className="flex items-center justify-between gap-2">
              <h3 className="font-display text-sm font-bold text-[var(--as-surface-text)]">
                Couleurs personnalisées
              </h3>
              {themeConfig.presetId === 'custom' && (
                <span className="text-[11px] font-semibold text-[var(--as-gold)]">
                  Palette sur mesure
                </span>
              )}
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              {COLOR_SLOTS.map(slot => {
                const value = currentColors[slot.key];
                const inputId = `theme-color-${slot.key}`;
                return (
                  <div
                    key={slot.key}
                    className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-3 flex items-center justify-between gap-3"
                  >
                    <div className="min-w-0">
                      <label
                        htmlFor={inputId}
                        className="block text-xs font-bold text-[var(--as-surface-text)] cursor-pointer"
                      >
                        {slot.label}
                      </label>
                      <p className="text-[11px] text-[var(--as-surface-text)]/70 leading-snug mt-0.5">
                        {slot.hint}
                      </p>
                      <span className="inline-block mt-1 font-mono text-[11px] text-[var(--as-gold)] tabular-nums">
                        {value}
                      </span>
                    </div>

                    <input
                      id={inputId}
                      type="color"
                      aria-label={`Choisir ${slot.label}`}
                      value={value}
                      onChange={e => handleSlotChange(slot.key, e.target.value)}
                      className="w-11 h-11 rounded-xl border border-white/20 bg-transparent cursor-pointer shrink-0 p-0.5"
                    />
                  </div>
                );
              })}
            </div>
          </div>
        </div>

        {/* Footer */}
        <div className="px-4 sm:px-6 py-3.5 sm:py-4 bg-[var(--as-surface)] border-t border-white/10 flex flex-wrap items-center justify-between gap-3">
          <button
            type="button"
            onClick={onReset}
            disabled={isDefault}
            className="min-h-[40px] px-4 rounded-full bg-[var(--as-surface-muted)] hover:bg-white/10 border border-white/15 text-xs font-semibold text-[var(--as-surface-text)]/85 disabled:opacity-45 inline-flex items-center gap-1.5 transition-colors cursor-pointer disabled:cursor-default"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            <span>Réinitialiser</span>
          </button>

          <button
            type="button"
            onClick={onClose}
            className="min-h-[40px] px-6 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-bold transition-colors cursor-pointer"
          >
            Appliquer
          </button>
        </div>
      </div>
    </div>
  );
};
