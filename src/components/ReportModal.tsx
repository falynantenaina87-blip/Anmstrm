import React, { useState } from 'react';
import { Flag, Loader2, X } from 'lucide-react';
import { createReport, ReportReason } from '../services/communityService';
import { getVisitorIdentity } from '../utils/visitorIdentity';

interface ReportModalProps {
  workId: string;
  workTitle: string;
  episodeLabel?: string;
  onClose: () => void;
  onSubmitted: () => void;
}

const REPORT_REASONS: Array<{ id: ReportReason; label: string }> = [
  { id: 'indisponible', label: 'Animé ou épisode indisponible' },
  { id: 'lecture', label: 'Erreur de lecture / lien mort' },
  { id: 'langue', label: 'Mauvaise langue ou mauvais épisode' },
  { id: 'autre', label: 'Autre problème' }
];

export const ReportModal: React.FC<ReportModalProps> = ({
  workId,
  workTitle,
  episodeLabel = '',
  onClose,
  onSubmitted
}) => {
  const [reason, setReason] = useState<ReportReason>('indisponible');
  const [details, setDetails] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const identity = getVisitorIdentity();

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      await createReport({
        workId,
        workTitle,
        episodeLabel,
        reason,
        details
      });
      onSubmitted();
    } catch {
      setError('Impossible d’envoyer le signalement pour le moment.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="report-modal-title"
      className="fixed inset-0 z-[60] flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm"
      onClick={e => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="w-full max-w-md bg-[var(--as-surface-muted)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 shadow-2xl space-y-5">
        <div className="flex items-start justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-full bg-[var(--as-accent)] text-[var(--as-gold)] flex items-center justify-center shrink-0">
              <Flag className="w-5 h-5" />
            </div>
            <div>
              <h2 id="report-modal-title" className="font-display text-lg font-bold text-[var(--as-surface-text)]">
                Signaler un problème
              </h2>
              <p className="text-xs text-[var(--as-surface-text)]/75 line-clamp-1">
                {workTitle}
                {episodeLabel ? ` · ${episodeLabel}` : ''}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer"
            className="p-2 rounded-full text-[var(--as-surface-text)]/75 hover:text-[var(--as-surface-text)] hover:bg-white/10 transition-colors cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          <div className="space-y-2">
            <span className="block text-xs font-medium text-[var(--as-surface-text)]/85">Type de problème</span>
            <div className="grid grid-cols-1 gap-2">
              {REPORT_REASONS.map(option => (
                <button
                  key={option.id}
                  type="button"
                  onClick={() => setReason(option.id)}
                  className={`text-left px-4 py-2.5 rounded-2xl text-xs font-semibold border transition-colors cursor-pointer ${
                    reason === option.id
                      ? 'bg-[var(--as-accent)] border-[var(--as-gold)]/50 text-[var(--as-accent-text)]'
                      : 'bg-[var(--as-surface)] border-white/10 text-[var(--as-surface-text)]/85 hover:border-white/25'
                  }`}
                >
                  {option.label}
                </button>
              ))}
            </div>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="report-details" className="block text-xs font-medium text-[var(--as-surface-text)]/85">
              Précisions (optionnel)
            </label>
            <textarea
              id="report-details"
              rows={3}
              maxLength={1000}
              value={details}
              onChange={e => setDetails(e.target.value)}
              placeholder="Décrivez brièvement l’erreur rencontrée…"
              className="w-full bg-[var(--as-surface)] border border-white/15 rounded-2xl p-3 text-sm text-[var(--as-surface-text)] placeholder:text-[var(--as-surface-text)]/50 focus:outline-none focus:border-[var(--as-gold)] resize-none"
            />
          </div>

          <p className="text-[11px] text-[var(--as-surface-text)]/75">
            Envoyé avec votre identifiant <span className="text-[var(--as-gold)] font-semibold">{identity.visitorLabel}</span>. Vous serez notifié dès que ce signalement sera réglé.
          </p>

          {error && (
            <p role="alert" className="text-xs font-medium text-rose-300">
              {error}
            </p>
          )}

          <div className="flex items-center justify-end gap-3 pt-1">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2.5 rounded-full text-sm font-medium text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)] hover:bg-white/10 transition-colors cursor-pointer"
            >
              Annuler
            </button>
            <button
              type="submit"
              disabled={submitting}
              className="inline-flex items-center gap-2 px-5 py-2.5 rounded-full text-sm font-semibold bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-60 text-[var(--as-accent-text)] transition-colors cursor-pointer"
            >
              {submitting && <Loader2 className="w-4 h-4 animate-spin" />}
              Envoyer le signalement
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
