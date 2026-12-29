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

const SOCIAL_CACHE_TTL_MS = 2 * 60 * 1000;
let socialCacheMem: { posts: SocialPost[]; requests: AnimeRequest[]; at: number } | null = null;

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

const REQ_STATUS_META: Record<AnimeRequestStatus, { label: string; textCls: string }> = {
  pending: { label: 'En attente', textCls: 'text-white/65' },
  planned: { label: 'Prévu', textCls: 'text-[var(--as-gold)]' },
  added: { label: 'Ajouté', textCls: 'text-emerald-400' },
  rejected: { label: 'Refusé', textCls: 'text-rose-400' }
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

  const loadSocial = useCallback(async (forceRefresh = false) => {
    if (!forceRefresh && socialCacheMem && Date.now() - socialCacheMem.at < SOCIAL_CACHE_TTL_MS) {
      setPosts(socialCacheMem.posts);
      setRequests(socialCacheMem.requests);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const [fetchedPosts, fetchedRequests] = await Promise.all([
        fetchSocialPosts(),
        fetchAnimeRequests()
      ]);
      socialCacheMem = { posts: fetchedPosts, requests: fetchedRequests, at: Date.now() };
      setPosts(fetchedPosts);
      setRequests(fetchedRequests);
    } catch {
      setError('Impossible de charger le fil communautaire pour le moment.');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadSocial(false);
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
      setPosts(prev => {
        const next = prev.map(p => (p.id === post.id ? { ...p, likeCount: res.likeCount } : p));
        if (socialCacheMem) socialCacheMem = { ...socialCacheMem, posts: next };
        return next;
      });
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
      setPosts(prev => {
        const next = prev.map(p => (p.id === post.id ? { ...p, pollCounts: res.pollCounts } : p));
        if (socialCacheMem) socialCacheMem = { ...socialCacheMem, posts: next };
        return next;
      });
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
      setPosts(prev => {
        const next = prev.map(p =>
          p.id === postId ? { ...p, commentCount: p.commentCount + 1 } : p
        );
        if (socialCacheMem) socialCacheMem = { ...socialCacheMem, posts: next };
        return next;
      });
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
      setRequests(prev => {
        const next = prev.map(r => (r.id === req.id ? { ...r, upvoteCount: res.upvoteCount } : r));
        if (socialCacheMem) socialCacheMem = { ...socialCacheMem, requests: next };
        return next;
      });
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
      setRequests(prev => {
        const next = [created, ...prev];
        if (socialCacheMem) socialCacheMem = { ...socialCacheMem, requests: next };
        return next;
      });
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
      {/* Clean Editorial Header with Grouped Switch + Refresh */}
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-4 border-b border-white/[0.08] pb-5">
        <div className="space-y-1">
          <h1 className="font-display text-2xl sm:text-3xl font-extrabold text-white tracking-tight">
            Communauté
          </h1>
          <p className="text-xs sm:text-sm text-white/60 tabular-nums">
            Annonces · Sondages · Boîte à idées · {identity.visitorLabel}
          </p>
        </div>

        <div className="flex items-center gap-2 self-start sm:self-end">
          <div
            role="tablist"
            aria-label="Sections communautaires"
            className="inline-flex bg-[var(--as-surface)]/80 border border-white/[0.08] rounded-xl p-1"
          >
            <button
              type="button"
              role="tab"
              aria-selected={subTab === 'feed'}
              onClick={() => setSubTab('feed')}
              className={`min-h-[38px] px-4 rounded-lg text-xs font-medium transition-colors cursor-pointer whitespace-nowrap ${
                subTab === 'feed'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] font-semibold'
                  : 'text-white/70 hover:text-white'
              }`}
            >
              Fil d’actu · {posts.length}
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={subTab === 'ideas'}
              onClick={() => setSubTab('ideas')}
              className={`min-h-[38px] px-4 rounded-lg text-xs font-medium transition-colors cursor-pointer whitespace-nowrap ${
                subTab === 'ideas'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] font-semibold'
                  : 'text-white/70 hover:text-white'
              }`}
            >
              Idées · {requests.length}
            </button>
          </div>

          <button
            type="button"
            onClick={() => void loadSocial(true)}
            disabled={loading}
            aria-label="Actualiser la communauté"
            title="Actualiser"
            className="w-10 h-10 rounded-xl bg-[var(--as-surface)]/80 border border-white/[0.08] text-white/75 hover:text-white hover:bg-white/10 flex items-center justify-center transition-colors cursor-pointer shrink-0"
          >
            <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
          </button>
        </div>
      </div>

      {loading && posts.length === 0 && requests.length === 0 ? (
        <div className="py-16 flex flex-col items-center justify-center gap-3 text-white/70">
          <Loader2 className="w-8 h-8 animate-spin text-[#FB7185]" />
          <p className="text-sm font-medium">Chargement de la communauté…</p>
        </div>
      ) : error && posts.length === 0 ? (
        <div className="bg-[var(--as-surface)]/80 border border-white/[0.08] rounded-2xl p-8 text-center space-y-4">
          <p className="text-sm text-white/85">{error}</p>
          <button
            type="button"
            onClick={() => void loadSocial(true)}
            className="px-5 py-2.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold cursor-pointer"
          >
            Réessayer
          </button>
        </div>
      ) : subTab === 'feed' ? (
        <div className="space-y-5">
          {/* Grouped filter dropdown on small screens + clean segmented bar on desktop */}
          <div className="flex items-center justify-between gap-3">
            <div className="flex items-center gap-1 p-1 bg-[var(--as-surface)]/65 border border-white/[0.07] rounded-xl overflow-x-auto no-scrollbar max-w-full">
              <button
                type="button"
                onClick={() => setPostFilter('all')}
                className={`px-3.5 py-2 rounded-lg text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer transition-colors ${
                  postFilter === 'all'
                    ? 'bg-white/15 text-white font-semibold'
                    : 'text-white/60 hover:text-white'
                }`}
              >
                Tout
              </button>
              {(Object.keys(POST_TYPE_LABELS) as SocialPostType[]).map(t => (
                <button
                  key={t}
                  type="button"
                  onClick={() => setPostFilter(t)}
                  className={`px-3.5 py-2 rounded-lg text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer transition-colors ${
                    postFilter === t
                      ? 'bg-white/15 text-white font-semibold'
                      : 'text-white/60 hover:text-white'
                  }`}
                >
                  {POST_TYPE_LABELS[t]}
                </button>
              ))}
            </div>
          </div>

          {filteredPosts.length === 0 ? (
            <div className="bg-[var(--as-surface)]/70 border border-white/[0.08] rounded-2xl p-12 text-center space-y-2">
              <Sparkles className="w-8 h-8 text-white/40 mx-auto" />
              <p className="font-display font-bold text-white">Aucune publication pour le moment</p>
              <p className="text-xs text-white/55">
                Les actualités, sondages et quiz apparaîtront ici.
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
                    className="bg-[var(--as-surface)]/80 border border-white/[0.08] rounded-2xl p-5 sm:p-6 space-y-4 flex flex-col justify-between"
                  >
                    <div className="space-y-3">
                      {/* Clean Unboxed Metadata Header (Zero Pill Sandwiches) */}
                      <div className="flex items-center justify-between gap-2 text-xs text-white/55">
                        <div className="flex items-center gap-1.5 min-w-0">
                          <span className="font-semibold text-[#FB7185]">
                            {POST_TYPE_LABELS[post.postType]}
                          </span>
                          {post.pinned && (
                            <>
                              <span aria-hidden="true">·</span>
                              <span className="inline-flex items-center gap-1 text-[var(--as-gold)] font-medium">
                                <Pin className="w-3 h-3" />
                                Épinglé
                              </span>
                            </>
                          )}
                          <span aria-hidden="true">·</span>
                          <span className="truncate">{post.authorName}</span>
                        </div>
                        <span className="tabular-nums shrink-0">{formatDate(post.createdAt)}</span>
                      </div>

                      <h3 className="font-display text-lg font-bold text-white leading-snug">
                        {post.title}
                      </h3>

                      {post.content && (
                        <p className="text-sm text-white/80 leading-relaxed whitespace-pre-line break-words">
                          {post.content}
                        </p>
                      )}

                      {post.imageUrl && (
                        <div className="rounded-xl overflow-hidden bg-black/30">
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
                        <div className="rounded-xl overflow-hidden bg-black/40">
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
                              className="flex items-center justify-between p-3.5 text-xs font-semibold text-[#FB7185] hover:bg-white/5"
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
                                className={`relative w-full text-left rounded-xl p-3 border overflow-hidden transition-colors ${
                                  hasVoted
                                    ? isSelected
                                      ? 'border-[#FB7185]/60 bg-black/25'
                                      : 'border-white/[0.08] bg-black/20'
                                    : 'border-white/12 bg-black/20 hover:border-white/30 cursor-pointer'
                                }`}
                              >
                                {hasVoted && (
                                  <div
                                    aria-hidden="true"
                                    className={`absolute inset-y-0 left-0 transition-all duration-300 ${
                                      isQuizCorrect
                                        ? 'bg-emerald-500/25'
                                        : isSelected
                                        ? 'bg-[var(--as-accent)]/70'
                                        : 'bg-white/[0.08]'
                                    }`}
                                    style={{ width: `${pct}%` }}
                                  />
                                )}
                                <div className="relative flex items-center justify-between gap-2 text-xs sm:text-sm font-medium text-white">
                                  <span className="flex items-center gap-1.5">
                                    {hasVoted && isQuizCorrect && (
                                      <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
                                    )}
                                    <span>{option}</span>
                                  </span>
                                  {hasVoted && (
                                    <span className="tabular-nums text-xs text-white/75 shrink-0">
                                      {pct}% · {count}
                                    </span>
                                  )}
                                </div>
                              </button>
                            );
                          })}

                          {hasVoted && post.postType === 'quiz' && post.quizExplanation && (
                            <p className="text-xs text-[var(--as-gold)] bg-black/25 rounded-xl p-3">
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
                              className="inline-flex items-center gap-2 px-4 py-2 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold cursor-pointer transition-colors"
                            >
                              <Tv className="w-3.5 h-3.5" />
                              <span>Voir {linkedWork.titre_serie}</span>
                            </button>
                          )}
                          {post.actionUrl && (
                            <a
                              href={post.actionUrl}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="inline-flex items-center gap-2 px-4 py-2 rounded-xl bg-white/[0.08] hover:bg-white/15 text-white text-xs font-semibold transition-colors"
                            >
                              <ExternalLink className="w-3.5 h-3.5 text-[#FB7185]" />
                              <span>{post.actionLabel || 'En savoir plus'}</span>
                            </a>
                          )}
                        </div>
                      )}
                    </div>

                    {/* Footer actions */}
                    <div className="pt-3 border-t border-white/[0.07] space-y-3">
                      <div className="flex items-center gap-4">
                        <button
                          type="button"
                          disabled={busyId === `like-${post.id}`}
                          onClick={() => void handleToggleLike(post)}
                          className={`min-h-[38px] inline-flex items-center gap-1.5 text-xs font-semibold transition-colors cursor-pointer ${
                            isLiked ? 'text-[#FB7185]' : 'text-white/65 hover:text-white'
                          }`}
                        >
                          <Heart
                            className={`w-4 h-4 ${
                              isLiked ? 'fill-[#E11D48] text-[#E11D48]' : ''
                            }`}
                          />
                          <span className="tabular-nums">{post.likeCount}</span>
                        </button>

                        <button
                          type="button"
                          onClick={() => void handleToggleComments(post.id)}
                          className={`min-h-[38px] inline-flex items-center gap-1.5 text-xs font-semibold transition-colors cursor-pointer ${
                            isCommentsOpen ? 'text-white' : 'text-white/65 hover:text-white'
                          }`}
                        >
                          <MessageCircle className="w-4 h-4" />
                          <span className="tabular-nums">
                            {post.commentCount} commentaire{post.commentCount > 1 ? 's' : ''}
                          </span>
                        </button>
                      </div>

                      {isCommentsOpen && (
                        <div className="bg-black/25 rounded-xl p-3.5 space-y-3">
                          <div className="flex gap-2">
                            <input
                              type="text"
                              maxLength={1000}
                              value={commentDrafts[post.id] || ''}
                              onChange={e =>
                                setCommentDrafts(prev => ({ ...prev, [post.id]: e.target.value }))
                              }
                              placeholder="Réagir à cette publication…"
                              className="flex-1 h-10 bg-[var(--as-surface)]/90 border border-white/10 rounded-xl px-3.5 text-xs text-white placeholder:text-white/45 focus:outline-none focus:border-[#FB7185]/70"
                            />
                            <button
                              type="button"
                              disabled={
                                busyId === `comment-${post.id}` ||
                                !(commentDrafts[post.id] || '').trim()
                              }
                              onClick={() => void handleSubmitPostComment(post.id)}
                              aria-label="Envoyer le commentaire"
                              className="w-10 h-10 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-45 text-[var(--as-accent-text)] flex items-center justify-center cursor-pointer shrink-0"
                            >
                              {busyId === `comment-${post.id}` ? (
                                <Loader2 className="w-4 h-4 animate-spin" />
                              ) : (
                                <Send className="w-4 h-4" />
                              )}
                            </button>
                          </div>

                          {loadingCommentsId === post.id ? (
                            <p className="text-xs text-white/55 text-center py-2">Chargement…</p>
                          ) : postComments.length === 0 ? (
                            <p className="text-xs text-white/50 text-center py-2">
                              Aucun commentaire pour l’instant.
                            </p>
                          ) : (
                            <div className="space-y-2 max-h-56 overflow-y-auto divide-y divide-white/[0.06]">
                              {postComments.map(c => (
                                <div key={c.id} className="pt-2 first:pt-0 space-y-1 text-xs">
                                  <div className="flex items-center justify-between gap-2 text-white/55">
                                    <span className="font-semibold text-white/90">
                                      {c.visitorLabel}
                                    </span>
                                    <span className="tabular-nums text-[11px]">
                                      {formatDate(c.createdAt)}
                                    </span>
                                  </div>
                                  <p className="text-white/80 break-words">{c.content}</p>
                                  {c.adminReply && (
                                    <p className="text-[var(--as-gold)] text-[11px] bg-black/25 rounded-lg px-2.5 py-1.5">
                                      Admin · {c.adminReply}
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
            <div className="flex items-center gap-1 p-1 bg-[var(--as-surface)]/65 border border-white/[0.07] rounded-xl overflow-x-auto no-scrollbar">
              <button
                type="button"
                onClick={() => setReqFilter('all')}
                className={`px-3.5 py-2 rounded-lg text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer ${
                  reqFilter === 'all'
                    ? 'bg-white/15 text-white font-semibold'
                    : 'text-white/60 hover:text-white'
                }`}
              >
                Toutes
              </button>
              {(Object.keys(REQ_CATEGORY_LABELS) as AnimeRequestCategory[]).map(cat => (
                <button
                  key={cat}
                  type="button"
                  onClick={() => setReqFilter(cat)}
                  className={`px-3.5 py-2 rounded-lg text-xs font-medium whitespace-nowrap shrink-0 cursor-pointer ${
                    reqFilter === cat
                      ? 'bg-white/15 text-white font-semibold'
                      : 'text-white/60 hover:text-white'
                  }`}
                >
                  {REQ_CATEGORY_LABELS[cat]}
                </button>
              ))}
            </div>

            <button
              type="button"
              onClick={() => setShowIdeaForm(prev => !prev)}
              className="min-h-[40px] px-4 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer"
            >
              {showIdeaForm ? <X className="w-4 h-4" /> : <Plus className="w-4 h-4" />}
              <span>{showIdeaForm ? 'Fermer' : 'Proposer'}</span>
            </button>
          </div>

          {showIdeaForm && (
            <form
              onSubmit={handleCreateIdea}
              className="bg-[var(--as-surface)]/85 border border-white/12 rounded-2xl p-5 sm:p-6 space-y-4"
            >
              <div className="flex items-center gap-2 text-white font-display text-sm font-bold">
                <Lightbulb className="w-4 h-4 text-[#FB7185]" />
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
                  className="sm:col-span-2 h-11 bg-black/25 border border-white/12 rounded-xl px-4 text-sm text-white placeholder:text-white/45 focus:outline-none focus:border-[#FB7185]/70"
                />
                <select
                  value={ideaCategory}
                  onChange={e => setIdeaCategory(e.target.value as AnimeRequestCategory)}
                  className="h-11 bg-black/25 border border-white/12 rounded-xl px-4 text-sm text-white focus:outline-none focus:border-[#FB7185]/70"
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
                className="w-full bg-black/25 border border-white/12 rounded-xl p-3.5 text-sm text-white placeholder:text-white/45 focus:outline-none focus:border-[#FB7185]/70 resize-none"
              />

              <div className="flex justify-end">
                <button
                  type="submit"
                  disabled={submittingIdea}
                  className="px-5 py-2.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-50 text-[var(--as-accent-text)] text-xs font-semibold inline-flex items-center gap-2 cursor-pointer"
                >
                  {submittingIdea && <Loader2 className="w-4 h-4 animate-spin" />}
                  <span>Envoyer</span>
                </button>
              </div>
            </form>
          )}

          {filteredRequests.length === 0 ? (
            <div className="bg-[var(--as-surface)]/70 border border-white/[0.08] rounded-2xl p-12 text-center space-y-2">
              <Lightbulb className="w-8 h-8 text-white/40 mx-auto" />
              <p className="font-display font-bold text-white">Aucune suggestion en cours</p>
              <p className="text-xs text-white/55">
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
                    className="bg-[var(--as-surface)]/80 border border-white/[0.08] rounded-2xl p-5 flex items-start justify-between gap-4"
                  >
                    <div className="space-y-1.5 min-w-0 flex-1">
                      <div className="flex items-center gap-1.5 text-[11px] text-white/55 flex-wrap">
                        <span className={`font-semibold ${statusMeta.textCls}`}>
                          {statusMeta.label}
                        </span>
                        <span aria-hidden="true">·</span>
                        <span>{REQ_CATEGORY_LABELS[req.category]}</span>
                        <span aria-hidden="true">·</span>
                        <span className="truncate">{req.visitorLabel}</span>
                      </div>

                      <h4 className="font-display font-bold text-base text-white break-words">
                        {req.title}
                      </h4>

                      {req.details && (
                        <p className="text-xs text-white/70 leading-relaxed break-words">
                          {req.details}
                        </p>
                      )}

                      {req.adminNote && (
                        <p className="text-xs text-[var(--as-gold)] bg-black/25 rounded-lg px-3 py-2 mt-2">
                          Admin · {req.adminNote}
                        </p>
                      )}
                    </div>

                    <button
                      type="button"
                      disabled={busyId === `req-${req.id}`}
                      onClick={() => void handleToggleUpvote(req)}
                      aria-label={`Voter pour ${req.title}`}
                      className={`min-w-[52px] min-h-[54px] px-2.5 py-2 rounded-xl flex flex-col items-center justify-center gap-0.5 transition-colors cursor-pointer shrink-0 border ${
                        isUpvoted
                          ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] border-[#FB7185]/40'
                          : 'bg-black/20 text-white/70 hover:text-white border-white/[0.08]'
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
