import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ArrowBigUp,
  CheckCircle2,
  ExternalLink,
  Heart,
  Lightbulb,
  Loader2,
  MessageCircle,
  Pin,
  Plus,
  RefreshCw,
  Send,
  Sparkles,
  Tv,
  X
} from 'lucide-react';
import { GroupedWork } from '../types';
import {
  addSocialPostComment,
  AnimeRequest,
  AnimeRequestCategory,
  AnimeRequestStatus,
  createAnimeRequest,
  fetchAnimeRequests,
  fetchSocialPostComments,
  fetchSocialPosts,
  getLocalLikedPostIds,
  getLocalUpvotedRequestIds,
  getLocalVotedOptions,
  sanitizeId,
  SocialComment,
  SocialPost,
  SocialPostType,
  toggleAnimeRequestUpvote,
  toggleSocialPostLike,
  voteOnSocialPost
} from '../services/communityService';
import { getVisitorIdentity } from '../utils/visitorIdentity';

interface SocialViewProps {
  works: GroupedWork[];
  onOpenWork: (work: GroupedWork) => void;
  onNotify: (msg: string) => void;
}

const POST_TYPE_LABELS: Record<SocialPostType, string> = {
  announcement: 'Annonce',
  anime_release: 'Nouvel animé',
  poll: 'Sondage',
  quiz: 'Quiz',
  video: 'Vidéo',
  suggestion: 'Suggestion'
};

const REQ_CATEGORY_LABELS: Record<AnimeRequestCategory, string> = {
  anime: 'Animé',
  feature: 'Fonctionnalité',
  other: 'Autre'
};

const REQ_STATUS_META: Record<AnimeRequestStatus, { label: string; cls: string }> = {
  pending: { label: 'En attente', cls: 'bg-white/10 text-[var(--as-surface-text)]/90' },
  planned: { label: 'Prévu', cls: 'bg-[var(--as-gold)]/20 text-[var(--as-gold)]' },
  added: { label: 'Ajouté', cls: 'bg-emerald-500/20 text-emerald-300' },
  rejected: { label: 'Refusé', cls: 'bg-rose-500/20 text-rose-200' }
};

