import React, { useEffect, useState } from 'react';
import { ExternalLink, HeartHandshake, Info, Loader2, Mail, ShieldCheck, X } from 'lucide-react';
import {
  AboutContactConfig,
  DEFAULT_ABOUT_CONTACT,
  DEFAULT_MONETIZATION,
  fetchAboutContactConfig,
  fetchMonetizationConfig,
  MonetizationConfig
} from '../services/communityService';

interface AboutModalProps {
  isOpen: boolean;
  onClose: () => void;
  visitorLabel: string;
  versionButtonRef: React.RefObject<HTMLButtonElement | null>;
  onVersionClick: () => void;
}

export const AboutModal: React.FC<AboutModalProps> = ({
  isOpen,
  onClose,
  visitorLabel,
  versionButtonRef,
  onVersionClick
}) => {
  const [about, setAbout] = useState<AboutContactConfig>(DEFAULT_ABOUT_CONTACT);
  const [monetization, setMonetization] = useState<MonetizationConfig>(DEFAULT_MONETIZATION);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (!isOpen) return;
    let active = true;
    setLoading(true);
    Promise.all([fetchAboutContactConfig(), fetchMonetizationConfig()])
      .then(([aboutCfg, moneyCfg]) => {
        if (!active) return;
        setAbout(aboutCfg);
        setMonetization(moneyCfg);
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

  const hasDonateInfo =
    monetization.enabled &&
    Boolean(
      monetization.binancePayId ||
        monetization.usdtAddress ||
        monetization.donateLinkUrl.startsWith('https://')
    );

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
      <div className="w-full max-w-lg bg-[#2B192A] border border-white/15 rounded-3xl shadow-2xl overflow-hidden my-auto">
        <div className="px-6 py-4 bg-[#3A2338] border-b border-white/10 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-full bg-[#EAB84B]/15 text-[#EAB84B] flex items-center justify-center shrink-0">
              <Info className="w-5 h-5" />
            </div>
            <div>
              <h2 id="about-modal-title" className="font-display text-lg font-extrabold text-white">
                {about.appTitle}
              </h2>
              <p className="text-xs text-white/70">Informations & support</p>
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
              <Loader2 className="w-4 h-4 animate-spin text-[#EAB84B]" />
              <span>Chargement…</span>
            </div>
          ) : (
            <>
              <div className="space-y-2">
                <p className="text-sm text-white/90 leading-relaxed whitespace-pre-line">
                  {about.aboutDescription}
                </p>
                {about.developerNote && (
                  <p className="text-xs text-[#EAB84B] font-medium">{about.developerNote}</p>
                )}
              </div>

              {(about.contactEmail || about.contactUrl) && (
                <div className="bg-[#3A2338] border border-white/10 rounded-2xl p-4 space-y-3">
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
                        className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-[#5F222A] hover:bg-[#7A2B36] text-white text-xs font-semibold transition-colors"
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

              {hasDonateInfo && (
                <div className="bg-[#3A2338] border border-[#EAB84B]/30 rounded-2xl p-4 space-y-2.5">
                  <div className="flex items-center gap-2 text-[#EAB84B] font-display text-sm font-bold">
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
                      className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-[#EAB84B] text-[#2B192A] text-xs font-bold hover:brightness-105 transition-all"
                    >
                      <ExternalLink className="w-3.5 h-3.5" />
                      <span>{monetization.donateLinkLabel || 'Soutenir en ligne'}</span>
                    </a>
                  )}
                </div>
              )}

              <div className="pt-2 border-t border-white/10 flex flex-wrap items-center justify-between gap-2 text-xs text-white/70">
                <div className="flex items-center gap-1.5">
                  <ShieldCheck className="w-4 h-4 text-[#EAB84B]" />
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
