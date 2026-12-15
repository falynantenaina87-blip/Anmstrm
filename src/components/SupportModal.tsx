import React, { useEffect, useState } from 'react';
import { Check, Copy, ExternalLink, Heart, X } from 'lucide-react';
import { MonetizationConfig } from '../utils/appConfigHelpers';

interface SupportModalProps {
  isOpen: boolean;
  config: MonetizationConfig;
  onClose: () => void;
}

export const SupportModal: React.FC<SupportModalProps> = ({
  isOpen,
  config,
  onClose
}) => {
  const [copiedField, setCopiedField] = useState<'binance' | 'usdt' | null>(null);

  useEffect(() => {
    if (!isOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const bodyMessage =
    config.supportMessage.trim() ||
    "Animstream est 100% gratuit et sans publicité. Si l'application vous plaît, votre soutien aide à financer les serveurs et les mises à jour.";

  const handleCopy = async (field: 'binance' | 'usdt', value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedField(field);
      window.setTimeout(() => setCopiedField(prev => (prev === field ? null : prev)), 2000);
    } catch {
      // Ignorer si clipboard indisponible
    }
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="support-modal-title"
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-md overflow-y-auto"
      onClick={e => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="w-full max-w-md bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl shadow-2xl overflow-hidden my-auto">
        <div className="px-6 py-4 bg-[var(--as-surface-muted)] border-b border-white/10 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-xl bg-[var(--as-accent)] text-[var(--as-gold)] flex items-center justify-center shrink-0">
              <Heart className="w-5 h-5 fill-[#DC2626] text-[#DC2626]" />
            </div>
            <div>
              <h2 id="support-modal-title" className="font-display text-lg font-extrabold text-[var(--as-surface-text)]">
                Soutenir Animstream
              </h2>
              <p className="text-xs text-[var(--as-surface-text)]/75">100% sans pub · don libre</p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer"
            className="w-10 h-10 rounded-full text-[var(--as-surface-text)]/75 hover:text-[var(--as-surface-text)] hover:bg-white/10 flex items-center justify-center transition-colors cursor-pointer"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="p-6 space-y-3.5">
          <p className="text-sm text-[var(--as-surface-text)]/90 leading-relaxed">{bodyMessage}</p>

          {config.binancePayId && (
            <button
              type="button"
              onClick={() => void handleCopy('binance', config.binancePayId)}
              className="w-full text-left bg-[var(--as-surface-muted)] border border-white/15 hover:border-[var(--as-gold)]/50 rounded-2xl p-3.5 flex items-center justify-between gap-3 transition-colors cursor-pointer"
            >
              <div className="min-w-0">
                <p className="text-[11px] font-bold text-[#F59E0B]">
                  Binance Pay ID (0 frais)
                </p>
                <p className="text-sm font-bold text-[var(--as-surface-text)] font-mono truncate">
                  {config.binancePayId}
                </p>
              </div>
              <span className="inline-flex items-center gap-1 text-xs font-bold text-[var(--as-gold)] shrink-0">
                {copiedField === 'binance' ? (
                  <>
                    <Check className="w-4 h-4 text-emerald-400" />
                    <span>Copié</span>
                  </>
                ) : (
                  <>
                    <Copy className="w-3.5 h-3.5" />
                    <span>Copier</span>
                  </>
                )}
              </span>
            </button>
          )}

          {config.usdtAddress && (
            <button
              type="button"
              onClick={() => void handleCopy('usdt', config.usdtAddress)}
              className="w-full text-left bg-[var(--as-surface-muted)] border border-white/15 hover:border-[var(--as-gold)]/50 rounded-2xl p-3.5 flex items-center justify-between gap-3 transition-colors cursor-pointer"
            >
              <div className="min-w-0">
                <p className="text-[11px] font-bold text-emerald-400">
                  USDT ({config.usdtNetwork})
                </p>
                <p className="text-xs font-semibold text-[var(--as-surface-text)] font-mono break-all">
                  {config.usdtAddress}
                </p>
              </div>
              <span className="inline-flex items-center gap-1 text-xs font-bold text-[var(--as-gold)] shrink-0">
                {copiedField === 'usdt' ? (
                  <>
                    <Check className="w-4 h-4 text-emerald-400" />
                    <span>Copié</span>
                  </>
                ) : (
                  <>
                    <Copy className="w-3.5 h-3.5" />
                    <span>Copier</span>
                  </>
                )}
              </span>
            </button>
          )}

          {config.donateLinkUrl.startsWith('https://') && (
            <a
              href={config.donateLinkUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="w-full h-11 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-sm font-bold inline-flex items-center justify-center gap-2 transition-colors"
            >
              <span>{config.donateLinkLabel || 'Soutenir en ligne'}</span>
              <ExternalLink className="w-4 h-4" />
            </a>
          )}

          <div className="pt-1 flex justify-end">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 rounded-full text-xs font-semibold text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)] hover:bg-white/10 transition-colors cursor-pointer"
            >
              Fermer
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
