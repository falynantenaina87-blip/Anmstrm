import React from 'react';
import {
  Activity,
  AlertTriangle,
  CalendarClock,
  ServerCrash,
  Smartphone,
  TrendingDown,
  TrendingUp
} from 'lucide-react';
import {
  buildTopReportedWorks,
  computeActivationMetrics,
  computePeriodComparison,
  computeVersionBreakdown,
  computeWeekdayActivity,
  AnalyticsDailyRecord,
  AnalyticsUserRecord
} from '../utils/analyticsLogic';
import { AnalyticsServerRecord } from '../services/remoteControlService';

interface AdminAdvancedStatsCardsProps {
  users: AnalyticsUserRecord[];
  daily: AnalyticsDailyRecord[];
  servers: AnalyticsServerRecord[];
  reports: Array<{ workId: string; workTitle: string; reason: string; status: string }>;
  selectedDays: number;
}

const REASON_LABELS: Record<string, string> = {
  indisponible: 'Indisponible',
  lecture: 'Lecture',
  langue: 'Langue / Ép.',
  autre: 'Autre'
};

function DeltaBadge({ delta }: { delta: number | null }) {
  if (delta === null) return <span className="text-xs opacity-60">—</span>;
  const positive = delta >= 0;
  return (
    <span
      className={`inline-flex items-center gap-1 text-xs font-bold tabular-nums ${
        positive ? 'text-emerald-400' : 'text-rose-400'
      }`}
    >
      {positive ? <TrendingUp className="w-3.5 h-3.5" /> : <TrendingDown className="w-3.5 h-3.5" />}
      {positive ? '+' : ''}
      {delta}%
    </span>
  );
}

