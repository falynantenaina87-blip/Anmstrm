import React, { useCallback, useEffect, useState } from 'react';
import { onAuthStateChanged, signInWithPopup, signOut, User } from 'firebase/auth';
import {
  ArrowLeft,
  BarChart3,
  CheckCircle2,
  CloudDownload,
  Flag,
  Heart,
  Loader2,
  LogIn,
  LogOut,
  MessageSquare,
  RefreshCw,
  Send,
  ShieldAlert,
  ShieldCheck,
  Sliders,
  Trash2
} from 'lucide-react';
import { auth, googleProvider } from '../firebase';
import { AdminStatsSection } from './AdminStatsSection';
import { AdminRemoteControlPanel } from './AdminRemoteControlPanel';
import { AdminAnalyticsBundle, fetchAdminAnalyticsBundle } from '../services/analyticsService';
import {
  fetchBroadcastConfig,
  fetchRemoteControlConfig,
  saveRemoteControlConfigAsAdmin
} from '../services/remoteControlService';
import {
  BroadcastNotificationConfig,
  DEFAULT_BROADCAST_CONFIG,
  DEFAULT_REMOTE_CONTROL_CONFIG,
  RemoteControlConfig
} from '../utils/remoteControlLogic';
import {
  AnimeComment,
  AnimeReport,
  AppUpdateConfig,
  DEFAULT_APP_UPDATE,
  DEFAULT_MONETIZATION,
  deleteCommentAsAdmin,
  fetchAllReportsForAdmin,
  fetchAppUpdateConfig,
  fetchMonetizationConfig,
  fetchRecentCommentsForAdmin,
  MonetizationConfig,
  replyToCommentAsAdmin,
  ReportReason,
  resolveReportAndNotify,
  saveAppUpdateConfigAsAdmin,
  saveMonetizationConfigAsAdmin
} from '../services/communityService';
import { isAppObsolete } from '../utils/appConfigHelpers';
import {
  clearAdminCache,
  getAdminCacheSnapshot,
  loadAdminCacheWithDedupe,
  subscribeAdminCache,
  updateAdminCache
} from '../utils/adminCache';

interface AdminViewProps {
  onExit: () => void;
  onNotify?: (msg: string) => void;
}

type AdminTab = 'stats' | 'reports' | 'comments' | 'donations' | 'updates' | 'control';

