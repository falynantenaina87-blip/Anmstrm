import React, { useEffect, useState } from 'react';
import { Loader2, MessageSquare, Send, ShieldCheck } from 'lucide-react';
import {
  AnimeComment,
  createComment,
  fetchCommentsForWork
} from '../services/communityService';
import { getVisitorIdentity } from '../utils/visitorIdentity';

interface WorkCommentsSectionProps {
  workId: string;
  workTitle: string;
  onNotify?: (msg: string) => void;
}

function formatShortDate(ms: number): string {
  try {
    return new Intl.DateTimeFormat('fr-FR', {
      day: '2-digit',
      month: 'short',
      hour: '2-digit',
      minute: '2-digit'
    }).format(new Date(ms));
  } catch {
    return '';
  }
}

export const WorkCommentsSection: React.FC<WorkCommentsSectionProps> = ({
  workId,
  workTitle,
  onNotify
}) => {
  const [comments, setComments] = useState<AnimeComment[]>([]);
  const [loading, setLoading] = useState(true);
  const [draft, setDraft] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const identity = getVisitorIdentity();

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);
    fetchCommentsForWork(workId)
      .then(items => {
        if (active) setComments(items);
      })
      .catch(() => {
        if (active) setError('Impossible de charger les commentaires.');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [workId]);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const text = draft.trim();
    if (!text) return;

    setSubmitting(true);
    setError(null);
    try {
      const created = await createComment({
        workId,
        workTitle,
        content: text
      });
      setComments(prev => [created, ...prev]);
      setDraft('');
      onNotify?.('Commentaire publié.');
    } catch {
      setError('Impossible de publier votre commentaire pour le moment.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="space-y-4 pt-4 border-t border-white/10">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="font-display text-sm font-semibold text-white flex items-center gap-2">
          <MessageSquare className="w-4 h-4 text-[#EAB84B]" />
          <span>Commentaires ({comments.length})</span>
        </h3>
        <span className="text-[11px] font-medium text-white/70">
          Votre identifiant : <strong className="text-white">{identity.visitorLabel}</strong>
        </span>
      </div>

      <form onSubmit={handleSubmit} className="space-y-2.5">
        <div className="flex flex-col sm:flex-row gap-2.5">
          <input
            type="text"
            maxLength={1000}
            value={draft}
            onChange={e => setDraft(e.target.value)}
            placeholder="Laisser un commentaire sans créer de compte…"
            className="flex-1 h-11 bg-[#3A2338] border border-white/15 rounded-full px-4 text-sm text-white placeholder-white/50 focus:outline-none focus:border-[#EAB84B] transition-colors"
          />
          <button
            type="submit"
            disabled={submitting || !draft.trim()}
            className="h-11 px-5 rounded-full bg-[#5F222A] hover:bg-[#7A2B36] disabled:opacity-50 text-white text-xs font-semibold inline-flex items-center justify-center gap-2 transition-colors cursor-pointer shrink-0"
          >
            {submitting ? (
              <Loader2 className="w-4 h-4 animate-spin" />
            ) : (
              <Send className="w-4 h-4" />
            )}
            <span>Publier</span>
          </button>
        </div>
        {error && (
          <p role="alert" className="text-xs text-rose-300">
            {error}
          </p>
        )}
      </form>

      {loading ? (
        <div className="py-6 flex items-center justify-center text-zinc-400 text-xs gap-2">
          <Loader2 className="w-4 h-4 animate-spin text-rose-500" />
          <span>Chargement des commentaires…</span>
        </div>
      ) : comments.length === 0 ? (
        <p className="text-xs text-zinc-500 py-3">
          Aucun commentaire pour le moment. Soyez le premier à réagir.
        </p>
      ) : (
        <div className="space-y-2.5">
          {comments.map(comment => {
            const isOwn = comment.visitorId === identity.visitorId;
            return (
              <div
                key={comment.id}
                className="bg-[#3A2338] border border-white/10 rounded-2xl p-4 space-y-2.5"
              >
                <div className="flex items-center justify-between gap-2 text-xs">
                  <div className="flex items-center gap-2">
                    <span className="font-semibold text-white">
                      {comment.visitorLabel}
                    </span>
                    {isOwn && (
                      <span className="px-2 py-0.5 rounded-full bg-[#5F222A] text-white text-[10px] font-semibold">
                        Vous
                      </span>
                    )}
                  </div>
                  <span className="text-white/60 tabular-nums">
                    {formatShortDate(comment.createdAt)}
                  </span>
                </div>

                <p className="text-sm text-white/90 leading-relaxed whitespace-pre-line break-words">
                  {comment.content}
                </p>

                {comment.adminReply && (
                  <div className="mt-2 bg-[#2B192A] border border-[#EAB84B]/30 rounded-xl p-3 space-y-1">
                    <div className="flex items-center gap-1.5 text-[11px] font-semibold text-[#EAB84B]">
                      <ShieldCheck className="w-3.5 h-3.5" />
                      <span>Réponse de l’administrateur</span>
                    </div>
                    <p className="text-xs text-white/90 leading-relaxed whitespace-pre-line break-words">
                      {comment.adminReply}
                    </p>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
};
