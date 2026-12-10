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
      <div className="w-full max-w-md bg-[#11131B] border border-white/[0.08] rounded-3xl p-6 shadow-2xl space-y-5">
        <div className="flex items-start justify-between gap-4">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-2xl bg-rose-600/15 border border-rose-500/20 text-rose-400 flex items-center justify-center shrink-0">
              <Flag className="w-5 h-5" />
            </div>
            <div>
              <h2 id="report-modal-title" className="font-display text-lg font-bold text-white">
                Signaler un problème
              </h2>
              <p className="text-xs text-zinc-400 line-clamp-1">
                {workTitle}
                {episodeLabel ? ` · ${episodeLabel}` : ''}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer"
            className="p-2 rounded-xl text-zinc-400 hover:text-white hover:bg-white/[0.06] transition-colors cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          <div className="space-y-2">
            <span className="block text-xs font-medium text-zinc-300">Type de problème</span>
            <div className="grid grid-cols-1 gap-2">
              {REPORT_REASONS.map(option => (
                <button
                  key={option.id}
                  type="button"
                  onClick={() => setReason(option.id)}
                  className={`text-left px-3.5 py-2.5 rounded-xl text-xs font-semibold border transition-colors cursor-pointer ${
                    reason === option.id
                      ? 'bg-rose-600/15 border-rose-500 text-white'
                      : 'bg-[#08090C] border-white/[0.07] text-zinc-300 hover:border-white/20'
                  }`}
                >
                  {option.label}
                </button>
              ))}
            </div>
          </div>

          <div className="space-y-1.5">
            <label htmlFor="report-details" className="block text-xs font-medium text-zinc-300">
              Précisions (optionnel)
            </label>
            <textarea
              id="report-details"
              rows={3}
              maxLength={1000}
              value={details}
              onChange={e => setDetails(e.target.value)}
              placeholder="Décrivez brièvement l’erreur rencontrée…"
              className="w-full bg-[#08090C] border border-white/[0.08] rounded-xl p-3 text-sm text-white placeholder-zinc-500 focus:outline-none focus:border-rose-500 resize-none"
            />
          </div>

          <p className="text-[11px] text-zinc-400">
            Envoyé avec votre identifiant <span className="text-zinc-200 font-semibold">{identity.visitorLabel}</span>. Vous serez notifié dès que ce signalement sera réglé.
          </p>

          {error && (
            <p role="alert" className="text-xs font-medium text-rose-400">
              {error}
            </p>
          )}

          <div className="flex items-center justify-end gap-3 pt-1">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2.5 rounded-xl text-sm font-medium text-zinc-300 hover:text-white hover:bg-white/[0.06] transition-colors cursor-pointer"
            >
              Annuler
            </button>
            <button
              type="submit"
              disabled={submitting}
              className="inline-flex items-center gap-2 px-5 py-2.5 rounded-xl text-sm font-semibold bg-rose-600 hover:bg-rose-500 disabled:opacity-60 text-white transition-colors cursor-pointer"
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