export const AdminAdvancedStatsCards: React.FC<AdminAdvancedStatsCardsProps> = ({
  users,
  daily,
  servers,
  reports,
  selectedDays
}) => {
  const versions = computeVersionBreakdown(users);
  const activation = computeActivationMetrics(users);
  const comparison = computePeriodComparison(daily, selectedDays);
  const weekdays = computeWeekdayActivity(daily);
  const topReported = buildTopReportedWorks(reports, 6);
  const maxWeekdayInteractions = Math.max(1, ...weekdays.map(w => w.interactions));
  const openReports = reports.filter(r => r.status === 'open').length;
  const resolutionRate =
    reports.length > 0 ? Math.round(((reports.length - openReports) / reports.length) * 100) : 100;

  return (
    <div className="space-y-5">
      {/* Rétention, Activation & Comparaison de période */}
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-1.5">
          <div className="flex items-center justify-between text-xs opacity-75">
            <span>Revenus ≥ 2 jours</span>
            <Activity className="w-4 h-4 text-emerald-400" />
          </div>
          <p className="text-2xl font-extrabold tabular-nums text-emerald-400">
            {activation.returningRate}%
          </p>
          <p className="text-[11px] opacity-70">{activation.returningUsers} utilisateur(s) fidèle(s)</p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-1.5">
          <div className="flex items-center justify-between text-xs opacity-75">
            <span>Taux d’activation</span>
            <Activity className="w-4 h-4 text-sky-400" />
          </div>
          <p className="text-2xl font-extrabold tabular-nums text-sky-400">
            {activation.activationRate}%
          </p>
          <p className="text-[11px] opacity-70">
            Moy. {activation.avgWatchedPerUser} vus · {activation.avgDownloadedPerUser} téléch.
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-1.5">
          <div className="flex items-center justify-between text-xs opacity-75">
            <span>Vus vs {selectedDays}j préc.</span>
            <DeltaBadge delta={comparison.watchedDeltaPct} />
          </div>
          <p className="text-2xl font-extrabold tabular-nums text-rose-400">
            {comparison.currentWatched}
          </p>
          <p className="text-[11px] opacity-70">
            Période précédente : {comparison.previousWatched}
          </p>
        </div>

        <div className="bg-[var(--as-surface)] border border-white/10 rounded-2xl p-4 space-y-1.5">
          <div className="flex items-center justify-between text-xs opacity-75">
            <span>Téléch. vs {selectedDays}j préc.</span>
            <DeltaBadge delta={comparison.downloadedDeltaPct} />
          </div>
          <p className="text-2xl font-extrabold tabular-nums text-amber-400">
            {comparison.currentDownloaded}
          </p>
          <p className="text-[11px] opacity-70">
            Résolution signalements : {resolutionRate}%
          </p>
        </div>
      </div>

      <div className="grid gap-5 lg:grid-cols-2">
        {/* Versions d'APK */}
        <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-3.5">
          <div className="flex items-center gap-2">
            <Smartphone className="w-4 h-4 text-[var(--as-gold)]" />
            <h3 className="font-display font-bold text-base">Versions de l’app utilisées</h3>
          </div>
          {versions.length === 0 ? (
            <p className="text-xs opacity-70">Aucune donnée de version disponible.</p>
          ) : (
            <div className="space-y-2.5">
              {versions.slice(0, 6).map(v => (
                <div key={v.version} className="space-y-1">
                  <div className="flex items-center justify-between text-xs">
                    <span className="font-semibold">
                      v{v.version}{' '}
                      <span className="opacity-65 font-normal">
                        (Android {v.androidCount} · Web {v.webCount})
                      </span>
                    </span>
                    <span className="font-bold tabular-nums">
                      {v.count} ({v.percent}%)
                    </span>
                  </div>
                  <div className="h-2 rounded-full bg-white/5 overflow-hidden">
                    <div
                      className="h-full rounded-full bg-[var(--as-accent)]"
                      style={{ width: `${Math.max(4, v.percent)}%` }}
                    />
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Jours de la semaine les plus actifs */}
        <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-3.5">
          <div className="flex items-center gap-2">
            <CalendarClock className="w-4 h-4 text-[var(--as-gold)]" />
            <h3 className="font-display font-bold text-base">Jours les plus actifs</h3>
          </div>
          <div className="grid grid-cols-7 gap-2 items-end h-28 pt-2">
            {weekdays.map(w => {
              const pct = Math.max(8, Math.round((w.interactions / maxWeekdayInteractions) * 100));
              return (
                <div key={w.weekdayIndex} className="flex flex-col items-center gap-1.5 h-full justify-end">
                  <span className="text-[10px] opacity-70 tabular-nums">{w.interactions}</span>
                  <div
                    className="w-full rounded-lg bg-gradient-to-t from-[var(--as-accent)] to-[var(--as-gold)]/90 transition-all"
                    style={{ height: `${pct}%` }}
                  />
                  <span className="text-[11px] font-semibold opacity-80">{w.label}</span>
                </div>
              );
            })}
          </div>
        </div>

        {/* Top animés les plus signalés */}
        <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-3">
          <div className="flex items-center gap-2">
            <AlertTriangle className="w-4 h-4 text-amber-400" />
            <h3 className="font-display font-bold text-base">Top animés les plus signalés</h3>
          </div>
          {topReported.length === 0 ? (
            <p className="text-xs opacity-70">Aucun signalement enregistré.</p>
          ) : (
            <div className="space-y-2">
              {topReported.map((item, idx) => (
                <div
                  key={item.workId}
                  className="flex items-center justify-between gap-3 bg-[#0C0E14]/70 border border-white/10 rounded-xl px-3.5 py-2.5 text-xs"
                >
                  <div className="min-w-0">
                    <p className="font-semibold truncate">
                      {idx + 1}. {item.workTitle}
                    </p>
                    <p className="opacity-65">
                      Motif principal : {REASON_LABELS[item.topReason] || item.topReason}
                    </p>
                  </div>
                  <span className="shrink-0 font-bold text-amber-300 tabular-nums">
                    {item.openCount > 0 ? `${item.openCount} ouv.` : `${item.totalCount} total`}
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>

        {/* Santé des lecteurs vidéo */}
        <div className="bg-[var(--as-surface)] border border-white/10 rounded-3xl p-5 space-y-3">
          <div className="flex items-center gap-2">
            <ServerCrash className="w-4 h-4 text-rose-400" />
            <h3 className="font-display font-bold text-base">Santé des lecteurs vidéo</h3>
          </div>
          {servers.length === 0 ? (
            <p className="text-xs opacity-70">
              Aucune erreur de lecteur remontée pour le moment.
            </p>
          ) : (
            <div className="space-y-2">
              {servers.slice(0, 8).map(srv => (
                <div
                  key={srv.serverId}
                  className="flex items-center justify-between gap-3 bg-[#0C0E14]/70 border border-white/10 rounded-xl px-3.5 py-2.5 text-xs"
                >
                  <div className="min-w-0">
                    <p className="font-semibold truncate">{srv.serverName}</p>
                    <p className="opacity-65">
                      Dernier : {srv.lastContext === 'download' ? 'Téléchargement' : 'Lecture'}
                    </p>
                  </div>
                  <span className="shrink-0 font-bold text-rose-400 tabular-nums">
                    {srv.failCount} échec(s)
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