function formatDate(ms: number): string {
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

function getYouTubeEmbedUrl(url: string): string | null {
  try {
    const u = new URL(url);
    if (u.hostname.includes('youtu.be')) {
      const id = u.pathname.replace('/', '').trim();
      return id ? `https://www.youtube.com/embed/${id}` : null;
    }
    if (u.hostname.includes('youtube.com')) {
      const v = u.searchParams.get('v');
      if (v) return `https://www.youtube.com/embed/${v}`;
      if (u.pathname.startsWith('/shorts/')) {
        const id = u.pathname.split('/')[2];
        return id ? `https://www.youtube.com/embed/${id}` : null;
      }
    }
    return null;
  } catch {
    return null;
  }
}

export const SocialView: React.FC<SocialViewProps> = ({ works, onOpenWork, onNotify }) => {
  const [subTab, setSubTab] = useState<'feed' | 'ideas'>('feed');
  const [postFilter, setPostFilter] = useState<'all' | SocialPostType>('all');
  const [reqFilter, setReqFilter] = useState<'all' | AnimeRequestCategory>('all');

  const [posts, setPosts] = useState<SocialPost[]>([]);
  const [requests, setRequests] = useState<AnimeRequest[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [likedPostIds, setLikedPostIds] = useState<Set<string>>(() => getLocalLikedPostIds());
  const [votedOptions, setVotedOptions] = useState<Record<string, number>>(() =>
    getLocalVotedOptions()
  );
  const [upvotedRequestIds, setUpvotedRequestIds] = useState<Set<string>>(() =>
    getLocalUpvotedRequestIds()
  );

  const [openCommentsPostId, setOpenCommentsPostId] = useState<string | null>(null);
  const [commentsByPost, setCommentsByPost] = useState<Record<string, SocialComment[]>>({});
  const [loadingCommentsId, setLoadingCommentsId] = useState<string | null>(null);
  const [commentDrafts, setCommentDrafts] = useState<Record<string, string>>({});
  const [busyId, setBusyId] = useState<string | null>(null);

  const [showIdeaForm, setShowIdeaForm] = useState(false);
  const [ideaTitle, setIdeaTitle] = useState('');
  const [ideaCategory, setIdeaCategory] = useState<AnimeRequestCategory>('anime');
  const [ideaDetails, setIdeaDetails] = useState('');
  const [submittingIdea, setSubmittingIdea] = useState(false);

  const identity = getVisitorIdentity();

  const worksBySanitizedId = useMemo(() => {
    const map = new Map<string, GroupedWork>();
    for (const w of works) {
      map.set(sanitizeId(w.id), w);
    }
    return map;
  }, [works]);

  const loadSocial = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [fetchedPosts, fetchedRequests] = await Promise.all([
        fetchSocialPosts(),
        fetchAnimeRequests()
      ]);
      setPosts(fetchedPosts);
      setRequests(fetchedRequests);
    } catch {
      setError('Impossible de charger le fil communautaire pour le moment.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadSocial();
  }, [loadSocial]);

  const filteredPosts = useMemo(
    () => (postFilter === 'all' ? posts : posts.filter(p => p.postType === postFilter)),
    [posts, postFilter]
  );

  const filteredRequests = useMemo(
    () => (reqFilter === 'all' ? requests : requests.filter(r => r.category === reqFilter)),
    [requests, reqFilter]
  );

  const handleToggleLike = async (post: SocialPost) => {
    setBusyId(`like-${post.id}`);
    try {
      const res = await toggleSocialPostLike(post.id);
      setLikedPostIds(getLocalLikedPostIds());
      setPosts(prev =>
        prev.map(p => (p.id === post.id ? { ...p, likeCount: res.likeCount } : p))
      );
    } catch {
      onNotify('Action impossible pour le moment.');
    } finally {
      setBusyId(null);
    }
  };

  const handleVote = async (post: SocialPost, optionIndex: number) => {
    if (typeof votedOptions[post.id] === 'number') return;
    setBusyId(`vote-${post.id}`);
    try {
      const res = await voteOnSocialPost(post.id, optionIndex);
      setVotedOptions(getLocalVotedOptions());
      setPosts(prev =>
        prev.map(p => (p.id === post.id ? { ...p, pollCounts: res.pollCounts } : p))
      );
      onNotify(post.postType === 'quiz' ? 'Réponse enregistrée.' : 'Vote enregistré.');
    } catch {
      onNotify('Impossible d’enregistrer votre vote.');
    } finally {
      setBusyId(null);
    }
  };

  const handleToggleComments = async (postId: string) => {
    if (openCommentsPostId === postId) {
      setOpenCommentsPostId(null);
      return;
    }
    setOpenCommentsPostId(postId);
    if (!commentsByPost[postId]) {
      setLoadingCommentsId(postId);
      try {
        const list = await fetchSocialPostComments(postId);
        setCommentsByPost(prev => ({ ...prev, [postId]: list }));
      } catch {
        onNotify('Impossible de charger les commentaires.');
      } finally {
        setLoadingCommentsId(null);
      }
    }
  };

  const handleSubmitPostComment = async (postId: string) => {
    const text = (commentDrafts[postId] || '').trim();
    if (!text) return;
    setBusyId(`comment-${postId}`);
    try {
      const created = await addSocialPostComment(postId, text);
      setCommentsByPost(prev => ({
        ...prev,
        [postId]: [created, ...(prev[postId] || [])]
      }));
      setPosts(prev =>
        prev.map(p => (p.id === postId ? { ...p, commentCount: p.commentCount + 1 } : p))
      );
      setCommentDrafts(prev => ({ ...prev, [postId]: '' }));
    } catch {
      onNotify('Impossible d’envoyer le commentaire.');
    } finally {
      setBusyId(null);
    }
  };

  const handleToggleUpvote = async (req: AnimeRequest) => {
    setBusyId(`req-${req.id}`);
    try {
      const res = await toggleAnimeRequestUpvote(req.id);
      setUpvotedRequestIds(getLocalUpvotedRequestIds());
      setRequests(prev =>
        prev.map(r => (r.id === req.id ? { ...r, upvoteCount: res.upvoteCount } : r))
      );
    } catch {
      onNotify('Vote impossible pour le moment.');
    } finally {
      setBusyId(null);
    }
  };

  const handleCreateIdea = async (e: React.FormEvent) => {
    e.preventDefault();
    if (ideaTitle.trim().length < 2) {
      onNotify('Indiquez un titre d’au moins 2 caractères.');
      return;
    }
    setSubmittingIdea(true);
    try {
      const created = await createAnimeRequest({
        title: ideaTitle,
        category: ideaCategory,
        details: ideaDetails
      });
      setRequests(prev => [created, ...prev]);
      setUpvotedRequestIds(getLocalUpvotedRequestIds());
      setIdeaTitle('');
      setIdeaDetails('');
      setShowIdeaForm(false);
      onNotify('Idée envoyée à la communauté.');
    } catch {
      onNotify('Impossible d’envoyer votre suggestion.');
    } finally {
      setSubmittingIdea(false);
    }
  };

  return (
    <div className="space-y-6 pb-24">
      {/* Header Card */}
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-5 sm:p-6 flex flex-col sm:flex-row sm:items-center justify-between gap-4 shadow-lg">
        <div className="space-y-1">
          <p className="text-xs font-semibold text-[var(--as-gold)] tracking-wide">
            Espace Communauté
          </p>
          <h2 className="font-display text-2xl font-extrabold text-[var(--as-surface-text)]">
            Animstream Social
          </h2>
          <p className="text-xs sm:text-sm text-[var(--as-surface-text)]/80">
            Annonces, sorties, sondages, quiz et boîte à idées · {identity.visitorLabel}
          </p>
        </div>

        <div className="flex items-center gap-2 self-start sm:self-center">
          <div className="inline-flex bg-[var(--as-surface-muted)] rounded-full p-1 border border-white/10">
            <button
              type="button"
              onClick={() => setSubTab('feed')}
              className={`min-h-[40px] px-4 rounded-full text-xs font-semibold transition-colors cursor-pointer ${
                subTab === 'feed'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              Fil d’actu ({posts.length})
            </button>
            <button
              type="button"
              onClick={() => setSubTab('ideas')}
              className={`min-h-[40px] px-4 rounded-full text-xs font-semibold transition-colors cursor-pointer ${
                subTab === 'ideas'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              Boîte à idées ({requests.length})
            </button>
          </div>

          <button
            type="button"
            onClick={() => void loadSocial()}
            disabled={loading}
            aria-label="Actualiser Social"
            className="w-10 h-10 rounded-full bg-[var(--as-surface-muted)] border border-white/10 text-[var(--as-gold)] hover:bg-white/10 flex items-center justify-center cursor-pointer"
          >
            <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
          </button>
        </div>
      </div>

      {loading && posts.length === 0 && requests.length === 0 ? (
        <div className="py-16 flex flex-col items-center justify-center gap-3 text-[var(--as-text)]/85">
          <Loader2 className="w-8 h-8 animate-spin text-[var(--as-gold)]" />
          <p className="text-sm font-medium">Chargement du fil communautaire…</p>
        </div>
      ) : error && posts.length === 0 ? (
        <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-8 text-center space-y-4">
          <p className="text-sm text-[var(--as-surface-text)]/90">{error}</p>
          <button
            type="button"
            onClick={() => void loadSocial()}
            className="px-5 py-2.5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold cursor-pointer"
          >
            Réessayer
          </button>
        </div>
      ) : subTab === 'feed' ? (
        <div className="space-y-5">
          {/* Post type filter pills */}
          <div className="flex items-center gap-2 overflow-x-auto pb-1 no-scrollbar">
            <button
              type="button"
              onClick={() => setPostFilter('all')}
              className={`px-4 py-2 rounded-full text-xs font-semibold whitespace-nowrap shrink-0 cursor-pointer transition-colors ${
                postFilter === 'all'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-pill)] text-[var(--as-surface-text)]/85 hover:bg-[var(--as-pill-hover)]'
              }`}
            >
              Tout
            </button>
            {(Object.keys(POST_TYPE_LABELS) as SocialPostType[]).map(t => (
              <button
                key={t}
                type="button"
                onClick={() => setPostFilter(t)}
                className={`px-4 py-2 rounded-full text-xs font-semibold whitespace-nowrap shrink-0 cursor-pointer transition-colors ${
                  postFilter === t
                    ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                    : 'bg-[var(--as-pill)] text-[var(--as-surface-text)]/85 hover:bg-[var(--as-pill-hover)]'
                }`}
              >
                {POST_TYPE_LABELS[t]}
              </button>
            ))}
          </div>

          {filteredPosts.length === 0 ? (
            <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-12 text-center space-y-2">
              <Sparkles className="w-8 h-8 text-[var(--as-gold)] mx-auto" />
              <p className="font-display font-bold">Aucune publication pour le moment</p>
              <p className="text-xs opacity-75">
                Les actualités, sondages et quiz publiés apparaîtront ici.
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
              {filteredPosts.map(post => {
                const isLiked = likedPostIds.has(post.id);
                const votedIdx = votedOptions[post.id];
                const hasVoted = typeof votedIdx === 'number';
                const totalVotes = post.pollCounts.reduce((acc, c) => acc + c, 0);
                const linkedWork = post.linkedWorkId
                  ? worksBySanitizedId.get(sanitizeId(post.linkedWorkId))
                  : undefined;
                const ytEmbed = post.videoUrl ? getYouTubeEmbedUrl(post.videoUrl) : null;
                const isDirectVideo =
                  post.videoUrl && /\.(mp4|webm|m3u8)(\?|$)/i.test(post.videoUrl);
                const isCommentsOpen = openCommentsPostId === post.id;
                const postComments = commentsByPost[post.id] || [];

                return (
                  <article
                    key={post.id}
                    className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-5 sm:p-6 space-y-4 shadow-lg flex flex-col justify-between"
                  >
                    <div className="space-y-3">
                      {/* Header meta */}
                      <div className="flex items-center justify-between gap-2 flex-wrap">
                        <div className="flex items-center gap-2">
                          <span className="px-3 py-1 rounded-full bg-[var(--as-accent)] text-[var(--as-accent-text)] text-[11px] font-bold">
                            {POST_TYPE_LABELS[post.postType]}
                          </span>
                          {post.pinned && (
                            <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-[var(--as-gold)]/20 text-[var(--as-gold)] text-[11px] font-bold">
                              <Pin className="w-3 h-3" />
                              Épinglé
                            </span>
                          )}
                        </div>
                        <span className="text-[11px] text-[var(--as-surface-text)]/65 tabular-nums">
                          {post.authorName} · {formatDate(post.createdAt)}
                        </span>
                      </div>

                      <h3 className="font-display text-lg font-extrabold text-white leading-snug">
                        {post.title}
                      </h3>

                      {post.content && (
                        <p className="text-sm text-white/85 leading-relaxed whitespace-pre-line break-words">
                          {post.content}
                        </p>
                      )}

                      {post.imageUrl && (
                        <div className="rounded-2xl overflow-hidden bg-black/30 border border-white/10">
                          <img
                            src={post.imageUrl}
                            alt={post.title}
                            loading="lazy"
                            referrerPolicy="no-referrer"
                            className="w-full max-h-72 object-cover"
                          />
                        </div>
                      )}

                      {post.videoUrl && (
                        <div className="rounded-2xl overflow-hidden bg-black/40 border border-white/10">
                          {ytEmbed ? (
                            <iframe
                              src={ytEmbed}
                              title={post.title}
                              allowFullScreen
                              className="w-full aspect-video"
                            />
                          ) : isDirectVideo ? (
                            <video
                              src={post.videoUrl}
                              controls
                              playsInline
                              className="w-full max-h-72 bg-black"
                            />
                          ) : (
                            <a
                              href={post.videoUrl}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="flex items-center justify-between p-3.5 text-xs font-semibold text-[var(--as-gold)] hover:bg-white/5"
                            >
                              <span>Ouvrir la vidéo</span>
                              <ExternalLink className="w-4 h-4" />
                            </a>
                          )}
                        </div>
                      )}

                      {/* Poll / Quiz Options */}
                      {post.pollOptions.length > 0 && (
                        <div className="space-y-2 pt-1">
                          {post.pollOptions.map((option, idx) => {
                            const count = post.pollCounts[idx] || 0;
                            const pct =
                              totalVotes > 0 ? Math.round((count / totalVotes) * 100) : 0;
                            const isSelected = votedIdx === idx;
                            const isQuizCorrect =
                              post.postType === 'quiz' && post.quizCorrectIndex === idx;

                            return (
                              <button
                                key={`${post.id}-opt-${idx}`}
                                type="button"
                                disabled={hasVoted || busyId === `vote-${post.id}`}
                                onClick={() => void handleVote(post, idx)}
                                className={`relative w-full text-left rounded-2xl p-3 border overflow-hidden transition-colors ${
                                  hasVoted
                                    ? isSelected
                                      ? 'border-[var(--as-gold)] bg-[var(--as-surface-muted)]'
                                      : 'border-white/10 bg-[var(--as-surface-muted)]'
                                    : 'border-white/15 bg-[var(--as-surface-muted)] hover:border-[var(--as-gold)] cursor-pointer'
                                }`}
                              >
                                {hasVoted && (
                                  <div
                                    aria-hidden="true"
                                    className={`absolute inset-y-0 left-0 transition-all duration-300 ${
                                      isQuizCorrect
                                        ? 'bg-emerald-500/25'
                                        : isSelected
                                        ? 'bg-[var(--as-accent)]/80'
                                        : 'bg-white/10'
                                    }`}
                                    style={{ width: `${pct}%` }}
                                  />
                                )}
                                <div className="relative flex items-center justify-between gap-2 text-xs sm:text-sm font-semibold text-[var(--as-surface-text)]">
                                  <span className="flex items-center gap-1.5">
                                    {hasVoted && isQuizCorrect && (
                                      <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
                                    )}
                                    <span>{option}</span>
                                  </span>
                                  {hasVoted && (
                                    <span className="tabular-nums text-xs opacity-80 shrink-0">
                                      {pct}% ({count})
                                    </span>
                                  )}
                                </div>
                              </button>
                            );
                          })}

                          {hasVoted && post.postType === 'quiz' && post.quizExplanation && (
                            <p className="text-xs text-[var(--as-gold)] bg-[var(--as-surface-muted)] border border-[var(--as-gold)]/25 rounded-xl p-3">
                              {post.quizExplanation}
                            </p>
                          )}
                        </div>
                      )}

                      {/* Linked Anime or Action URL */}
                      {(linkedWork || post.actionUrl) && (
                        <div className="flex flex-wrap gap-2 pt-1">
                          {linkedWork && (
                            <button
                              type="button"
                              onClick={() => onOpenWork(linkedWork)}
                              className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold cursor-pointer"
                            >
                              <Tv className="w-3.5 h-3.5" />
                              <span>Voir « {linkedWork.titre_serie} »</span>
                            </button>
                          )}
                          {post.actionUrl && (
                            <a
                              href={post.actionUrl}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="inline-flex items-center gap-2 px-4 py-2 rounded-full bg-[var(--as-surface-muted)] hover:bg-white/10 border border-white/15 text-[var(--as-surface-text)] text-xs font-semibold"
                            >
                              <ExternalLink className="w-3.5 h-3.5 text-[var(--as-gold)]" />
                              <span>{post.actionLabel || 'En savoir plus'}</span>
                            </a>
                          )}
                        </div>
                      )}
                    </div>

                    {/* Footer actions */}
                    <div className="pt-3 border-t border-white/10 space-y-3">
                      <div className="flex items-center gap-3">
                        <button
                          type="button"
                          disabled={busyId === `like-${post.id}`}
                          onClick={() => void handleToggleLike(post)}
                          className={`min-h-[40px] px-4 rounded-full text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer ${
                            isLiked
                              ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                              : 'bg-[var(--as-surface-muted)] text-[var(--as-surface-text)]/85 hover:text-[var(--as-surface-text)]'
                          }`}
                        >
                          <Heart
                            className={`w-4 h-4 ${
                              isLiked ? 'fill-[#DC2626] text-[#DC2626]' : ''
                            }`}
                          />
                          <span className="tabular-nums">{post.likeCount}</span>
                        </button>

                        <button
                          type="button"
                          onClick={() => void handleToggleComments(post.id)}
                          className={`min-h-[40px] px-4 rounded-full text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer ${
                            isCommentsOpen
                              ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                              : 'bg-[var(--as-surface-muted)] text-[var(--as-surface-text)]/85 hover:text-[var(--as-surface-text)]'
                          }`}
                        >
                          <MessageCircle className="w-4 h-4" />
                          <span className="tabular-nums">
                            {post.commentCount} commentaire{post.commentCount > 1 ? 's' : ''}
                          </span>
                        </button>
                      </div>

                      {isCommentsOpen && (
                        <div className="bg-[var(--as-surface-muted)] border border-white/10 rounded-2xl p-3.5 space-y-3">
                          <div className="flex gap-2">
                            <input
                              type="text"
                              maxLength={1000}
                              value={commentDrafts[post.id] || ''}
                              onChange={e =>
                                setCommentDrafts(prev => ({ ...prev, [post.id]: e.target.value }))
                              }
                              placeholder="Réagir à cette publication…"
                              className="flex-1 h-10 bg-[var(--as-surface)] border border-white/10 rounded-full px-4 text-xs text-[var(--as-surface-text)] placeholder:text-[var(--as-surface-text)]/50 focus:outline-none focus:border-[var(--as-gold)]"
                            />
                            <button
                              type="button"
                              disabled={
                                busyId === `comment-${post.id}` ||
                                !(commentDrafts[post.id] || '').trim()
                              }
                              onClick={() => void handleSubmitPostComment(post.id)}
                              aria-label="Envoyer le commentaire"
                              className="w-10 h-10 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-50 text-[var(--as-accent-text)] flex items-center justify-center cursor-pointer shrink-0"
                            >
                              {busyId === `comment-${post.id}` ? (
                                <Loader2 className="w-4 h-4 animate-spin" />
                              ) : (
                                <Send className="w-4 h-4" />
                              )}
                            </button>
                          </div>

                          {loadingCommentsId === post.id ? (
                            <p className="text-xs opacity-70 text-center py-2">Chargement…</p>
                          ) : postComments.length === 0 ? (
                            <p className="text-xs opacity-65 text-center py-2">
                              Aucun commentaire pour l’instant.
                            </p>
                          ) : (
                            <div className="space-y-2 max-h-56 overflow-y-auto">
                              {postComments.map(c => (
                                <div
                                  key={c.id}
                                  className="bg-[var(--as-surface)] rounded-xl p-2.5 space-y-1 text-xs"
                                >
                                  <div className="flex items-center justify-between gap-2 opacity-70">
                                    <span className="font-semibold opacity-100">
                                      {c.visitorLabel}
                                    </span>
                                    <span className="tabular-nums text-[10px]">
                                      {formatDate(c.createdAt)}
                                    </span>
                                  </div>
                                  <p className="opacity-90 break-words">{c.content}</p>
                                  {c.adminReply && (
                                    <p className="text-[var(--as-gold)] text-[11px] bg-black/25 rounded-lg p-2">
                                      Admin : {c.adminReply}
                                    </p>
                                  )}
                                </div>
                              ))}
                            </div>
                          )}
                        </div>
                      )}
                    </div>
                  </article>
                );
              })}
            </div>
          )}
        </div>
      ) : (
        /* Boîte à idées / Anime Requests */
        <div className="space-y-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-2 overflow-x-auto pb-1 no-scrollbar">
              <button
                type="button"
                onClick={() => setReqFilter('all')}
                className={`px-4 py-2 rounded-full text-xs font-semibold whitespace-nowrap shrink-0 cursor-pointer ${
                  reqFilter === 'all'
                    ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                    : 'bg-[var(--as-pill)] text-[var(--as-surface-text)]/85 hover:bg-[var(--as-pill-hover)]'
                }`}
              >
                Toutes
              </button>
              {(Object.keys(REQ_CATEGORY_LABELS) as AnimeRequestCategory[]).map(cat => (
                <button
                  key={cat}
                  type="button"
                  onClick={() => setReqFilter(cat)}
                  className={`px-4 py-2 rounded-full text-xs font-semibold whitespace-nowrap shrink-0 cursor-pointer ${
                    reqFilter === cat
                      ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                      : 'bg-[var(--as-pill)] text-[var(--as-surface-text)]/85 hover:bg-[var(--as-pill-hover)]'
                  }`}
                >
                  {REQ_CATEGORY_LABELS[cat]}
                </button>
              ))}
            </div>

            <button
              type="button"
              onClick={() => setShowIdeaForm(prev => !prev)}
              className="min-h-[42px] px-5 rounded-full bg-[var(--as-gold)] text-[var(--as-gold-text)] text-xs font-extrabold inline-flex items-center gap-1.5 hover:brightness-105 cursor-pointer"
            >
              {showIdeaForm ? <X className="w-4 h-4" /> : <Plus className="w-4 h-4" />}
              <span>{showIdeaForm ? 'Fermer' : 'Proposer un animé / idée'}</span>
            </button>
          </div>

          {showIdeaForm && (
            <form
              onSubmit={handleCreateIdea}
              className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-[var(--as-gold)]/30 rounded-[28px] p-5 sm:p-6 space-y-4 shadow-lg"
            >
              <div className="flex items-center gap-2 text-[var(--as-gold)] font-display text-sm font-bold">
                <Lightbulb className="w-4 h-4" />
                <span>Nouvelle suggestion</span>
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
                <input
                  type="text"
                  required
                  maxLength={150}
                  value={ideaTitle}
                  onChange={e => setIdeaTitle(e.target.value)}
                  placeholder="Titre de l’animé ou de l’idée…"
                  className="sm:col-span-2 h-11 bg-[var(--as-surface-muted)] border border-white/15 rounded-2xl px-4 text-sm text-[var(--as-surface-text)] placeholder:text-[var(--as-surface-text)]/50 focus:outline-none focus:border-[var(--as-gold)]"
                />
                <select
                  value={ideaCategory}
                  onChange={e => setIdeaCategory(e.target.value as AnimeRequestCategory)}
                  className="h-11 bg-[var(--as-surface-muted)] border border-white/15 rounded-2xl px-4 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                >
                  <option value="anime">Animé</option>
                  <option value="feature">Fonctionnalité</option>
                  <option value="other">Autre</option>
                </select>
              </div>

              <textarea
                rows={3}
                maxLength={600}
                value={ideaDetails}
                onChange={e => setIdeaDetails(e.target.value)}
                placeholder="Précisions optionnelles (VF, saison, remarque…)"
                className="w-full bg-[var(--as-surface-muted)] border border-white/15 rounded-2xl p-3.5 text-sm text-[var(--as-surface-text)] placeholder:text-[var(--as-surface-text)]/50 focus:outline-none focus:border-[var(--as-gold)] resize-none"
              />

              <div className="flex justify-end">
                <button
                  type="submit"
                  disabled={submittingIdea}
                  className="px-5 py-2.5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-50 text-[var(--as-accent-text)] text-xs font-bold inline-flex items-center gap-2 cursor-pointer"
                >
                  {submittingIdea && <Loader2 className="w-4 h-4 animate-spin" />}
                  <span>Envoyer la suggestion</span>
                </button>
              </div>
            </form>
          )}

          {filteredRequests.length === 0 ? (
            <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-12 text-center space-y-2">
              <Lightbulb className="w-8 h-8 text-[var(--as-gold)] mx-auto" />
              <p className="font-display font-bold">Aucune suggestion en cours</p>
              <p className="text-xs opacity-75">
                Proposez un animé manquant ou votez pour les idées existantes.
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
              {filteredRequests.map(req => {
                const isUpvoted = upvotedRequestIds.has(req.id);
                const statusMeta = REQ_STATUS_META[req.status];

                return (
                  <div
                    key={req.id}
                    className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[24px] p-5 flex items-start justify-between gap-4 shadow"
                  >
                    <div className="space-y-1.5 min-w-0 flex-1">
                      <div className="flex items-center gap-2 flex-wrap">
                        <span
                          className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold ${statusMeta.cls}`}
                        >
                          {statusMeta.label}
                        </span>
                        <span className="text-[11px] opacity-65">
                          {REQ_CATEGORY_LABELS[req.category]} · {req.visitorLabel}
                        </span>
                      </div>

                      <h4 className="font-display font-bold text-base break-words">
                        {req.title}
                      </h4>

                      {req.details && (
                        <p className="text-xs opacity-80 leading-relaxed break-words">
                          {req.details}
                        </p>
                      )}

                      {req.adminNote && (
                        <p className="text-xs text-[var(--as-gold)] bg-[var(--as-surface-muted)] rounded-xl px-3 py-2 mt-2">
                          Note admin : {req.adminNote}
                        </p>
                      )}
                    </div>

                    <button
                      type="button"
                      disabled={busyId === `req-${req.id}`}
                      onClick={() => void handleToggleUpvote(req)}
                      aria-label={`Voter pour ${req.title}`}
                      className={`min-w-[54px] min-h-[56px] px-3 py-2 rounded-2xl flex flex-col items-center justify-center gap-0.5 transition-colors cursor-pointer shrink-0 ${
                        isUpvoted
                          ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] border border-[var(--as-gold)]/40'
                          : 'bg-[var(--as-surface-muted)] text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)] border border-white/10'
                      }`}
                    >
                      <ArrowBigUp className={`w-5 h-5 ${isUpvoted ? 'fill-current' : ''}`} />
                      <span className="text-xs font-bold tabular-nums">{req.upvoteCount}</span>
                    </button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      )}
    </div>
  );
};
