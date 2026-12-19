import React, { useState } from 'react';
import { CheckCircle2, Loader2, Star, X } from 'lucide-react';

interface AppRatingModalProps {
  isOpen: boolean;
  onSubmit: (stars: number, comment: string) => Promise<void>;
  onLater: () => void;
}

const STAR_LABELS: Record<number, string> = {
  1: 'À améliorer',
  2: 'Moyen',
  3: 'Sympa',
  4: 'Très bien',
  5: 'Excellent !'
};

export const AppRatingModal: React.FC<AppRatingModalProps> = ({
  isOpen,
  onSubmit,
  onLater
}) => {
  const [stars, setStars] = useState(0);
  const [hovered, setHovered] = useState(0);
  const [comment, setComment] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitted, setSubmitted] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!isOpen) return null;

  const displayStars = hovered || stars;

  const handleConfirm = async (e: React.FormEvent) => {
    e.preventDefault();
    if (stars < 1) {
      setError('Choisissez entre 1 et 5 étoiles avant d’envoyer.');
      return;
    }
    setIsSubmitting(true);
    setError(null);
    try {
      await onSubmit(stars, comment);
      setSubmitted(true);
      window.setTimeout(() => {
        onLater();
      }, 1400);
    } catch {
      setError('Impossible d’envoyer votre note pour le moment. Réessayez plus tard.');
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="rating-modal-title"
      className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-md"
      onClick={e => {
        if (e.target === e.currentTarget && !isSubmitting) onLater();
      }}
    >
      <div className="w-full max-w-md bg-[var(--as-surface-muted)] border border-white/15 rounded-3xl shadow-2xl overflow-hidden">
        <div className="px-6 py-4 bg-[var(--as-surface)] border-b border-white/10 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-full bg-[var(--as-gold)]/15 text-[var(--as-gold)] flex items-center justify-center shrink-0">
              <Star className="w-5 h-5 fill-[var(--as-gold)]" />
            </div>
            <div>
              <h2 id="rating-modal-title" className="font-display text-base font-extrabold text-white">
                Que pensez-vous d’Animstream ?
              </h2>
              <p className="text-xs text-white/65">Votre avis reste privé pour l’équipe</p>
            </div>
          </div>

          <button
            type="button"
            onClick={onLater}
            disabled={isSubmitting}
            aria-label="Fermer"
            className="w-9 h-9 rounded-full text-white/70 hover:text-white hover:bg-white/10 flex items-center justify-center transition-colors cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {submitted ? (
          <div className="p-8 text-center space-y-3">
            <div className="w-12 h-12 rounded-full bg-emerald-500/15 text-emerald-300 flex items-center justify-center mx-auto">
              <CheckCircle2 className="w-6 h-6" />
            </div>
            <h3 className="font-display text-lg font-bold text-white">Merci pour votre note !</h3>
            <p className="text-xs text-white/70">
              Votre retour a bien été enregistré pour améliorer l’application.
            </p>
          </div>
        ) : (
          <form onSubmit={handleConfirm} className="p-6 space-y-5">
            <div className="text-center space-y-2">
              <div
                className="flex items-center justify-center gap-2"
                onMouseLeave={() => setHovered(0)}
              >
                {[1, 2, 3, 4, 5].map(n => (
                  <button
                    key={n}
                    type="button"
                    aria-label={`${n} étoile${n > 1 ? 's' : ''}`}
                    onMouseEnter={() => setHovered(n)}
                    onClick={() => {
                      setStars(n);
                      setError(null);
                    }}
                    className="p-1.5 rounded-xl hover:bg-white/5 transition-transform hover:scale-110 active:scale-95 cursor-pointer"
                  >
                    <Star
                      className={`w-9 h-9 transition-colors ${
                        n <= displayStars
                          ? 'text-[var(--as-gold)] fill-[var(--as-gold)]'
                          : 'text-white/25'
                      }`}
                    />
                  </button>
                ))}
              </div>
              <p className="text-xs font-semibold text-[var(--as-gold)] min-h-4">
                {displayStars ? STAR_LABELS[displayStars] : 'Touchez une étoile pour noter'}
              </p>
            </div>

            <div>
              <label
                htmlFor="app-rating-comment"
                className="block text-xs font-semibold text-white/75 mb-1.5"
              >
                Un commentaire ou une suggestion ? (optionnel)
              </label>
              <textarea
                id="app-rating-comment"
                rows={3}
                maxLength={500}
                value={comment}
                onChange={e => setComment(e.target.value)}
                placeholder="Dites-nous ce que vous aimez ou ce qu’on peut améliorer…"
                className="w-full bg-[var(--as-surface)] border border-white/15 rounded-2xl p-3 text-sm text-white placeholder:text-white/40 focus:outline-none focus:border-[var(--as-gold)] resize-none"
              />
            </div>

            {error && (
              <p role="alert" className="text-xs font-semibold text-rose-400 text-center">
                {error}
              </p>
            )}

            <div className="flex items-center justify-end gap-2.5">
              <button
                type="button"
                onClick={onLater}
                disabled={isSubmitting}
                className="h-10 px-4 rounded-xl text-xs font-semibold text-white/70 hover:text-white hover:bg-white/10 transition-colors cursor-pointer"
              >
                Plus tard
              </button>
              <button
                type="submit"
                disabled={isSubmitting || stars < 1}
                className="h-10 px-5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-45 text-[var(--as-accent-text)] text-xs font-bold inline-flex items-center gap-2 transition-colors cursor-pointer"
              >
                {isSubmitting && <Loader2 className="w-4 h-4 animate-spin" />}
                <span>Envoyer ma note</span>
              </button>
            </div>
          </form>
        )}
      </div>
    </div>
  );
};
