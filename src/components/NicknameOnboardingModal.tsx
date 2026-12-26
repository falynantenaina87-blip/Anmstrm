import React, { useState } from 'react';
import { UserRound, X } from 'lucide-react';
import { normalizeVisitorNickname } from '../utils/visitorIdentity';

interface NicknameOnboardingModalProps {
  initialLabel: string;
  onSave: (label: string) => void;
  onSkip: () => void;
}

export const NicknameOnboardingModal: React.FC<NicknameOnboardingModalProps> = ({
  initialLabel,
  onSave,
  onSkip
}) => {
  const defaultDraft = initialLabel.startsWith('Visiteur #') ? '' : initialLabel;
  const [draft, setDraft] = useState(defaultDraft);
  const [error, setError] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const clean = normalizeVisitorNickname(draft);
    if (clean.length < 3) {
      setError('Choisis un pseudo d’au moins 3 caractères.');
      return;
    }
    setError(null);
    onSave(clean);
  };

  return (
    <div
      className="fixed inset-0 z-[120] bg-black/75 backdrop-blur-sm flex items-center justify-center p-4"
      role="dialog"
      aria-modal="true"
      aria-labelledby="nickname-modal-title"
    >
      <div className="w-full max-w-md rounded-3xl bg-[var(--as-surface)] border border-white/15 p-6 shadow-2xl space-y-5">
        <div className="flex items-start justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-11 h-11 rounded-2xl bg-[#E11D48]/15 border border-[#E11D48]/30 flex items-center justify-center shrink-0">
              <UserRound className="w-5 h-5 text-[#FB7185]" />
            </div>
            <div>
              <h2
                id="nickname-modal-title"
                className="font-display text-lg font-extrabold text-white tracking-tight"
              >
                Bienvenue sur Animstream
              </h2>
              <p className="text-xs text-white/60">
                Choisis ton pseudo pour les commentaires et le classement.
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onSkip}
            aria-label="Passer pour plus tard"
            className="w-8 h-8 rounded-full hover:bg-white/10 text-white/60 hover:text-white flex items-center justify-center cursor-pointer transition-colors"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          <div className="space-y-1.5">
            <label
              htmlFor="onboarding-nickname-input"
              className="text-xs font-semibold text-white/80"
            >
              Ton pseudo (3 à 30 caractères)
            </label>
            <input
              id="onboarding-nickname-input"
              type="text"
              maxLength={30}
              autoFocus
              value={draft}
              onChange={e => {
                setDraft(e.target.value);
                if (error) setError(null);
              }}
              placeholder="Ex : Luffy97, SakuraFan…"
              className="w-full h-11 rounded-xl bg-[#0C0E14] border border-white/15 px-3.5 text-sm text-white placeholder:text-white/40 focus:outline-none focus:border-[#FB7185] transition-colors"
            />
            {error ? (
              <p role="alert" className="text-xs text-rose-400 font-medium">
                {error}
              </p>
            ) : (
              <p className="text-[11px] text-white/45">
                Identifiant actuel : {initialLabel} — tu pourras le changer plus tard.
              </p>
            )}
          </div>

          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={onSkip}
              className="flex-1 h-11 rounded-xl border border-white/12 bg-white/[0.04] hover:bg-white/[0.08] text-xs font-semibold text-white/80 transition-colors cursor-pointer"
            >
              Plus tard
            </button>
            <button
              type="submit"
              className="flex-1 h-11 rounded-xl bg-[#E11D48] hover:bg-[#BE123C] text-xs font-bold text-white transition-colors cursor-pointer"
            >
              Enregistrer
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
