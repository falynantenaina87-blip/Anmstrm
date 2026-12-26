import React, { useMemo, useState } from 'react';
import {
  Area,
  AreaChart,
  Bar,
  CartesianGrid,
  ComposedChart,
  Line,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis
} from 'recharts';
import {
  Ban,
  BarChart3,
  CheckCircle2,
  Download,
  Eye,
  EyeOff,
  Flame,
  Loader2,
  Lock,
  Play,
  RefreshCw,
  Send,
  Star,
  Trash2,
  TrendingUp,
  Trophy,
  UserCheck,
  UserMinus,
  Users
} from 'lucide-react';
import {
  buildDailySeries,
  buildDefaultMonthlyAwardMessage,
  buildTopWorks,
  buildUserLeaderboard,
  computeRatingPublishDelta,
  computeRatingSummary,
  computeUserActivitySplit,
  filterUsersByPlatform,
  formatAverageScore,
  formatMonthKey,
  formatMonthLabelFr,
  LeaderboardPeriod,
  PlatformFilter
} from '../utils/analyticsLogic';
import {
  AdminAnalyticsBundle,
  deleteAnalyticsUserAsAdmin,
  publishRatingSnapshot,
  sendMonthlyAwardNotification
} from '../services/analyticsService';
import { AdminAdvancedStatsCards } from './AdminAdvancedStatsCards';
import { sendDirectMessageToVisitor } from '../services/communityService';

interface AdminStatsSectionProps {
  bundle: AdminAnalyticsBundle | null;
  isLoading: boolean;
  onRefresh: () => void;
  onPublishedUpdated: (next: AdminAnalyticsBundle['publishedRating']) => void;
  onMonthlyAwardUpdated?: (next: NonNullable<AdminAnalyticsBundle['monthlyAward']>) => void;
  onUserDeleted?: (visitorId: string) => void;
  reports?: Array<{ workId: string; workTitle: string; reason: string; status: string }>;
  blockedVisitorIds?: string[];
  onToggleBlockVisitor?: (visitorId: string) => void;
  openReportsCount: number;
  resolvedReportsCount: number;
  totalCommentsCount: number;
  unrepliedCommentsCount: number;
  onNotify?: (msg: string) => void;
}

type DayRange = 7 | 14 | 30;

function formatDateTime(ms: number): string {
  if (!ms) return '—';
  try {
    return new Intl.DateTimeFormat('fr-FR', {
      day: '2-digit',
      month: 'short',
      hour: '2-digit',
      minute: '2-digit'
    }).format(new Date(ms));
  } catch {
    return '—';
  }
}

