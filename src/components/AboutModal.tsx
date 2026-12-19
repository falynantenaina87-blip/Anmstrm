import React, { useEffect, useState } from 'react';
import {
  ExternalLink,
  HeartHandshake,
  Info,
  Loader2,
  Mail,
  Palette,
  ShieldCheck,
  Star,
  X
} from 'lucide-react';
import {
  AboutContactConfig,
  DEFAULT_ABOUT_CONTACT,
  DEFAULT_MONETIZATION,
  fetchAboutContactConfig,
  fetchMonetizationConfig,
  MonetizationConfig
} from '../services/communityService';
import { fetchPublishedRating } from '../services/analyticsService';
import {
  DEFAULT_PUBLISHED_RATING,
  formatAverageScore,
  PublishedRatingConfig
} from '../utils/analyticsLogic';
import { hasDonateInfo } from '../utils/appConfigHelpers';

interface AboutModalProps {
  isOpen: boolean;
  onClose: () => void;
  onOpenThemeCustomizer: () => void;
  visitorLabel: string;
  versionButtonRef: React.RefObject<HTMLButtonElement | null>;
  onVersionClick: () => void;
}

export const AboutModal: React.FC<AboutModalProps> = ({
  isOpen,
  onClose,
  onOpenThemeCustomizer,
  visitorLabel,
  versionButtonRef,
  onVersionClick
}) => {
  const [about, setAbout] = useState<AboutContactConfig>(DEFAULT_ABOUT_CONTACT);
  const [monetization, setMonetization] = useState<MonetizationConfig>(DEFAULT_MONETIZATION);
  const [publishedRating, setPublishedRating] = useState<PublishedRatingConfig>(
    DEFAULT_PUBLISHED_RATING
  );
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (!isOpen) return;
    let active = true;
    setLoading(true);
    Promise.all([fetchAboutContactConfig(), fetchMonetizationConfig(), fetchPublishedRating()])
      .then(([aboutCfg, moneyCfg, ratingCfg]) => {
        if (!active) return;
        setAbout(aboutCfg);
        setMonetization(moneyCfg);
        setPublishedRating(ratingCfg);
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handleKey);
    return () => {
      active = false;
      window.removeEventListener('keydown', handleKey);
    };
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const showDonateSection = hasDonateInfo(monetization);

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="about-modal-title"
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-md overflow-y-auto"
      onClick={e => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="w-full max-w-lg bg-[var(--as-surface-muted)] border border-white/15 rounded-3xl shadow-2xl overflow-hidden my-auto">
        <div className="px-6 py-4 bg-[var(--as-surface)] border-b border-white/10 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-full bg-[var(--as-gold)]/15 text-[var(--as-gold)] flex items-center justify-center shrink-0">
              <Info className="w-5 h-5" />
            </div>
            <div>
              <h2 id="about-modal-title" className="font-display text-lg font-extrabold text-white">
                {about.appTitle}
              </h2>
              <p className="text-xs text-white/70">Informations & préférences</p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer"
            className="w-10 h-10 rounded-full text-white/75 hover:text-white hover:bg-white/10 flex items-center justify-center transition-colors cursor-pointer"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="p-6 space-y-5 max-h-[75vh] overflow-y-auto">
          {loading ? (
            <div className="py-8 flex items-center justify-center gap-2 text-sm text-white/75">
              <Loader2 className="w-4 h-4 animate-spin text-[var(--as-gold)]" />
              <span>Chargement…</span>
            </div>
          ) : (
            <>
              <div className="space-y-2">
                <p className="text-sm text-white/90 leading-relaxed whitespace-pre-line">
                  {about.aboutDescription}
                </p>
                {about.developerNote && (
                  <p className="text-xs text-[var(--as-gold)] font-medium">{about.developerNote}</p>
                )}
              </div>

              {publishedRating.enabled && publishedRating.totalRatings > 0 && (
                <div className="bg-[var(--as-surface)] border border-[var(--as-gold)]/25 rounded-2xl p-4 space-y-2">
                  <div className="flex items-center justify-between gap-3">
                    <div className="flex items-center gap-2">
                      <span className="font-display text-2xl font-extrabold text-white tabular-nums">
                        {formatAverageScore(publishedRating.averageRating)}
                      </span>
                      <span className="text-xs text-white/55 font-semibold">/ 5</span>
                    </div>
                    <div className="text-right">
                      <div className="flex items-center justify-end gap-0.5">
                        {[1, 2, 3, 4, 5].map(n => (
                          <Star
                            key={n}
                            className={`w-3.5 h-3.5 ${
                              n <= Math.round(publishedRating.averageRating)
                                ? 'text-[var(--as-gold)] fill-[var(--as-gold)]'
                                : 'text-white/20'
                            }`}
                          />
                        ))}
                      </div>
                      <p className="text-[11px] text-white/60 tabular-nums mt-0.5">
                        Note publiée · {publishedRating.totalRatings} avis
                      </p>
                    </div>
                  </div>
                  {publishedRating.message && (
                    <p className="text-xs text-white/80 leading-relaxed">
                      {publishedRating.message}
                    </p>
                  )}
                </div>
              )}

              {/* Appearance / Color Customization Card */}
              <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 flex items-center justify-between gap-3">
                <div className="min-w-0">
                  <h3 className="font-display text-sm font-bold text-white flex items-center gap-2">
                    <Palette className="w-4 h-4 text-[var(--as-gold)] shrink-0" />
                    <span>Apparence</span>
                  </h3>
                  <p className="text-xs text-white/75 mt-0.5">
                    Personnaliser les couleurs de l’application
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => {
                    onClose();
                    onOpenThemeCustomizer();
                  }}
                  className="px-4 py-2 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer"
                >
                  Couleurs
                </button>
              </div>

              {(about.contactEmail || about.contactUrl) && (
                <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-3">
                  <h3 className="font-display text-sm font-bold text-white">
                    {about.contactLabel || 'Nous contacter'}
                  </h3>
                  {about.availabilityNote && (
                    <p className="text-xs text-white/75">{about.availabilityNote}</p>
                  )}
                  <div className="flex flex-wrap gap-2.5">
                    {about.contactEmail && (
                      <a
                        href={`mailto:${about.contactEmail}`}
                        className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold transition-colors"
                      >
                        <Mail className="w-3.5 h-3.5" />
                        <span>{about.contactEmail}</span>
                      </a>
                    )}
                    {about.contactUrl && (
                      <a
                        href={about.contactUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-white/10 hover:bg-white/20 text-white text-xs font-semibold transition-colors"
                      >
                        <ExternalLink className="w-3.5 h-3.5" />
                        <span>Ouvrir le lien</span>
                      </a>
                    )}
                  </div>
                </div>
              )}

              {showDonateSection && (
                <div className="bg-[var(--as-surface)] border border-[var(--as-gold)]/30 rounded-2xl p-4 space-y-2.5">
                  <div className="flex items-center gap-2 text-[var(--as-gold)] font-display text-sm font-bold">
                    <HeartHandshake className="w-4 h-4" />
                    <span>Soutenir le projet</span>
                  </div>
                  {monetization.supportMessage && (
                    <p className="text-xs text-white/85 leading-relaxed">
                      {monetization.supportMessage}
                    </p>
                  )}
                  {monetization.binancePayId && (
                    <p className="text-xs text-white/80 font-mono">
                      Binance Pay ID : <span className="text-white font-semibold">{monetization.binancePayId}</span>
                    </p>
                  )}
                  {monetization.usdtAddress && (
                    <p className="text-xs text-white/80 font-mono break-all">
                      USDT ({monetization.usdtNetwork}) :{' '}
                      <span className="text-white font-semibold">{monetization.usdtAddress}</span>
                    </p>
                  )}
                  {monetization.donateLinkUrl && (
                    <a
                      href={monetization.donateLinkUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-[var(--as-gold)] text-[var(--as-gold-text)] text-xs font-bold hover:brightness-105 transition-all"
                    >
                      <ExternalLink className="w-3.5 h-3.5" />
                      <span>{monetization.donateLinkLabel || 'Soutenir en ligne'}</span>
                    </a>
                  )}
                </div>
              )}

              <div className="pt-2 border-t border-white/10 flex flex-wrap items-center justify-between gap-2 text-xs text-white/70">
                <div className="flex items-center gap-1.5">
                  <ShieldCheck className="w-4 h-4 text-[var(--as-gold)]" />
                  <span>
                    Session : <strong className="text-white">{visitorLabel}</strong>
                  </span>
                </div>

                <button
                  ref={versionButtonRef}
                  type="button"
                  onClick={onVersionClick}
                  className="text-xs font-mono text-white/65 hover:text-white/90 bg-transparent border-0 p-1 cursor-default select-none focus:outline-none"
                >
                  v{__APP_VERSION__}
                </button>
              </div>
            </>
          )}
        </div>
      </div>
    </div>
  );
};