const REASON_LABELS: Record<ReportReason, string> = {
  indisponible: 'Indisponible',
  lecture: 'Erreur de lecture',
  langue: 'Langue / Épisode',
  autre: 'Autre'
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

export const AdminView: React.FC<AdminViewProps> = ({ onExit, onNotify }) => {
  const [adminUser, setAdminUser] = useState<User | null>(auth.currentUser);
  const [authReady, setAuthReady] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);
  const [isSigningIn, setIsSigningIn] = useState(false);

  const [activeTab, setActiveTab] = useState<AdminTab>('stats');
  const [reportFilter, setReportFilter] = useState<'open' | 'resolved' | 'all'>('open');
  const [commentFilter, setCommentFilter] = useState<'unreplied' | 'all'>('unreplied');

  const initialCache = getAdminCacheSnapshot();
  const [reports, setReports] = useState<AnimeReport[]>(initialCache.reports);
  const [comments, setComments] = useState<AnimeComment[]>(initialCache.comments);
  const [analyticsBundle, setAnalyticsBundle] = useState<AdminAnalyticsBundle | null>(
    initialCache.analyticsBundle
  );
  const [isLoadingStats, setIsLoadingStats] = useState(false);
  const [monetizationConfig, setMonetizationConfig] =
    useState<MonetizationConfig>(initialCache.monetizationConfig || DEFAULT_MONETIZATION);
  const [updateConfig, setUpdateConfig] = useState<AppUpdateConfig>(
    initialCache.updateConfig || DEFAULT_APP_UPDATE
  );
  const [remoteConfig, setRemoteConfig] = useState<RemoteControlConfig>(
    initialCache.remoteControlConfig || DEFAULT_REMOTE_CONTROL_CONFIG
  );
  const [broadcastConfig, setBroadcastConfig] = useState<BroadcastNotificationConfig>(
    initialCache.broadcastConfig || DEFAULT_BROADCAST_CONFIG
  );
  const [isSavingConfig, setIsSavingConfig] = useState(false);
  const [isLoadingData, setIsLoadingData] = useState(false);
  const [isTabSyncing, setIsTabSyncing] = useState(false);
  const [lastSyncedAt, setLastSyncedAt] = useState<number>(initialCache.loadedAt);
  const [dataError, setDataError] = useState<string | null>(null);

  const [noteDrafts, setNoteDrafts] = useState<Record<string, string>>({});
  const [replyDrafts, setReplyDrafts] = useState<Record<string, string>>({});
  const [busyId, setBusyId] = useState<string | null>(null);

  useEffect(() => {
    const unsub = subscribeAdminCache(snap => {
      setReports(snap.reports);
      setComments(snap.comments);
      setAnalyticsBundle(snap.analyticsBundle);
      setMonetizationConfig(snap.monetizationConfig);
      setUpdateConfig(snap.updateConfig);
      setRemoteConfig(snap.remoteControlConfig);
      setBroadcastConfig(snap.broadcastConfig);
      if (snap.loadedAt > 0) setLastSyncedAt(snap.loadedAt);
    });
    return unsub;
  }, []);

  useEffect(() => {
    const unsub = onAuthStateChanged(auth, user => {
      setAdminUser(user);
      setAuthReady(true);
      if (!user) {
        clearAdminCache();
      }
    });
    return unsub;
  }, []);

  const loadStatsOnly = useCallback(async () => {
    if (!adminUser) return;
    setIsLoadingStats(true);
    try {
      const bundle = await fetchAdminAnalyticsBundle();
      setAnalyticsBundle(bundle);
      updateAdminCache({ analyticsBundle: bundle });
    } catch {
      // Laisser les erreurs globales remonter uniquement si les autres appels échouent aussi
    } finally {
      setIsLoadingStats(false);
    }
  }, [adminUser]);

  const loadAdminData = useCallback(async (force = true) => {
    if (!adminUser) return;
    const hasCached = getAdminCacheSnapshot().loadedAt > 0;
    if (!hasCached || force) {
      setIsLoadingData(true);
    }
    setIsLoadingStats(!getAdminCacheSnapshot().analyticsBundle || force);
    setDataError(null);
    try {
      await loadAdminCacheWithDedupe(async () => {
        const [
          fetchedReports,
          fetchedComments,
          fetchedMoney,
          fetchedUpdate,
          fetchedRemote,
          fetchedBroadcast,
          fetchedStats
        ] = await Promise.all([
          fetchAllReportsForAdmin(),
          fetchRecentCommentsForAdmin(),
          fetchMonetizationConfig(),
          fetchAppUpdateConfig(),
          fetchRemoteControlConfig(),
          fetchBroadcastConfig(),
          fetchAdminAnalyticsBundle().catch(() => null)
        ]);
        const resolvedUpdate =
          fetchedUpdate.updatedAt > 0
            ? fetchedUpdate
            : { ...fetchedUpdate, latestVersionCode: 14, latestVersionName: '1.4.7' };
        return {
          reports: fetchedReports,
          comments: fetchedComments,
          monetizationConfig: fetchedMoney,
          updateConfig: resolvedUpdate,
          remoteControlConfig: fetchedRemote,
          broadcastConfig: fetchedBroadcast,
          ...(fetchedStats ? { analyticsBundle: fetchedStats } : {})
        };
      }, force);
    } catch {
      setDataError(
        'Accès refusé ou erreur de chargement. Connectez-vous avec le compte administrateur autorisé.'
      );
    } finally {
      setIsLoadingData(false);
      setIsLoadingStats(false);
      setIsTabSyncing(false);
    }
  }, [adminUser]);

  const handleSelectTab = useCallback(
    (tab: AdminTab) => {
      setActiveTab(tab);
      setIsTabSyncing(true);
      window.setTimeout(() => {
        setIsTabSyncing(false);
      }, 280);
      if (adminUser) {
        void loadAdminData(false);
      }
    },
    [adminUser, loadAdminData]
  );

  useEffect(() => {
    if (authReady && adminUser) {
      void loadAdminData(false);
    }
  }, [authReady, adminUser, loadAdminData]);

  const handleGoogleSignIn = async () => {
    setIsSigningIn(true);
    setAuthError(null);
    try {
      await signInWithPopup(auth, googleProvider);
    } catch {
      setAuthError('Connexion Google annulée ou bloquée par le navigateur.');
    } finally {
      setIsSigningIn(false);
    }
  };

  const handleResolveReport = async (report: AnimeReport) => {
    setBusyId(report.id);
    try {
      const note = noteDrafts[report.id] || '';
      await resolveReportAndNotify(report, note);
      const nextReports = reports.map(r =>
        r.id === report.id
          ? { ...r, status: 'resolved' as const, adminNote: note.trim(), resolvedAt: Date.now() }
          : r
      );
      setReports(nextReports);
      updateAdminCache({ reports: nextReports });
      onNotify?.(`Signalement réglé. ${report.visitorLabel} a été notifié.`);
    } catch {
      setDataError('Impossible de marquer ce signalement comme réglé.');
    } finally {
      setBusyId(null);
    }
  };

  const handleSendReply = async (comment: AnimeComment) => {
    const text = (replyDrafts[comment.id] ?? comment.adminReply ?? '').trim();
    if (!text) return;
    setBusyId(comment.id);
    try {
      await replyToCommentAsAdmin(comment.id, text);
      const nextComments = comments.map(c =>
        c.id === comment.id
          ? { ...c, adminReply: text, adminRepliedAt: Date.now() }
          : c
      );
      setComments(nextComments);
      updateAdminCache({ comments: nextComments });
      onNotify?.('Réponse administrateur publiée.');
    } catch {
      setDataError('Impossible d’enregistrer la réponse.');
    } finally {
      setBusyId(null);
    }
  };

  const handleDeleteComment = async (commentId: string) => {
    setBusyId(commentId);
    try {
      await deleteCommentAsAdmin(commentId);
      const nextComments = comments.filter(c => c.id !== commentId);
      setComments(nextComments);
      updateAdminCache({ comments: nextComments });
      onNotify?.('Commentaire supprimé.');
    } catch {
      setDataError('Impossible de supprimer ce commentaire.');
    } finally {
      setBusyId(null);
    }
  };

  const openReportsCount = reports.filter(r => r.status === 'open').length;
  const resolvedReportsCount = reports.filter(r => r.status === 'resolved').length;
  const unrepliedCount = comments.filter(c => !c.adminReply).length;

  const visibleReports = reports.filter(r =>
    reportFilter === 'all' ? true : r.status === reportFilter
  );
  const visibleComments = comments.filter(c =>
    commentFilter === 'all' ? true : !c.adminReply
  );

  return (
    <div className="space-y-8 pb-16">
      {/* Header */}
      <div className="bg-[#11131B] border border-white/[0.07] rounded-3xl p-6 md:p-8 flex flex-col lg:flex-row items-start lg:items-center justify-between gap-6">
        <div className="flex items-start gap-4">
          <div className="w-12 h-12 rounded-2xl bg-rose-600/15 border border-rose-500/20 text-rose-400 flex items-center justify-center shrink-0">
            <ShieldCheck className="w-6 h-6" />
          </div>
          <div className="space-y-1.5">
            <p className="text-xs font-semibold text-rose-400 tracking-wide">
              Espace privé
            </p>
            <h1 className="font-display text-2xl md:text-3xl font-extrabold text-white">
              Section Administrateur
            </h1>
            <p className="text-zinc-400 text-sm max-w-xl">
              Consultez les signalements d’animés, marquez-les comme réglés pour notifier les utilisateurs et répondez aux commentaires.
            </p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-3 shrink-0">
          {adminUser && (
            <>
              <button
                type="button"
                onClick={() => void loadAdminData()}
                disabled={isLoadingData}
                className="inline-flex items-center gap-2 px-4 py-2.5 rounded-xl bg-[#0C0E14] border border-white/[0.08] text-xs font-semibold text-zinc-200 hover:text-white transition-colors cursor-pointer"
              >
                <RefreshCw className={`w-4 h-4 ${isLoadingData ? 'animate-spin' : ''}`} />
                Actualiser
              </button>
              <button
                type="button"
                onClick={() => void signOut(auth)}
                className="inline-flex items-center gap-2 px-3.5 py-2.5 rounded-xl bg-[#0C0E14] border border-white/[0.08] text-xs font-semibold text-zinc-400 hover:text-white transition-colors cursor-pointer"
                title={adminUser.email || 'Déconnexion Google'}
              >
                <LogOut className="w-4 h-4" />
                Déconnecter Google
              </button>
            </>
          )}

          <button
            type="button"
            onClick={onExit}
            className="inline-flex items-center gap-2 px-4 py-2.5 rounded-xl bg-rose-600 hover:bg-rose-500 text-sm font-semibold text-white transition-colors cursor-pointer"
          >
            <ArrowLeft className="w-4 h-4" />
            Quitter l’administration
          </button>
        </div>
      </div>

      {/* Firebase Admin Auth Gate */}
      {!adminUser ? (
        <div className="bg-[#11131B] border border-white/[0.07] rounded-3xl p-8 text-center space-y-4">
          <div className="w-12 h-12 rounded-2xl bg-rose-600/15 border border-rose-500/20 text-rose-400 flex items-center justify-center mx-auto">
            <LogIn className="w-6 h-6" />
          </div>
          <div className="space-y-1.5 max-w-md mx-auto">
            <h2 className="font-display text-lg font-bold text-white">
              Connexion administrateur requise
            </h2>
            <p className="text-sm text-zinc-400">
              Connectez votre compte Google administrateur pour autoriser la lecture des signalements, l’envoi des notifications et les réponses aux commentaires.
            </p>
          </div>
          {authError && (
            <p role="alert" className="text-xs font-medium text-rose-400">
              {authError}
            </p>
          )}
          <button
            type="button"
            onClick={handleGoogleSignIn}
            disabled={isSigningIn || !authReady}
            className="inline-flex items-center gap-2 px-5 py-3 rounded-xl bg-rose-600 hover:bg-rose-500 disabled:opacity-60 text-white text-sm font-semibold transition-colors cursor-pointer"
          >
            {isSigningIn ? <Loader2 className="w-4 h-4 animate-spin" /> : <LogIn className="w-4 h-4" />}
            Se connecter avec Google
          </button>
        </div>
      ) : (
        <>
          {dataError && (
            <div
              role="alert"
              className="bg-rose-950/30 border border-rose-500/30 rounded-2xl p-4 text-sm text-rose-200"
            >
              {dataError}
            </div>
          )}

          {/* Navigation Tabs */}
          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              onClick={() => handleSelectTab('stats')}
              className={`inline-flex items-center gap-2 px-4 py-2.5 rounded-xl text-sm font-semibold transition-colors cursor-pointer ${
                activeTab === 'stats'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <BarChart3 className="w-4 h-4 text-[var(--as-gold)]" />
              <span>Statistiques</span>
            </button>

            <button
              type="button"
              onClick={() => handleSelectTab('reports')}
              className={`inline-flex items-center gap-2 px-4 py-2.5 rounded-xl text-sm font-semibold transition-colors cursor-pointer ${
                activeTab === 'reports'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <Flag className="w-4 h-4" />
              <span>Signalements</span>
              {openReportsCount > 0 && (
                <span className="px-2 py-0.5 rounded-full bg-black/30 text-xs tabular-nums">
                  {openReportsCount}
                </span>
              )}
            </button>

            <button
              type="button"
              onClick={() => handleSelectTab('comments')}
              className={`inline-flex items-center gap-2 px-4 py-2.5 rounded-xl text-sm font-semibold transition-colors cursor-pointer ${
                activeTab === 'comments'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <MessageSquare className="w-4 h-4" />
              <span>Commentaires</span>
              {unrepliedCount > 0 && (
                <span className="px-2 py-0.5 rounded-full bg-black/30 text-xs tabular-nums">
                  {unrepliedCount}
                </span>
              )}
            </button>

            <button
              type="button"
              onClick={() => handleSelectTab('control')}
              className={`inline-flex items-center gap-2 px-4 py-2.5 rounded-xl text-sm font-semibold transition-colors cursor-pointer ${
                activeTab === 'control'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <Sliders className="w-4 h-4 text-[var(--as-gold)]" />
              <span>Pilotage & Notif</span>
            </button>

            <button
              type="button"
              onClick={() => handleSelectTab('donations')}
              className={`inline-flex items-center gap-2 px-4 py-2.5 rounded-xl text-sm font-semibold transition-colors cursor-pointer ${
                activeTab === 'donations'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <Heart className="w-4 h-4 text-[#DC2626] fill-[#DC2626]" />
              <span>{monetizationConfig.enabled ? 'Dons ✓' : 'Dons'}</span>
            </button>

            <button
              type="button"
              onClick={() => handleSelectTab('updates')}
              className={`inline-flex items-center gap-2 px-4 py-2.5 rounded-xl text-sm font-semibold transition-colors cursor-pointer ${
                activeTab === 'updates'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-surface)] border border-white/10 text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <CloudDownload className="w-4 h-4 text-[var(--as-gold)]" />
              <span>MàJ & Obsolescence</span>
            </button>
          </div>

          {/* Indicateur de cache / synchronisation en direct */}
          <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-2 rounded-2xl bg-[#11131B] border border-white/[0.06] text-xs">
            <div className="flex items-center gap-2">
              {isLoadingData || isLoadingStats || isTabSyncing || isSavingConfig || Boolean(busyId) ? (
                <>
                  <Loader2 className="w-3.5 h-3.5 animate-spin text-[var(--as-gold)]" />
                  <span className="text-[var(--as-gold)] font-medium">
                    Synchronisation en cours depuis Firestore (affichage du cache temporaire)…
                  </span>
                </>
              ) : (
                <>
                  <span className="w-2 h-2 rounded-full bg-emerald-400" />
                  <span className="text-zinc-400">
                    Données synchronisées{' '}
                    {lastSyncedAt > 0 ? `· Dernière maj ${formatDate(lastSyncedAt)}` : '· Cache actif'}
                  </span>
                </>
              )}
            </div>
            <button
              type="button"
              onClick={() => void loadAdminData(true)}
              disabled={isLoadingData}
              className="text-[var(--as-gold)] hover:underline font-semibold cursor-pointer disabled:opacity-50"
            >
              Forcer la maj
            </button>
          </div>

          {activeTab === 'control' ? (
            <AdminRemoteControlPanel
              initialRemote={remoteConfig}
              initialBroadcast={broadcastConfig}
              knownUsers={(analyticsBundle?.users || []).map(u => ({
                visitorId: u.visitorId,
                visitorLabel: u.visitorLabel || `Visiteur #${u.visitorId.slice(-4)}`,
                platform: u.platform
              }))}
              onRemoteSaved={saved => {
                setRemoteConfig(saved);
                updateAdminCache({ remoteControlConfig: saved });
              }}
              onBroadcastSaved={saved => {
                setBroadcastConfig(saved);
                updateAdminCache({ broadcastConfig: saved });
              }}
              onNotify={onNotify}
            />
          ) : activeTab === 'stats' ? (
            <AdminStatsSection
              bundle={analyticsBundle}
              isLoading={isLoadingStats}
              onRefresh={() => void loadStatsOnly()}
              onPublishedUpdated={nextPublished =>
                setAnalyticsBundle(prev =>
                  prev ? { ...prev, publishedRating: nextPublished } : prev
                )
              }
              onMonthlyAwardUpdated={nextAward =>
                setAnalyticsBundle(prev =>
                  prev ? { ...prev, monthlyAward: nextAward } : prev
                )
              }
              onUserDeleted={visitorId => {
                setAnalyticsBundle(prev => {
                  if (!prev) return prev;
                  const next = {
                    ...prev,
                    users: prev.users.filter(u => u.visitorId !== visitorId)
                  };
                  updateAdminCache({ analyticsBundle: next });
                  return next;
                });
              }}
              reports={reports}
              blockedVisitorIds={remoteConfig.blockedVisitorIds}
              onToggleBlockVisitor={visitorId => {
                const isBlocked = remoteConfig.blockedVisitorIds.includes(visitorId);
                const nextBlocked = isBlocked
                  ? remoteConfig.blockedVisitorIds.filter(id => id !== visitorId)
                  : Array.from(new Set([...remoteConfig.blockedVisitorIds, visitorId])).slice(0, 200);
                setIsSavingConfig(true);
                void saveRemoteControlConfigAsAdmin({
                  ...remoteConfig,
                  blockedVisitorIds: nextBlocked
                })
                  .then(saved => {
                    setRemoteConfig(saved);
                    updateAdminCache({ remoteControlConfig: saved });
                    onNotify?.(
                      isBlocked
                        ? 'Utilisateur débloqué.'
                        : 'Utilisateur bloqué de l’application.'
                    );
                  })
                  .catch(err => {
                    onNotify?.(err instanceof Error ? err.message : 'Erreur lors de la mise à jour.');
                  })
                  .finally(() => setIsSavingConfig(false));
              }}
              openReportsCount={openReportsCount}
              resolvedReportsCount={resolvedReportsCount}
              totalCommentsCount={comments.length}
              unrepliedCommentsCount={unrepliedCount}
              onNotify={onNotify}
            />
          ) : activeTab === 'donations' ? (
            <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-5">
              <div className="flex items-start justify-between gap-4">
                <div>
                  <h2 className="font-display text-lg font-bold">
                    Dons & Soutien (100% Sans Pub)
                  </h2>
                  <p className="text-xs opacity-80 mt-1">
                    Activez pour afficher le cœur rouge de don en haut à droite de l’application.
                  </p>
                </div>
                <label className="inline-flex items-center gap-2.5 cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={monetizationConfig.enabled}
                    onChange={e =>
                      setMonetizationConfig(prev => ({ ...prev, enabled: e.target.checked }))
                    }
                    className="w-5 h-5 accent-[var(--as-accent)] cursor-pointer"
                  />
                  <span className="text-sm font-bold">
                    {monetizationConfig.enabled ? 'Activé' : 'Désactivé'}
                  </span>
                </label>
              </div>

              <div className="grid gap-3.5 sm:grid-cols-2">
                <div className="sm:col-span-2">
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Message de remerciement
                  </label>
                  <input
                    type="text"
                    maxLength={280}
                    value={monetizationConfig.supportMessage}
                    onChange={e =>
                      setMonetizationConfig(prev => ({ ...prev, supportMessage: e.target.value }))
                    }
                    placeholder="Animstream est 100% gratuit et sans pub. Merci pour votre soutien !"
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] placeholder:opacity-45 focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Binance Pay ID
                  </label>
                  <input
                    type="text"
                    maxLength={80}
                    value={monetizationConfig.binancePayId}
                    onChange={e =>
                      setMonetizationConfig(prev => ({ ...prev, binancePayId: e.target.value }))
                    }
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Adresse USDT ({monetizationConfig.usdtNetwork})
                  </label>
                  <input
                    type="text"
                    maxLength={140}
                    value={monetizationConfig.usdtAddress}
                    onChange={e =>
                      setMonetizationConfig(prev => ({ ...prev, usdtAddress: e.target.value }))
                    }
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Libellé bouton externe
                  </label>
                  <input
                    type="text"
                    maxLength={40}
                    value={monetizationConfig.donateLinkLabel}
                    onChange={e =>
                      setMonetizationConfig(prev => ({ ...prev, donateLinkLabel: e.target.value }))
                    }
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Lien HTTPS de don (PayPal.me / Ko-fi…)
                  </label>
                  <input
                    type="url"
                    maxLength={500}
                    value={monetizationConfig.donateLinkUrl}
                    onChange={e =>
                      setMonetizationConfig(prev => ({ ...prev, donateLinkUrl: e.target.value }))
                    }
                    placeholder="https://..."
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] placeholder:opacity-45 focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
              </div>

              <button
                type="button"
                disabled={isSavingConfig}
                onClick={async () => {
                  setIsSavingConfig(true);
                  setDataError(null);
                  try {
                    const saved = await saveMonetizationConfigAsAdmin(monetizationConfig);
                    setMonetizationConfig(saved);
                    onNotify?.('Configuration des dons enregistrée ✓');
                  } catch (err) {
                    setDataError(
                      err instanceof Error ? err.message : 'Erreur lors de l’enregistrement des dons.'
                    );
                  } finally {
                    setIsSavingConfig(false);
                  }
                }}
                className="h-11 px-5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-50 text-[var(--as-accent-text)] text-sm font-bold inline-flex items-center gap-2 transition-colors cursor-pointer"
              >
                {isSavingConfig && <Loader2 className="w-4 h-4 animate-spin" />}
                <span>Enregistrer les dons</span>
              </button>
            </div>
          ) : activeTab === 'updates' ? (
            <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-5">
              <div className="space-y-1">
                <h2 className="font-display text-lg font-bold flex items-center gap-2">
                  <ShieldAlert className="w-5 h-5 text-[var(--as-gold)]" />
                  <span>Contrôle d’obsolescence & Mises à jour Android</span>
                </h2>
                <p className="text-xs opacity-80">
                  Bloquez les anciennes versions ou même la version v1.4.7 (code 14) en 1 clic, sans rien toucher sur Firestore, Supabase ou GitHub.
                </p>
              </div>

              <div
                className={`rounded-2xl p-3.5 border text-xs font-semibold ${
                  isAppObsolete(updateConfig, 14)
                    ? 'bg-rose-950/50 border-rose-400/50 text-rose-100'
                    : updateConfig.minSupportedVersionCode > 1
                    ? 'bg-amber-950/40 border-amber-400/40 text-amber-100'
                    : 'bg-emerald-950/40 border-emerald-400/40 text-emerald-100'
                }`}
              >
                {isAppObsolete(updateConfig, 14)
                  ? `⛔ Verrou actif : toutes les versions Android ≤ code 14 sont bloquées`
                  : updateConfig.minSupportedVersionCode > 1
                  ? `⚠️ Versions Android < code ${updateConfig.minSupportedVersionCode} bloquées`
                  : '✅ Aucun blocage actif : toutes les versions fonctionnent'}
              </div>

              <div className="flex flex-wrap gap-2.5">
                <button
                  type="button"
                  disabled={isSavingConfig}
                  onClick={async () => {
                    setIsSavingConfig(true);
                    setDataError(null);
                    try {
                      const saved = await saveAppUpdateConfigAsAdmin({
                        ...updateConfig,
                        latestVersionCode: Math.max(updateConfig.latestVersionCode, 14),
                        minSupportedVersionCode: 14,
                        forceUpdate: true
                      });
                      setUpdateConfig(saved);
                      onNotify?.('Anciennes versions (< v1.4.7) rendues obsolètes ✓');
                    } catch (err) {
                      setDataError(
                        err instanceof Error ? err.message : 'Erreur Firestore.'
                      );
                    } finally {
                      setIsSavingConfig(false);
                    }
                  }}
                  className="px-4 py-2.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-50 text-[var(--as-accent-text)] text-xs font-bold transition-colors cursor-pointer"
                >
                  Bloquer anciennes versions (&lt; code 14)
                </button>

                <button
                  type="button"
                  disabled={isSavingConfig}
                  onClick={async () => {
                    setIsSavingConfig(true);
                    setDataError(null);
                    try {
                      const saved = await saveAppUpdateConfigAsAdmin({
                        ...updateConfig,
                        latestVersionCode: Math.max(updateConfig.latestVersionCode, 15),
                        minSupportedVersionCode: 15,
                        forceUpdate: true
                      });
                      setUpdateConfig(saved);
                      onNotify?.('Toutes les versions y compris v1.4.7 sont bloquées ✓');
                    } catch (err) {
                      setDataError(
                        err instanceof Error ? err.message : 'Erreur Firestore.'
                      );
                    } finally {
                      setIsSavingConfig(false);
                    }
                  }}
                  className="px-4 py-2.5 rounded-xl bg-[#DC2626] hover:bg-red-500 disabled:opacity-50 text-white text-xs font-bold transition-colors cursor-pointer"
                >
                  Bloquer aussi v1.4.7 (Maintenance / Sans lien)
                </button>

                {(updateConfig.minSupportedVersionCode > 1 || updateConfig.forceUpdate) && (
                  <button
                    type="button"
                    disabled={isSavingConfig}
                    onClick={async () => {
                      setIsSavingConfig(true);
                      setDataError(null);
                      try {
                        const saved = await saveAppUpdateConfigAsAdmin({
                          ...updateConfig,
                          minSupportedVersionCode: 1,
                          forceUpdate: false
                        });
                        setUpdateConfig(saved);
                        onNotify?.('Blocage levé : toutes les versions réactivées ✓');
                      } catch (err) {
                        setDataError(
                          err instanceof Error ? err.message : 'Erreur Firestore.'
                        );
                      } finally {
                        setIsSavingConfig(false);
                      }
                    }}
                    className="px-4 py-2.5 rounded-xl border border-emerald-400/50 text-emerald-300 hover:bg-emerald-500/10 disabled:opacity-50 text-xs font-bold transition-colors cursor-pointer"
                  >
                    Lever le blocage
                  </button>
                )}
              </div>

              <div className="grid gap-3.5 sm:grid-cols-3">
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Code cible (latestVersionCode)
                  </label>
                  <input
                    type="number"
                    min={1}
                    value={updateConfig.latestVersionCode}
                    onChange={e =>
                      setUpdateConfig(prev => ({
                        ...prev,
                        latestVersionCode: Math.max(1, Number(e.target.value || 1))
                      }))
                    }
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Nom version
                  </label>
                  <input
                    type="text"
                    maxLength={30}
                    value={updateConfig.latestVersionName}
                    onChange={e =>
                      setUpdateConfig(prev => ({ ...prev, latestVersionName: e.target.value }))
                    }
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Code min autorisé
                  </label>
                  <input
                    type="number"
                    min={1}
                    value={updateConfig.minSupportedVersionCode}
                    onChange={e =>
                      setUpdateConfig(prev => ({
                        ...prev,
                        minSupportedVersionCode: Math.max(1, Number(e.target.value || 1))
                      }))
                    }
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div className="sm:col-span-3">
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Lien APK HTTPS (optionnel)
                  </label>
                  <input
                    type="url"
                    maxLength={500}
                    value={updateConfig.apkUrl}
                    onChange={e =>
                      setUpdateConfig(prev => ({ ...prev, apkUrl: e.target.value }))
                    }
                    placeholder="Laisser vide pour blocage maintenance sans lien"
                    className="w-full h-10 bg-[var(--as-surface-muted)] border border-white/15 rounded-xl px-3.5 text-sm text-[var(--as-surface-text)] placeholder:opacity-45 focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
                <div className="sm:col-span-3">
                  <label className="block text-xs font-semibold opacity-80 mb-1">
                    Message / Nouveautés
                  </label>
                  <textarea
                    rows={2}
                    maxLength={1000}
                    value={updateConfig.changelog}
                    onChange={e =>
                      setUpdateConfig(prev => ({ ...prev, changelog: e.target.value }))
                    }
                    className="w-full bg-[var(--as-surface-muted)] border border-white/15 rounded-xl p-3 text-sm text-[var(--as-surface-text)] focus:outline-none focus:border-[var(--as-gold)]"
                  />
                </div>
              </div>

              <div className="flex flex-wrap items-center justify-between gap-3">
                <label className="inline-flex items-center gap-2 cursor-pointer text-xs font-semibold">
                  <input
                    type="checkbox"
                    checked={updateConfig.forceUpdate}
                    onChange={e =>
                      setUpdateConfig(prev => ({ ...prev, forceUpdate: e.target.checked }))
                    }
                    className="w-4 h-4 accent-[var(--as-accent)] cursor-pointer"
                  />
                  <span>Forcer la mise à jour (bloquant)</span>
                </label>

                <button
                  type="button"
                  disabled={isSavingConfig}
                  onClick={async () => {
                    setIsSavingConfig(true);
                    setDataError(null);
                    try {
                      const saved = await saveAppUpdateConfigAsAdmin(updateConfig);
                      setUpdateConfig(saved);
                      onNotify?.('Configuration de mise à jour enregistrée ✓');
                    } catch (err) {
                      setDataError(
                        err instanceof Error ? err.message : 'Erreur lors de l’enregistrement.'
                      );
                    } finally {
                      setIsSavingConfig(false);
                    }
                  }}
                  className="h-10 px-5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] disabled:opacity-50 text-[var(--as-accent-text)] text-sm font-bold inline-flex items-center gap-2 transition-colors cursor-pointer"
                >
                  {isSavingConfig && <Loader2 className="w-4 h-4 animate-spin" />}
                  <span>Sauvegarder</span>
                </button>
              </div>
            </div>
          ) : activeTab === 'reports' ? (
            <div className="space-y-4">
              <div className="flex flex-wrap items-center gap-2">
                {(
                  [
                    { id: 'open', label: `À traiter (${openReportsCount})` },
                    { id: 'resolved', label: 'Réglés' },
                    { id: 'all', label: `Tous (${reports.length})` }
                  ] as const
                ).map(f => (
                  <button
                    key={f.id}
                    type="button"
                    onClick={() => setReportFilter(f.id)}
                    className={`px-3.5 py-1.5 rounded-xl text-xs font-semibold transition-colors cursor-pointer ${
                      reportFilter === f.id
                        ? 'bg-white text-black'
                        : 'bg-[#11131B] border border-white/[0.08] text-zinc-400 hover:text-white'
                    }`}
                  >
                    {f.label}
                  </button>
                ))}
              </div>

              {isLoadingData && reports.length === 0 ? (
                <div className="py-12 flex items-center justify-center gap-2 text-zinc-400 text-sm">
                  <Loader2 className="w-5 h-5 animate-spin text-rose-500" />
                  <span>Chargement des signalements…</span>
                </div>
              ) : visibleReports.length === 0 ? (
                <div className="bg-[#11131B] border border-white/[0.07] rounded-3xl p-10 text-center text-sm text-zinc-400">
                  Aucun signalement dans cette catégorie.
                </div>
              ) : (
                <div className="space-y-3">
                  {visibleReports.map(report => {
                    const isResolved = report.status === 'resolved';
                    const isBusy = busyId === report.id;
                    return (
                      <div
                        key={report.id}
                        className="bg-[#11131B] border border-white/[0.07] rounded-2xl p-5 space-y-3"
                      >
                        <div className="flex flex-wrap items-start justify-between gap-3">
                          <div className="space-y-1">
                            <div className="flex flex-wrap items-center gap-2">
                              <span
                                className={`px-2.5 py-0.5 rounded-lg text-[11px] font-bold ${
                                  isResolved
                                    ? 'bg-emerald-950/60 border border-emerald-700/50 text-emerald-300'
                                    : 'bg-amber-950/60 border border-amber-700/50 text-amber-300'
                                }`}
                              >
                                {isResolved ? 'Réglé' : 'Ouvert'}
                              </span>
                              <span className="px-2.5 py-0.5 rounded-lg bg-[#0C0E14] border border-white/[0.08] text-[11px] font-semibold text-rose-400">
                                {REASON_LABELS[report.reason] || report.reason}
                              </span>
                              <span className="text-xs text-zinc-400">
                                {report.visitorLabel}
                              </span>
                            </div>
                            <h3 className="font-display text-base font-bold text-white">
                              {report.workTitle}
                              {report.episodeLabel ? (
                                <span className="text-zinc-400 font-normal"> · {report.episodeLabel}</span>
                              ) : null}
                            </h3>
                          </div>

                          <span className="text-xs text-zinc-500 tabular-nums">
                            {formatDate(report.createdAt)}
                          </span>
                        </div>

                        {report.details && (
                          <p className="text-sm text-zinc-300 bg-[#0C0E14] border border-white/[0.06] rounded-xl p-3 whitespace-pre-line">
                            {report.details}
                          </p>
                        )}

                        {isResolved ? (
                          <div className="flex items-center gap-2 text-xs text-emerald-400 pt-1">
                            <CheckCircle2 className="w-4 h-4 shrink-0" />
                            <span>
                              Réglé{report.resolvedAt ? ` le ${formatDate(report.resolvedAt)}` : ''}
                              {report.adminNote ? ` · Note : ${report.adminNote}` : ''}
                            </span>
                          </div>
                        ) : (
                          <div className="flex flex-col sm:flex-row gap-2.5 pt-1">
                            <input
                              type="text"
                              maxLength={500}
                              value={noteDrafts[report.id] || ''}
                              onChange={e =>
                                setNoteDrafts(prev => ({ ...prev, [report.id]: e.target.value }))
                              }
                              placeholder="Note optionnelle envoyée dans la notification…"
                              className="flex-1 h-10 bg-[#0C0E14] border border-white/[0.08] rounded-xl px-3.5 text-xs text-white placeholder-zinc-500 focus:outline-none focus:border-rose-500"
                            />
                            <button
                              type="button"
                              disabled={isBusy}
                              onClick={() => void handleResolveReport(report)}
                              className="h-10 px-4 rounded-xl bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white text-xs font-semibold inline-flex items-center justify-center gap-2 transition-colors cursor-pointer shrink-0"
                            >
                              {isBusy ? (
                                <Loader2 className="w-4 h-4 animate-spin" />
                              ) : (
                                <CheckCircle2 className="w-4 h-4" />
                              )}
                              <span>Marquer comme réglé</span>
                            </button>
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          ) : (
            <div className="space-y-4">
              <div className="flex flex-wrap items-center gap-2">
                {(
                  [
                    { id: 'unreplied', label: `Sans réponse (${unrepliedCount})` },
                    { id: 'all', label: `Tous (${comments.length})` }
                  ] as const
                ).map(f => (
                  <button
                    key={f.id}
                    type="button"
                    onClick={() => setCommentFilter(f.id)}
                    className={`px-3.5 py-1.5 rounded-xl text-xs font-semibold transition-colors cursor-pointer ${
                      commentFilter === f.id
                        ? 'bg-white text-black'
                        : 'bg-[#11131B] border border-white/[0.08] text-zinc-400 hover:text-white'
                    }`}
                  >
                    {f.label}
                  </button>
                ))}
              </div>

              {isLoadingData && comments.length === 0 ? (
                <div className="py-12 flex items-center justify-center gap-2 text-zinc-400 text-sm">
                  <Loader2 className="w-5 h-5 animate-spin text-rose-500" />
                  <span>Chargement des commentaires…</span>
                </div>
              ) : visibleComments.length === 0 ? (
                <div className="bg-[#11131B] border border-white/[0.07] rounded-3xl p-10 text-center text-sm text-zinc-400">
                  Aucun commentaire à afficher.
                </div>
              ) : (
                <div className="space-y-3">
                  {visibleComments.map(comment => {
                    const isBusy = busyId === comment.id;
                    const draftValue = replyDrafts[comment.id] ?? comment.adminReply ?? '';
                    return (
                      <div
                        key={comment.id}
                        className="bg-[#11131B] border border-white/[0.07] rounded-2xl p-5 space-y-3"
                      >
                        <div className="flex flex-wrap items-start justify-between gap-3">
                          <div className="space-y-0.5">
                            <div className="flex items-center gap-2 text-xs">
                              <span className="font-semibold text-rose-400">
                                {comment.workTitle}
                              </span>
                              <span className="text-zinc-500">·</span>
                              <span className="text-zinc-300 font-medium">
                                {comment.visitorLabel}
                              </span>
                            </div>
                            <p className="text-sm text-white leading-relaxed whitespace-pre-line pt-1">
                              {comment.content}
                            </p>
                          </div>

                          <div className="flex items-center gap-2">
                            <span className="text-xs text-zinc-500 tabular-nums">
                              {formatDate(comment.createdAt)}
                            </span>
                            <button
                              type="button"
                              disabled={isBusy}
                              onClick={() => void handleDeleteComment(comment.id)}
                              aria-label="Supprimer le commentaire"
                              className="p-2 rounded-xl bg-[#0C0E14] border border-white/[0.08] text-zinc-400 hover:text-rose-400 transition-colors cursor-pointer"
                            >
                              <Trash2 className="w-4 h-4" />
                            </button>
                          </div>
                        </div>

                        <div className="flex flex-col sm:flex-row gap-2.5">
                          <input
                            type="text"
                            maxLength={1000}
                            value={draftValue}
                            onChange={e =>
                              setReplyDrafts(prev => ({ ...prev, [comment.id]: e.target.value }))
                            }
                            placeholder="Écrire une réponse administrateur…"
                            className="flex-1 h-10 bg-[#0C0E14] border border-white/[0.08] rounded-xl px-3.5 text-xs text-white placeholder-zinc-500 focus:outline-none focus:border-rose-500"
                          />
                          <button
                            type="button"
                            disabled={isBusy || !draftValue.trim()}
                            onClick={() => void handleSendReply(comment)}
                            className="h-10 px-4 rounded-xl bg-rose-600 hover:bg-rose-500 disabled:opacity-50 text-white text-xs font-semibold inline-flex items-center justify-center gap-2 transition-colors cursor-pointer shrink-0"
                          >
                            {isBusy ? (
                              <Loader2 className="w-4 h-4 animate-spin" />
                            ) : (
                              <Send className="w-4 h-4" />
                            )}
                            <span>{comment.adminReply ? 'Mettre à jour' : 'Répondre'}</span>
                          </button>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          )}
        </>
      )}
    </div>
  );
};