export const AdminStatsSection: React.FC<AdminStatsSectionProps> = ({
  bundle,
  isLoading,
  onRefresh,
  onPublishedUpdated,
  onMonthlyAwardUpdated,
  onUserDeleted,
  reports = [],
  blockedVisitorIds = [],
  onToggleBlockVisitor,
  openReportsCount,
  resolvedReportsCount,
  totalCommentsCount,
  unrepliedCommentsCount,
  onNotify
}) => {
  const [range, setRange] = useState<DayRange>(14);
  const [leaderboardPeriod, setLeaderboardPeriod] = useState<LeaderboardPeriod>('30d');
  const [platformFilter, setPlatformFilter] = useState<PlatformFilter>('all');
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [deletingUserId, setDeletingUserId] = useState<string | null>(null);
  const [publishMessage, setPublishMessage] = useState<string>(
    bundle?.publishedRating.message || 'Merci pour vos retours sur Animstream !'
  );
  const [isPublishing, setIsPublishing] = useState(false);
  const [publishError, setPublishError] = useState<string | null>(null);
  const [awardMessageDraft, setAwardMessageDraft] = useState<string>('');
  const [isSendingAward, setIsSendingAward] = useState(false);
  const [awardError, setAwardError] = useState<string | null>(null);
  const [dmTargetId, setDmTargetId] = useState<string | null>(null);
  const [dmDraft, setDmDraft] = useState<string>('');
  const [isSendingDm, setIsSendingDm] = useState(false);

  const metrics = useMemo(() => {
    const users = bundle?.users || [];
    const daily = bundle?.daily || [];
    const works = bundle?.works || [];
    const ratings = bundle?.ratings || [];

    const userSplit = computeUserActivitySplit(users);
    const series = buildDailySeries(daily, range);
    const ratingSummary = computeRatingSummary(ratings);
    const topWatched = buildTopWorks(works, 'watchCount', 6);
    const topDownloaded = buildTopWorks(works, 'downloadCount', 6);

    const totalWatched = works.reduce((acc, w) => acc + w.watchCount, 0);
    const totalDownloaded = works.reduce((acc, w) => acc + w.downloadCount, 0);
    const periodWatched = series.reduce((acc, d) => acc + d.watchedEpisodes, 0);
    const periodDownloaded = series.reduce((acc, d) => acc + d.downloadedEpisodes, 0);
    const periodNewUsers = series.reduce((acc, d) => acc + d.newUsers, 0);

    const avgWatchesPerUser =
      userSplit.total > 0 ? (totalWatched / userSplit.total).toFixed(1).replace('.', ',') : '0';

    const published = bundle?.publishedRating || {
      enabled: false,
      averageRating: 0,
      totalRatings: 0,
      starCounts: [0, 0, 0, 0, 0] as [number, number, number, number, number],
      message: '',
      publishedAt: 0,
      updatedAt: 0
    };
    const publishDelta = computeRatingPublishDelta(ratingSummary, published);

    return {
      userSplit,
      series,
      ratingSummary,
      topWatched,
      topDownloaded,
      totalWatched,
      totalDownloaded,
      periodWatched,
      periodDownloaded,
      periodNewUsers,
      avgWatchesPerUser,
      published,
      publishDelta,
      recentRatings: ratings.slice(0, 12)
    };
  }, [bundle, range]);

  const filteredUsers = useMemo(
    () => filterUsersByPlatform(bundle?.users || [], platformFilter),
    [bundle?.users, platformFilter]
  );
  const leaderboard = useMemo(
    () => buildUserLeaderboard(filteredUsers, leaderboardPeriod, Date.now(), 20),
    [filteredUsers, leaderboardPeriod]
  );
  const leaderboardLeader = leaderboard[0] || null;
  const maxLeaderboardScore = leaderboardLeader?.score || 1;
  const monthlyLeaderboardLeader = useMemo(
    () => buildUserLeaderboard(filteredUsers, '30d', Date.now(), 1)[0] || null,
    [filteredUsers]
  );
  const currentMonthKey = formatMonthKey();
  const currentMonthLabel = formatMonthLabelFr(currentMonthKey);
  const monthlyAward = bundle?.monthlyAward || null;
  const alreadyAwardedThisMonth = monthlyAward?.monthKey === currentMonthKey;
  const effectiveAwardMessage =
    awardMessageDraft.trim().length > 0
      ? awardMessageDraft
      : monthlyLeaderboardLeader
        ? buildDefaultMonthlyAwardMessage(
            monthlyLeaderboardLeader.user.visitorLabel,
            currentMonthKey,
            monthlyLeaderboardLeader.score
          )
        : '';

  const handleSendMonthlyAward = async () => {
    if (!monthlyLeaderboardLeader || alreadyAwardedThisMonth) return;
    setIsSendingAward(true);
    setAwardError(null);
    try {
      const saved = await sendMonthlyAwardNotification(
        monthlyLeaderboardLeader,
        currentMonthKey,
        effectiveAwardMessage
      );
      onMonthlyAwardUpdated?.(saved);
      setAwardMessageDraft('');
      onNotify?.(
        `Notification « Utilisateur du mois » envoyée à ${saved.winnerLabel} (#${saved.winnerShortId}).`
      );
    } catch (err) {
      const msg =
        err instanceof Error && err.message.includes('permission')
          ? 'Envoi refusé (déjà envoyé ce mois-ci ou droits admin insuffisants).'
          : 'Impossible d’envoyer la notification pour le moment.';
      setAwardError(msg);
    } finally {
      setIsSendingAward(false);
    }
  };

  const handlePublish = async (enabled: boolean) => {
    setIsPublishing(true);
    setPublishError(null);
    try {
      const saved = enabled
        ? await publishRatingSnapshot(metrics.ratingSummary, publishMessage, true)
        : await publishRatingSnapshot(
            {
              averageRating: metrics.published.averageRating,
              totalRatings: metrics.published.totalRatings,
              starCounts: metrics.published.starCounts,
              satisfactionRate: 0
            },
            metrics.published.message,
            false
          );
      onPublishedUpdated(saved);
      onNotify?.(
        enabled
          ? `Note ${formatAverageScore(saved.averageRating)}/5 publiée (${saved.totalRatings} avis).`
          : 'Note publique masquée.'
      );
    } catch {
      setPublishError('Impossible de mettre à jour la note publiée. Vérifiez la connexion admin.');
    } finally {
      setIsPublishing(false);
    }
  };

  if (isLoading && !bundle) {
    return (
      <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-12 flex items-center justify-center gap-3 text-sm text-[var(--as-surface-text)]/80">
        <Loader2 className="w-5 h-5 animate-spin text-[var(--as-gold)]" />
        <span>Chargement des statistiques…</span>
      </div>
    );
  }

  const maxTopWatched = metrics.topWatched[0]?.watchCount || 1;
  const maxTopDownloaded = metrics.topDownloaded[0]?.downloadCount || 1;
  const webPct =
    metrics.userSplit.total > 0
      ? Math.round((metrics.userSplit.webCount / metrics.userSplit.total) * 100)
      : 0;
  const androidPct = metrics.userSplit.total > 0 ? 100 - webPct : 0;

  return (
    <div className="space-y-6">
      {/* Top toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="font-display text-lg font-extrabold text-white flex items-center gap-2">
            <BarChart3 className="w-5 h-5 text-[var(--as-gold)]" />
            <span>Vue d’ensemble & Courbes</span>
          </h2>
          <p className="text-xs text-white/60 mt-0.5">
            Utilisateurs actifs calculés sur les 7 derniers jours · {metrics.periodNewUsers} nouveau(x) sur {range} j
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="inline-flex items-center p-1 rounded-xl bg-[var(--as-surface)] border border-white/10">
            {([7, 14, 30] as const).map(days => (
              <button
                key={days}
                type="button"
                onClick={() => setRange(days)}
                className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors cursor-pointer tabular-nums ${
                  range === days
                    ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                    : 'text-white/70 hover:text-white'
                }`}
              >
                {days} jours
              </button>
            ))}
          </div>

          <button
            type="button"
            onClick={onRefresh}
            disabled={isLoading}
            className="h-9 px-3.5 rounded-xl bg-[var(--as-surface)] border border-white/10 hover:border-white/25 text-xs font-semibold text-white/85 inline-flex items-center gap-2 transition-colors cursor-pointer"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />
            <span>Actualiser</span>
          </button>
        </div>
      </div>

      {/* Primary KPI Strip */}
      <div className="grid grid-cols-2 md:grid-cols-3 lg:grid-cols-6 gap-3.5">
        <div className="bg-[var(--as-surface)] border border-sky-400/25 rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-sky-300">
            <span className="text-xs font-semibold">Utilisateurs (ID)</span>
            <Users className="w-4 h-4 text-sky-400" />
          </div>
          <p className="font-display text-2xl font-extrabold text-white tabular-nums">
            {metrics.userSplit.identifiedCount.toLocaleString('fr-FR')}
          </p>
          <p className="text-[11px] text-white/55 tabular-nums">
            Android {metrics.userSplit.androidCount} · Web {metrics.userSplit.webCount}
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-white/65">
            <span className="text-xs font-semibold">Téléchargés</span>
            <Download className="w-4 h-4 text-[var(--as-gold)]" />
          </div>
          <p className="font-display text-2xl font-extrabold text-white tabular-nums">
            {metrics.totalDownloaded.toLocaleString('fr-FR')}
          </p>
          <p className="text-[11px] text-white/55 tabular-nums">
            +{metrics.periodDownloaded} sur {range} jours
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-white/65">
            <span className="text-xs font-semibold">Regardés</span>
            <Play className="w-4 h-4 text-rose-400" />
          </div>
          <p className="font-display text-2xl font-extrabold text-white tabular-nums">
            {metrics.totalWatched.toLocaleString('fr-FR')}
          </p>
          <p className="text-[11px] text-white/55 tabular-nums">
            +{metrics.periodWatched} sur {range} j · {metrics.avgWatchesPerUser} / user
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-white/65">
            <span className="text-xs font-semibold">Utilisateurs actifs</span>
            <UserCheck className="w-4 h-4 text-emerald-400" />
          </div>
          <p className="font-display text-2xl font-extrabold text-emerald-300 tabular-nums">
            {metrics.userSplit.active.toLocaleString('fr-FR')}
          </p>
          <p className="text-[11px] text-white/55 tabular-nums">
            {metrics.userSplit.retentionRate}% sur {metrics.userSplit.identifiedCount} avec ID
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-white/65">
            <span className="text-xs font-semibold">Inactifs (&gt; 7j)</span>
            <UserMinus className="w-4 h-4 text-amber-400" />
          </div>
          <p className="font-display text-2xl font-extrabold text-white tabular-nums">
            {metrics.userSplit.inactive.toLocaleString('fr-FR')}
          </p>
          <p className="text-[11px] text-white/55 tabular-nums">
            Sur {metrics.userSplit.identifiedCount} identifiés
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-[var(--as-gold)]/25 rounded-2xl p-4 space-y-2">
          <div className="flex items-center justify-between text-[var(--as-gold)]">
            <span className="text-xs font-semibold">Note moyenne</span>
            <Lock className="w-3.5 h-3.5" />
          </div>
          <p className="font-display text-2xl font-extrabold text-white tabular-nums flex items-baseline gap-1.5">
            <span>{formatAverageScore(metrics.ratingSummary.averageRating)}</span>
            <span className="text-xs font-semibold text-white/55">/ 5</span>
          </p>
          <p className="text-[11px] text-white/55 tabular-nums">
            {metrics.ratingSummary.totalRatings} avis ·{' '}
            {metrics.published.enabled ? 'Publiée' : 'Privée'}
          </p>
        </div>
      </div>

      {/* Main Curves Row */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        <div className="lg:col-span-7 bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h3 className="font-display text-sm font-bold text-white flex items-center gap-2">
                <TrendingUp className="w-4 h-4 text-rose-400" />
                <span>Épisodes regardés vs téléchargés</span>
              </h3>
              <p className="text-[11px] text-white/55">
                Évolution quotidienne sur les {range} derniers jours
              </p>
            </div>
            <div className="flex items-center gap-3 text-[11px] font-semibold">
              <span className="inline-flex items-center gap-1.5 text-rose-300">
                <span className="w-2.5 h-2.5 rounded-full bg-rose-500" />
                Regardés
              </span>
              <span className="inline-flex items-center gap-1.5 text-amber-300">
                <span className="w-2.5 h-2.5 rounded-full bg-amber-400" />
                Téléchargés
              </span>
            </div>
          </div>

          <div className="h-64 w-full min-w-0">
            <ResponsiveContainer width="100%" height="100%">
              <AreaChart data={metrics.series} margin={{ top: 8, right: 12, left: -18, bottom: 0 }}>
                <defs>
                  <linearGradient id="asWatchGrad" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="#F43F5E" stopOpacity={0.38} />
                    <stop offset="95%" stopColor="#F43F5E" stopOpacity={0} />
                  </linearGradient>
                  <linearGradient id="asDownloadGrad" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="5%" stopColor="#FBBF24" stopOpacity={0.32} />
                    <stop offset="95%" stopColor="#FBBF24" stopOpacity={0} />
                  </linearGradient>
                </defs>
                <CartesianGrid strokeDasharray="3 3" stroke="rgba(255,255,255,0.08)" vertical={false} />
                <XAxis
                  dataKey="label"
                  tick={{ fill: 'rgba(255,255,255,0.55)', fontSize: 11 }}
                  axisLine={false}
                  tickLine={false}
                  minTickGap={18}
                />
                <YAxis
                  allowDecimals={false}
                  tick={{ fill: 'rgba(255,255,255,0.5)', fontSize: 11 }}
                  axisLine={false}
                  tickLine={false}
                />
                <Tooltip
                  contentStyle={{
                    backgroundColor: '#0E0F18',
                    borderColor: 'rgba(255,255,255,0.14)',
                    borderRadius: '14px',
                    color: '#fff',
                    fontSize: '12px'
                  }}
                />
                <Area
                  type="monotone"
                  dataKey="watchedEpisodes"
                  name="Épisodes regardés"
                  stroke="#F43F5E"
                  strokeWidth={2.5}
                  fill="url(#asWatchGrad)"
                  dot={false}
                  activeDot={{ r: 4, fill: '#F43F5E' }}
                />
                <Area
                  type="monotone"
                  dataKey="downloadedEpisodes"
                  name="Épisodes téléchargés"
                  stroke="#FBBF24"
                  strokeWidth={2.5}
                  fill="url(#asDownloadGrad)"
                  dot={false}
                  activeDot={{ r: 4, fill: '#FBBF24' }}
                />
              </AreaChart>
            </ResponsiveContainer>
          </div>
        </div>

        <div className="lg:col-span-5 bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 flex flex-col justify-between gap-4">
          <div className="space-y-4">
            <div className="flex items-center justify-between gap-2">
              <div>
                <h3 className="font-display text-sm font-bold text-white flex items-center gap-2">
                  <Users className="w-4 h-4 text-emerald-400" />
                  <span>Utilisateurs actifs / jour</span>
                </h3>
                <p className="text-[11px] text-white/55">
                  Actifs quotidiens et nouveaux arrivants
                </p>
              </div>
              <div className="flex items-center gap-2.5 text-[11px] font-semibold">
                <span className="inline-flex items-center gap-1 text-emerald-300">
                  <span className="w-2 h-2 rounded-full bg-emerald-400" />
                  Actifs
                </span>
                <span className="inline-flex items-center gap-1 text-sky-300">
                  <span className="w-2 h-2 rounded-full bg-sky-400" />
                  Nouveaux
                </span>
              </div>
            </div>

            <div className="h-52 w-full min-w-0">
              <ResponsiveContainer width="100%" height="100%">
                <ComposedChart data={metrics.series} margin={{ top: 8, right: 8, left: -22, bottom: 0 }}>
                  <CartesianGrid strokeDasharray="3 3" stroke="rgba(255,255,255,0.08)" vertical={false} />
                  <XAxis
                    dataKey="label"
                    tick={{ fill: 'rgba(255,255,255,0.55)', fontSize: 11 }}
                    axisLine={false}
                    tickLine={false}
                    minTickGap={22}
                  />
                  <YAxis
                    allowDecimals={false}
                    tick={{ fill: 'rgba(255,255,255,0.5)', fontSize: 11 }}
                    axisLine={false}
                    tickLine={false}
                  />
                  <Tooltip
                    contentStyle={{
                      backgroundColor: '#0E0F18',
                      borderColor: 'rgba(255,255,255,0.14)',
                      borderRadius: '14px',
                      color: '#fff',
                      fontSize: '12px'
                    }}
                  />
                  <Bar
                    dataKey="newUsers"
                    name="Nouveaux utilisateurs"
                    fill="#38BDF8"
                    radius={[4, 4, 0, 0]}
                    maxBarSize={18}
                  />
                  <Line
                    type="monotone"
                    dataKey="activeUsers"
                    name="Utilisateurs actifs"
                    stroke="#34D399"
                    strokeWidth={2.5}
                    dot={{ r: 2.5, fill: '#34D399' }}
                  />
                </ComposedChart>
              </ResponsiveContainer>
            </div>
          </div>

          {/* Platform & Community compact footer */}
          <div className="pt-3 border-t border-white/10 space-y-2.5">
            <div className="flex items-center justify-between text-xs">
              <span className="text-white/65 font-semibold">Répartition des plateformes</span>
              <span className="text-white/85 font-semibold tabular-nums">
                Android {androidPct}% · Web {webPct}%
              </span>
            </div>
            <div className="w-full h-2 rounded-full bg-white/10 overflow-hidden flex">
              <div
                className="h-full bg-emerald-400 transition-all duration-300"
                style={{ width: `${androidPct}%` }}
              />
              <div
                className="h-full bg-sky-400 transition-all duration-300"
                style={{ width: `${webPct}%` }}
              />
            </div>
            <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-white/60 tabular-nums pt-0.5">
              <span>Signalements : {openReportsCount} ouverts · {resolvedReportsCount} réglés</span>
              <span>Commentaires : {totalCommentsCount} ({unrepliedCommentsCount} sans rép.)</span>
            </div>
          </div>
        </div>
      </div>

      {/* Top Watched & Downloaded Rankings */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
        <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <h3 className="font-display text-sm font-bold text-white flex items-center gap-2">
              <Flame className="w-4 h-4 text-rose-400" />
              <span>Animés les plus regardés</span>
            </h3>
            <span className="text-[11px] text-white/55 tabular-nums">
              Top {metrics.topWatched.length || 0}
            </span>
          </div>

          {metrics.topWatched.length === 0 ? (
            <p className="py-8 text-center text-xs text-white/55">
              Aucune lecture enregistrée pour le moment. Les chiffres apparaîtront automatiquement dès que les utilisateurs lanceront des épisodes.
            </p>
          ) : (
            <div className="space-y-3">
              {metrics.topWatched.map((work, idx) => {
                const pct = Math.max(6, Math.round((work.watchCount / maxTopWatched) * 100));
                return (
                  <div key={work.workId} className="space-y-1.5">
                    <div className="flex items-center justify-between gap-3 text-xs">
                      <div className="flex items-center gap-2.5 min-w-0">
                        <span className="w-5 text-center font-display font-extrabold text-[var(--as-gold)] tabular-nums shrink-0">
                          {idx + 1}
                        </span>
                        {work.posterUrl ? (
                          <img
                            src={work.posterUrl}
                            alt=""
                            className="w-7 h-9 rounded-md object-cover shrink-0 bg-white/5"
                            loading="lazy"
                          />
                        ) : null}
                        <span className="font-semibold text-white truncate">{work.workTitle}</span>
                      </div>
                      <span className="font-bold text-rose-300 tabular-nums shrink-0">
                        {work.watchCount.toLocaleString('fr-FR')} vues
                      </span>
                    </div>
                    <div className="h-1.5 w-full rounded-full bg-white/[0.07] overflow-hidden">
                      <div
                        className="h-full rounded-full bg-rose-500 transition-all duration-300"
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <h3 className="font-display text-sm font-bold text-white flex items-center gap-2">
              <Download className="w-4 h-4 text-[var(--as-gold)]" />
              <span>Animés les plus téléchargés</span>
            </h3>
            <span className="text-[11px] text-white/55 tabular-nums">
              Top {metrics.topDownloaded.length || 0}
            </span>
          </div>

          {metrics.topDownloaded.length === 0 ? (
            <p className="py-8 text-center text-xs text-white/55">
              Aucun téléchargement enregistré pour le moment. Les chiffres se rempliront automatiquement au fil des téléchargements.
            </p>
          ) : (
            <div className="space-y-3">
              {metrics.topDownloaded.map((work, idx) => {
                const pct = Math.max(6, Math.round((work.downloadCount / maxTopDownloaded) * 100));
                return (
                  <div key={work.workId} className="space-y-1.5">
                    <div className="flex items-center justify-between gap-3 text-xs">
                      <div className="flex items-center gap-2.5 min-w-0">
                        <span className="w-5 text-center font-display font-extrabold text-[var(--as-gold)] tabular-nums shrink-0">
                          {idx + 1}
                        </span>
                        {work.posterUrl ? (
                          <img
                            src={work.posterUrl}
                            alt=""
                            className="w-7 h-9 rounded-md object-cover shrink-0 bg-white/5"
                            loading="lazy"
                          />
                        ) : null}
                        <span className="font-semibold text-white truncate">{work.workTitle}</span>
                      </div>
                      <span className="font-bold text-amber-300 tabular-nums shrink-0">
                        {work.downloadCount.toLocaleString('fr-FR')} téléch.
                      </span>
                    </div>
                    <div className="h-1.5 w-full rounded-full bg-white/[0.07] overflow-hidden">
                      <div
                        className="h-full rounded-full bg-amber-400 transition-all duration-300"
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>

      {/* Active Users Leaderboard */}
      <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 sm:p-6 space-y-5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <h3 className="font-display text-base font-extrabold text-white flex items-center gap-2">
              <Trophy className="w-5 h-5 text-[var(--as-gold)]" />
              <span>Classement des utilisateurs les plus actifs</span>
            </h3>
            <p className="text-xs text-white/60">
              {leaderboardPeriod === 'all'
                ? 'Tous les utilisateurs identifiés depuis le début · score cumulé (1 vue = 1 pt · 1 téléch. = 2 pts · 1 jour actif = 3 pts).'
                : `Utilisateurs actifs sur les ${leaderboardPeriod === '7d' ? '7' : '30'} derniers jours, classés par score cumulé (1 vue = 1 pt · 1 téléch. = 2 pts · 1 jour actif = 3 pts).`}
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2 shrink-0">
            <div className="inline-flex items-center p-1 rounded-xl bg-[var(--as-surface-muted)] border border-white/10">
              {(
                [
                  { id: 'all', label: `Tous (${bundle?.users.length || 0})` },
                  { id: 'android', label: `Android (${metrics.userSplit.androidCount})` },
                  { id: 'web', label: `Web (${metrics.userSplit.webCount})` }
                ] as const
              ).map(option => (
                <button
                  key={option.id}
                  type="button"
                  onClick={() => setPlatformFilter(option.id)}
                  className={`px-2.5 py-1.5 rounded-lg text-xs font-semibold transition-colors cursor-pointer whitespace-nowrap ${
                    platformFilter === option.id
                      ? 'bg-[var(--as-gold)] text-slate-950'
                      : 'text-white/70 hover:text-white'
                  }`}
                >
                  {option.label}
                </button>
              ))}
            </div>

            <div className="inline-flex items-center p-1 rounded-xl bg-[var(--as-surface-muted)] border border-white/10">
              {(
                [
                  { id: '7d', label: '7 jours' },
                  { id: '30d', label: '1 mois' },
                  { id: 'all', label: 'Depuis le début' }
                ] as const
              ).map(option => (
                <button
                  key={option.id}
                  type="button"
                  onClick={() => setLeaderboardPeriod(option.id)}
                  className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors cursor-pointer whitespace-nowrap ${
                    leaderboardPeriod === option.id
                      ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                      : 'text-white/70 hover:text-white'
                  }`}
                >
                  {option.label}
                </button>
              ))}
            </div>
          </div>
        </div>

        {!leaderboardLeader ? (
          <p className="py-8 text-center text-xs text-white/55">
            Aucun utilisateur actif trouvé pour cette période.
          </p>
        ) : (
          <div className="space-y-4">
            {/* #1 Leader highlight banner */}
            <div className="bg-amber-400/[0.08] border border-amber-400/30 rounded-2xl p-4 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div className="flex items-center gap-3.5 min-w-0">
                  <div className="w-11 h-11 rounded-2xl bg-amber-400/20 border border-amber-400/40 flex items-center justify-center shrink-0">
                    <Trophy className="w-5 h-5 text-amber-300" />
                  </div>
                  <div className="min-w-0 space-y-0.5">
                    <div className="flex items-center gap-2 flex-wrap">
                      <span className="text-[11px] font-extrabold uppercase tracking-wide text-amber-300">
                        #1 plus actif
                      </span>
                      <span className="text-[10px] font-semibold uppercase text-white/55">
                        {leaderboardLeader.user.platform === 'android' ? 'Android' : 'Web'}
                      </span>
                    </div>
                    <p className="font-display text-base font-extrabold text-white truncate">
                      {leaderboardLeader.user.visitorLabel || 'Utilisateur'}{' '}
                      <span className="text-xs font-semibold text-white/45 tabular-nums">
                        ({leaderboardLeader.user.visitorId.slice(-4)})
                      </span>
                    </p>
                    <p className="text-[11px] text-white/65 tabular-nums">
                      {leaderboardLeader.user.activeDaysCount} j actifs · {leaderboardLeader.user.watchedCount} vus · {leaderboardLeader.user.downloadedCount} téléch. · Dernière activité : {formatDateTime(leaderboardLeader.user.lastActiveAt)}
                    </p>
                  </div>
                </div>
                <div className="text-right shrink-0">
                  <p className="font-display text-2xl font-extrabold text-amber-300 tabular-nums leading-none">
                    {leaderboardLeader.score.toLocaleString('fr-FR')}
                  </p>
                  <p className="text-[11px] font-semibold text-amber-200/75 mt-1">pts</p>
                </div>
              </div>

              {/* Monthly award in-app notification control */}
              {leaderboardPeriod === '30d' && monthlyLeaderboardLeader && (
                <div className="pt-3 border-t border-amber-400/20 space-y-2.5">
                  <div className="flex flex-wrap items-center justify-between gap-2 text-[11px]">
                    <span className="font-bold text-amber-200">
                      Notification in-app · Utilisateur du mois ({currentMonthLabel})
                    </span>
                    <span className="text-white/55">
                      Apparaît dans la cloche du gagnant (Web & Android, 30 j)
                    </span>
                  </div>

                  {alreadyAwardedThisMonth && monthlyAward ? (
                    <div className="flex items-center gap-2 text-xs font-semibold text-emerald-300">
                      <CheckCircle2 className="w-4 h-4 shrink-0" />
                      <span>
                        Déjà envoyé pour {currentMonthLabel} à {monthlyAward.winnerLabel} (#{monthlyAward.winnerShortId}) · {monthlyAward.winnerScore} pts
                      </span>
                    </div>
                  ) : (
                    <>
                      <div className="flex flex-col sm:flex-row gap-2">
                        <input
                          type="text"
                          maxLength={500}
                          value={effectiveAwardMessage}
                          onChange={e => setAwardMessageDraft(e.target.value)}
                          placeholder="Message de félicitations..."
                          aria-label="Message de félicitations pour l’utilisateur du mois"
                          className="flex-1 h-10 bg-[var(--as-surface)] border border-white/15 rounded-xl px-3.5 text-xs text-white placeholder:text-white/40 focus:outline-none focus:border-amber-400"
                        />
                        <button
                          type="button"
                          disabled={isSendingAward || effectiveAwardMessage.trim().length === 0}
                          onClick={() => void handleSendMonthlyAward()}
                          className="h-10 px-4 rounded-xl bg-amber-400 hover:bg-amber-300 disabled:opacity-45 text-slate-950 text-xs font-extrabold inline-flex items-center justify-center gap-2 transition-colors cursor-pointer shrink-0"
                        >
                          {isSendingAward ? (
                            <Loader2 className="w-4 h-4 animate-spin" />
                          ) : (
                            <Send className="w-3.5 h-3.5" />
                          )}
                          <span>Féliciter le #1</span>
                        </button>
                      </div>
                      {awardError && (
                        <p role="alert" className="text-xs font-semibold text-rose-400">
                          {awardError}
                        </p>
                      )}
                    </>
                  )}
                </div>
              )}
            </div>

            {/* Top 10 ranked rows */}
            <div className="space-y-2.5">
              {leaderboard.map(entry => {
                const pct = Math.max(6, Math.round((entry.score / Math.max(1, maxLeaderboardScore)) * 100));
                const shortId = entry.user.visitorId.slice(-4);
                const rankBadgeClass =
                  entry.rank === 1
                    ? 'bg-amber-400/20 text-amber-300 border-amber-400/40'
                    : entry.rank === 2
                      ? 'bg-slate-300/20 text-slate-200 border-slate-300/35'
                      : entry.rank === 3
                        ? 'bg-orange-400/20 text-orange-300 border-orange-400/35'
                        : 'bg-white/[0.06] text-white/65 border-white/10';
                const barColorClass =
                  entry.rank === 1
                    ? 'bg-amber-400'
                    : entry.rank === 2
                      ? 'bg-slate-300'
                      : entry.rank === 3
                        ? 'bg-orange-400'
                        : 'bg-sky-400/80';

                return (
                  <div
                    key={entry.user.visitorId}
                    className="bg-[var(--as-surface-muted)] border border-white/[0.08] rounded-2xl p-3 space-y-2"
                  >
                    <div className="flex items-center justify-between gap-3">
                      <div className="flex items-center gap-2.5 min-w-0">
                        <span
                          className={`w-7 h-7 rounded-xl border text-xs font-extrabold tabular-nums flex items-center justify-center shrink-0 ${rankBadgeClass}`}
                        >
                          {entry.rank}
                        </span>
                        <div className="min-w-0">
                          <div className="flex items-center gap-2">
                            <span className="text-xs font-bold text-white truncate">
                              {entry.user.visitorLabel || 'Utilisateur'}
                            </span>
                            <span className="text-[10px] font-semibold text-white/40 tabular-nums shrink-0">
                              #{shortId}
                            </span>
                            <span className="text-[10px] font-semibold uppercase text-white/50 shrink-0">
                              {entry.user.platform === 'android' ? 'Android' : 'Web'}
                            </span>
                          </div>
                          <p className="text-[11px] text-white/55 tabular-nums truncate">
                            {entry.user.activeDaysCount} j actifs · {entry.user.watchedCount} vus · {entry.user.downloadedCount} téléch. · {formatDateTime(entry.user.lastActiveAt)}
                          </p>
                        </div>
                      </div>
                      <span className="text-xs font-extrabold text-white tabular-nums shrink-0">
                        {entry.score.toLocaleString('fr-FR')} <span className="text-white/50 font-semibold">pts</span>
                      </span>
                    </div>
                    <div className="h-1.5 w-full rounded-full bg-white/[0.07] overflow-hidden">
                      <div
                        className={`h-full rounded-full transition-all duration-300 ${barColorClass}`}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                    <div className="flex flex-wrap items-center justify-end gap-2 pt-0.5">
                      <button
                        type="button"
                        onClick={() => {
                          setDmTargetId(prev => (prev === entry.user.visitorId ? null : entry.user.visitorId));
                          setDmDraft('');
                        }}
                        className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-white/[0.06] hover:bg-white/[0.12] text-[11px] font-semibold text-white/85 cursor-pointer transition-colors"
                      >
                        <Send className="w-3 h-3 text-[var(--as-gold)]" />
                        Message
                      </button>
                      {onToggleBlockVisitor && (
                        <button
                          type="button"
                          onClick={() => onToggleBlockVisitor(entry.user.visitorId)}
                          className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-[11px] font-semibold cursor-pointer transition-colors ${
                            blockedVisitorIds.includes(entry.user.visitorId)
                              ? 'bg-emerald-500/20 text-emerald-300 hover:bg-emerald-500/30'
                              : 'bg-rose-500/15 text-rose-300 hover:bg-rose-500/25'
                          }`}
                        >
                          <Ban className="w-3 h-3" />
                          {blockedVisitorIds.includes(entry.user.visitorId) ? 'Débloquer' : 'Bloquer'}
                        </button>
                      )}
                      {confirmDeleteId === entry.user.visitorId ? (
                        <div className="inline-flex items-center gap-1.5">
                          <button
                            type="button"
                            disabled={deletingUserId === entry.user.visitorId}
                            onClick={() => {
                              void (async () => {
                                setDeletingUserId(entry.user.visitorId);
                                try {
                                  await deleteAnalyticsUserAsAdmin(entry.user.visitorId);
                                  onUserDeleted?.(entry.user.visitorId);
                                  setConfirmDeleteId(null);
                                  onNotify?.(
                                    `Utilisateur ${entry.user.visitorLabel || `#${shortId}`} supprimé des statistiques.`
                                  );
                                } catch (err) {
                                  onNotify?.(
                                    err instanceof Error ? err.message : 'Échec de la suppression.'
                                  );
                                } finally {
                                  setDeletingUserId(null);
                                }
                              })();
                            }}
                            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-rose-600 hover:bg-rose-500 text-white text-[11px] font-bold cursor-pointer disabled:opacity-50"
                          >
                            {deletingUserId === entry.user.visitorId ? (
                              <Loader2 className="w-3 h-3 animate-spin" />
                            ) : (
                              'Confirmer'
                            )}
                          </button>
                          <button
                            type="button"
                            disabled={deletingUserId === entry.user.visitorId}
                            onClick={() => setConfirmDeleteId(null)}
                            className="px-2 py-1 rounded-lg bg-white/[0.06] hover:bg-white/[0.12] text-[11px] font-semibold text-white/75 cursor-pointer"
                          >
                            Annuler
                          </button>
                        </div>
                      ) : (
                        <button
                          type="button"
                          onClick={() => setConfirmDeleteId(entry.user.visitorId)}
                          className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-white/[0.05] hover:bg-rose-500/20 text-[11px] font-semibold text-white/60 hover:text-rose-300 cursor-pointer transition-colors"
                          title="Supprimer cet utilisateur de test ou doublon"
                        >
                          <Trash2 className="w-3 h-3" />
                          Supprimer
                        </button>
                      )}
                    </div>
                    {dmTargetId === entry.user.visitorId && (
                      <div className="flex items-center gap-2 pt-1">
                        <input
                          type="text"
                          maxLength={500}
                          value={dmDraft}
                          onChange={e => setDmDraft(e.target.value)}
                          placeholder={`Message privé à ${entry.user.visitorLabel || 'Utilisateur'}…`}
                          className="flex-1 h-9 rounded-lg bg-[#0C0E14] border border-white/15 px-3 text-xs text-white placeholder:text-white/40 focus:outline-none focus:border-[var(--as-accent)]"
                        />
                        <button
                          type="button"
                          disabled={isSendingDm || !dmDraft.trim()}
                          onClick={() => {
                            void (async () => {
                              setIsSendingDm(true);
                              try {
                                await sendDirectMessageToVisitor(
                                  entry.user.visitorId,
                                  'Message de l’administrateur',
                                  dmDraft
                                );
                                setDmDraft('');
                                setDmTargetId(null);
                                onNotify?.(`Message envoyé à ${entry.user.visitorLabel || `#${shortId}`}.`);
                              } catch (err) {
                                onNotify?.(err instanceof Error ? err.message : 'Échec d’envoi.');
                              } finally {
                                setIsSendingDm(false);
                              }
                            })();
                          }}
                          className="h-9 px-3 rounded-lg bg-[var(--as-accent)] text-[var(--as-accent-text)] text-xs font-bold disabled:opacity-50 cursor-pointer shrink-0"
                        >
                          {isSendingDm ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : 'Envoyer'}
                        </button>
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>

      {/* App Rating (3-day prompt) — Private Results & Publishable Snapshot */}
      <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 sm:p-6 space-y-6">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <h3 className="font-display text-base font-extrabold text-white flex items-center gap-2">
              <Star className="w-5 h-5 text-[var(--as-gold)] fill-[var(--as-gold)]" />
              <span>Appréciation de l’application (fenêtre à J+3)</span>
            </h3>
            <p className="text-xs text-white/65">
              Les votes bruts sont visibles uniquement ici. Publiez pour figer et afficher le résultat exact du moment dans « À propos ».
            </p>
          </div>
          <span className="inline-flex items-center gap-1.5 text-xs font-semibold text-white/75">
            {metrics.published.enabled ? (
              <>
                <Eye className="w-4 h-4 text-emerald-400" />
                <span className="text-emerald-300">Note publiée</span>
              </>
            ) : (
              <>
                <EyeOff className="w-4 h-4 text-white/50" />
                <span>Non publiée</span>
              </>
            )}
          </span>
        </div>

        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          {/* Left: Private live summary + star distribution */}
          <div className="lg:col-span-6 space-y-4">
            <div className="flex items-center gap-5">
              <div className="text-center shrink-0">
                <p className="font-display text-4xl font-extrabold text-white tabular-nums leading-none">
                  {formatAverageScore(metrics.ratingSummary.averageRating)}
                </p>
                <div className="flex items-center justify-center gap-0.5 mt-2">
                  {[1, 2, 3, 4, 5].map(n => (
                    <Star
                      key={n}
                      className={`w-3.5 h-3.5 ${
                        n <= Math.round(metrics.ratingSummary.averageRating)
                          ? 'text-[var(--as-gold)] fill-[var(--as-gold)]'
                          : 'text-white/20'
                      }`}
                    />
                  ))}
                </div>
                <p className="text-[11px] text-white/55 mt-1 tabular-nums">
                  {metrics.ratingSummary.totalRatings} note(s)
                </p>
              </div>

              <div className="flex-1 space-y-2">
                {[5, 4, 3, 2, 1].map(star => {
                  const count = metrics.ratingSummary.starCounts[star - 1];
                  const pct =
                    metrics.ratingSummary.totalRatings > 0
                      ? Math.round((count / metrics.ratingSummary.totalRatings) * 100)
                      : 0;
                  return (
                    <div key={star} className="flex items-center gap-2.5 text-xs">
                      <span className="w-6 font-semibold text-white/80 tabular-nums shrink-0">
                        {star}★
                      </span>
                      <div className="flex-1 h-2 rounded-full bg-white/[0.08] overflow-hidden">
                        <div
                          className="h-full rounded-full bg-[var(--as-gold)] transition-all duration-300"
                          style={{ width: `${pct}%` }}
                        />
                      </div>
                      <span className="w-14 text-right text-[11px] text-white/60 tabular-nums shrink-0">
                        {count} ({pct}%)
                      </span>
                    </div>
                  );
                })}
              </div>
            </div>

            {metrics.ratingSummary.totalRatings > 0 && (
              <p className="text-xs text-emerald-300/90 font-semibold tabular-nums">
                Taux de satisfaction (4★ et 5★) : {metrics.ratingSummary.satisfactionRate}%
              </p>
            )}
          </div>

          {/* Right: Publish snapshot control */}
          <div className="lg:col-span-6 bg-[var(--as-surface-muted)] border border-white/10 rounded-2xl p-4 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <span className="font-bold text-white">Instantané public</span>
              {metrics.published.enabled ? (
                <span className="text-white/65 tabular-nums">
                  Actuel : <strong className="text-[var(--as-gold)]">{formatAverageScore(metrics.published.averageRating)}/5</strong> ({metrics.published.totalRatings} avis) · {formatDateTime(metrics.published.publishedAt)}
                </span>
              ) : (
                <span className="text-white/50">Aucun résultat visible publiquement</span>
              )}
            </div>

            {metrics.publishDelta.hasUnpublishedChanges && metrics.ratingSummary.totalRatings > 0 && (
              <p className="text-[11px] font-semibold text-amber-300">
                {metrics.published.enabled
                  ? `Nouvelles notes non publiées (${metrics.publishDelta.countDiff >= 0 ? '+' : ''}${metrics.publishDelta.countDiff} avis depuis la dernière publication).`
                  : 'Prêt à être publié : le score exact ci-contre sera figé pour les utilisateurs.'}
              </p>
            )}

            <div>
              <label
                htmlFor="publish-rating-message"
                className="block text-[11px] font-semibold text-white/70 mb-1"
              >
                Message affiché avec la note publiée (optionnel)
              </label>
              <input
                id="publish-rating-message"
                type="text"
                maxLength={300}
                value={publishMessage}
                onChange={e => setPublishMessage(e.target.value)}
                placeholder="Merci pour vos retours sur Animstream !"
                className="w-full h-10 bg-[var(--as-surface)] border border-white/15 rounded-xl px-3.5 text-xs text-white placeholder:text-white/40 focus:outline-none focus:border-[var(--as-gold)]"
              />
            </div>

            {publishError && (
              <p role="alert" className="text-xs font-semibold text-rose-400">
                {publishError}
              </p>
            )}

            <div className="flex flex-wrap items-center gap-2.5">
              <button
                type="button"
                disabled={isPublishing || metrics.ratingSummary.totalRatings === 0}
                onClick={() => void handlePublish(true)}
                className="h-10 px-4 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-45 text-[var(--as-accent-text)] text-xs font-bold inline-flex items-center gap-2 transition-colors cursor-pointer"
              >
                {isPublishing ? (
                  <Loader2 className="w-4 h-4 animate-spin" />
                ) : (
                  <Send className="w-3.5 h-3.5" />
                )}
                <span>
                  {metrics.published.enabled ? 'Republier le score actuel' : 'Publier la note actuelle'}
                </span>
              </button>

              {metrics.published.enabled && (
                <button
                  type="button"
                  disabled={isPublishing}
                  onClick={() => void handlePublish(false)}
                  className="h-10 px-3.5 rounded-xl border border-white/15 hover:border-white/30 text-xs font-semibold text-white/80 hover:text-white inline-flex items-center gap-2 transition-colors cursor-pointer"
                >
                  <EyeOff className="w-3.5 h-3.5" />
                  <span>Masquer</span>
                </button>
              )}
            </div>
          </div>
        </div>

        {/* Recent Private Rating Feedbacks */}
        {metrics.recentRatings.length > 0 && (
          <div className="pt-4 border-t border-white/10 space-y-3">
            <h4 className="font-display text-xs font-bold text-white/80">
              Derniers avis reçus ({metrics.recentRatings.length})
            </h4>
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
              {metrics.recentRatings.map(item => (
                <div
                  key={item.visitorId}
                  className="bg-[var(--as-surface-muted)] border border-white/[0.08] rounded-2xl p-3.5 space-y-1.5"
                >
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <div className="flex items-center gap-2 min-w-0">
                      <span className="font-bold text-[var(--as-gold)] tabular-nums shrink-0">
                        {item.stars}★
                      </span>
                      <span className="font-semibold text-white truncate">{item.visitorLabel}</span>
                      <span className="text-[10px] font-semibold text-white/50 uppercase">
                        {item.platform}
                      </span>
                    </div>
                    <span className="text-[11px] text-white/45 tabular-nums shrink-0">
                      {formatDateTime(item.createdAt)}
                    </span>
                  </div>
                  {item.comment ? (
                    <p className="text-xs text-white/80 leading-relaxed whitespace-pre-line">
                      {item.comment}
                    </p>
                  ) : (
                    <p className="text-[11px] text-white/40 italic">Note sans commentaire</p>
                  )}
                </div>
              ))}
            </div>
          </div>
        )}
      </div>

      {/* Statistiques avancées : versions, rétention, comparaison, jours actifs, top signalés, santé lecteurs */}
      {bundle && (
        <AdminAdvancedStatsCards
          users={bundle.users}
          daily={bundle.daily}
          servers={bundle.servers || []}
          reports={reports}
          selectedDays={range}
        />
      )}
    </div>
  );
};
