import React, { useEffect, useState } from 'react';
import {
  Ban,
  BellRing,
  Database,
  Loader2,
  Mail,
  Megaphone,
  Save,
  Send,
  Server,
  ShieldAlert,
  Sliders,
  Sparkles,
  Wrench
} from 'lucide-react';
import {
  BroadcastNotificationConfig,
  BroadcastTargetPlatform,
  DEFAULT_BROADCAST_CONFIG,
  DEFAULT_REMOTE_CONTROL_CONFIG,
  parseBoundedTokenList,
  RemoteControlConfig,
  RemoteNoticeLevel
} from '../utils/remoteControlLogic';
import {
  publishBroadcastConfigAsAdmin,
  saveRemoteControlConfigAsAdmin
} from '../services/remoteControlService';
import { sendDirectMessageToVisitor } from '../services/communityService';

interface KnownUserSummary {
  visitorId: string;
  visitorLabel: string;
  platform: 'web' | 'android';
}

interface AdminRemoteControlPanelProps {
  initialRemote: RemoteControlConfig;
  initialBroadcast: BroadcastNotificationConfig;
  knownUsers?: KnownUserSummary[];
  onRemoteSaved: (cfg: RemoteControlConfig) => void;
  onBroadcastSaved: (cfg: BroadcastNotificationConfig) => void;
  onNotify?: (msg: string) => void;
}

const LEVEL_OPTIONS: Array<{ value: RemoteNoticeLevel; label: string }> = [
  { value: 'info', label: 'Info' },
  { value: 'promo', label: 'Nouveauté / Promo' },
  { value: 'alert', label: 'Alerte' }
];

const PLATFORM_OPTIONS: Array<{ value: BroadcastTargetPlatform; label: string }> = [
  { value: 'all', label: 'Tous' },
  { value: 'android', label: 'Android' },
  { value: 'web', label: 'Web' }
];

export const AdminRemoteControlPanel: React.FC<AdminRemoteControlPanelProps> = ({
  initialRemote,
  initialBroadcast,
  knownUsers = [],
  onRemoteSaved,
  onBroadcastSaved,
  onNotify
}) => {
  const [draft, setDraft] = useState<RemoteControlConfig>(
    initialRemote || DEFAULT_REMOTE_CONTROL_CONFIG
  );
  const [disabledServersText, setDisabledServersText] = useState(
    (initialRemote?.disabledServers || []).join('\n')
  );
  const [priorityServersText, setPriorityServersText] = useState(
    (initialRemote?.serverPriorityOrder || []).join('\n')
  );
  const [pinnedWorksText, setPinnedWorksText] = useState(
    (initialRemote?.pinnedWorkIds || []).join('\n')
  );
  const [hiddenWorksText, setHiddenWorksText] = useState(
    (initialRemote?.hiddenWorkIds || []).join('\n')
  );
  const [blockedVisitorsText, setBlockedVisitorsText] = useState(
    (initialRemote?.blockedVisitorIds || []).join('\n')
  );

  const [broadcastDraft, setBroadcastDraft] = useState<BroadcastNotificationConfig>(
    initialBroadcast || DEFAULT_BROADCAST_CONFIG
  );

  const [savingRemote, setSavingRemote] = useState(false);
  const [savingBroadcast, setSavingBroadcast] = useState(false);
  const [dmVisitorId, setDmVisitorId] = useState('');
  const [dmTitle, setDmTitle] = useState('');
  const [dmMessage, setDmMessage] = useState('');
  const [sendingDm, setSendingDm] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  useEffect(() => {
    setDraft(initialRemote || DEFAULT_REMOTE_CONTROL_CONFIG);
    setDisabledServersText((initialRemote?.disabledServers || []).join('\n'));
    setPriorityServersText((initialRemote?.serverPriorityOrder || []).join('\n'));
    setPinnedWorksText((initialRemote?.pinnedWorkIds || []).join('\n'));
    setHiddenWorksText((initialRemote?.hiddenWorkIds || []).join('\n'));
    setBlockedVisitorsText((initialRemote?.blockedVisitorIds || []).join('\n'));
  }, [initialRemote]);

  useEffect(() => {
    setBroadcastDraft(initialBroadcast || DEFAULT_BROADCAST_CONFIG);
  }, [initialBroadcast]);

  const handleSaveRemote = async () => {
    setSavingRemote(true);
    setErrorMsg(null);
    try {
      const saved = await saveRemoteControlConfigAsAdmin({
        ...draft,
        disabledServers: parseBoundedTokenList(disabledServersText, 30, 60, true),
        serverPriorityOrder: parseBoundedTokenList(priorityServersText, 30, 60, true),
        pinnedWorkIds: parseBoundedTokenList(pinnedWorksText, 20, 160, false),
        hiddenWorkIds: parseBoundedTokenList(hiddenWorksText, 100, 160, false),
        blockedVisitorIds: parseBoundedTokenList(blockedVisitorsText, 200, 128, false)
      });
      onRemoteSaved(saved);
      onNotify?.('Configuration à distance enregistrée et active.');
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Erreur lors de la sauvegarde.');
    } finally {
      setSavingRemote(false);
    }
  };

  const handlePublishBroadcast = async (newBroadcastId: boolean) => {
    setSavingBroadcast(true);
    setErrorMsg(null);
    try {
      const saved = await publishBroadcastConfigAsAdmin({
        enabled: broadcastDraft.enabled,
        title: broadcastDraft.title,
        message: broadcastDraft.message,
        level: broadcastDraft.level,
        targetPlatform: broadcastDraft.targetPlatform,
        actionLabel: broadcastDraft.actionLabel,
        actionUrl: broadcastDraft.actionUrl,
        newBroadcastId,
        existingBroadcastId: broadcastDraft.broadcastId
      });
      onBroadcastSaved(saved);
      onNotify?.(
        saved.enabled
          ? newBroadcastId
            ? 'Nouvelle notification globale envoyée à tous.'
            : 'Notification globale mise à jour.'
          : 'Notification globale désactivée.'
      );
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Impossible de publier la notification.');
    } finally {
      setSavingBroadcast(false);
    }
  };

  const handleSendDirectMessage = async () => {
    setSendingDm(true);
    setErrorMsg(null);
    try {
      await sendDirectMessageToVisitor(dmVisitorId, dmTitle, dmMessage);
      setDmMessage('');
      onNotify?.('Message privé envoyé à l’utilisateur.');
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Impossible d’envoyer le message.');
    } finally {
      setSendingDm(false);
    }
  };

  const inputCls =
    'w-full bg-[#0C0E14] border border-white/10 rounded-xl px-3.5 py-2.5 text-sm text-white placeholder-zinc-500 focus:outline-none focus:border-[var(--as-accent)]';

  return (
    <div className="space-y-6">
      {errorMsg && (
        <div
          role="alert"
          className="bg-rose-950/30 border border-rose-500/30 rounded-2xl p-4 text-sm text-rose-200 flex items-center gap-2"
        >
          <ShieldAlert className="w-4 h-4 shrink-0" />
          <span>{errorMsg}</span>
        </div>
      )}

      {/* Bannière & Mode maintenance */}
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-5">
        <div className="flex items-center gap-2.5">
          <Megaphone className="w-5 h-5 text-[var(--as-gold)]" />
          <div>
            <h2 className="font-display text-lg font-bold">Bannière d’annonce & Maintenance</h2>
            <p className="text-xs opacity-75">
              Appliqué immédiatement sur Web et Android sans mise à jour APK (1 seule lecture).
            </p>
          </div>
        </div>

        <div className="grid gap-4 md:grid-cols-2">
          <div className="bg-[#0C0E14]/70 border border-white/10 rounded-2xl p-4 space-y-3">
            <label className="flex items-center justify-between cursor-pointer select-none">
              <span className="text-sm font-bold">Bannière globale en haut de l’accueil</span>
              <input
                type="checkbox"
                checked={draft.bannerEnabled}
                onChange={e => setDraft(p => ({ ...p, bannerEnabled: e.target.checked }))}
                className="w-5 h-5 accent-[var(--as-accent)] cursor-pointer"
              />
            </label>
            <input
              type="text"
              maxLength={240}
              value={draft.bannerText}
              onChange={e => setDraft(p => ({ ...p, bannerText: e.target.value }))}
              placeholder="Ex : Nouveaux épisodes de Solo Leveling ajoutés ce soir !"
              className={inputCls}
            />
            <div className="grid grid-cols-3 gap-2">
              {LEVEL_OPTIONS.map(opt => (
                <button
                  key={opt.value}
                  type="button"
                  onClick={() => setDraft(p => ({ ...p, bannerLevel: opt.value }))}
                  className={`px-3 py-1.5 rounded-xl text-xs font-semibold cursor-pointer border transition-colors ${
                    draft.bannerLevel === opt.value
                      ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] border-transparent'
                      : 'bg-[#0C0E14] border-white/10 text-zinc-300'
                  }`}
                >
                  {opt.label}
                </button>
              ))}
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
              <input
                type="text"
                maxLength={40}
                value={draft.bannerActionLabel}
                onChange={e => setDraft(p => ({ ...p, bannerActionLabel: e.target.value }))}
                placeholder="Bouton (ex: Voir)"
                className={inputCls}
              />
              <input
                type="url"
                maxLength={500}
                value={draft.bannerActionUrl}
                onChange={e => setDraft(p => ({ ...p, bannerActionUrl: e.target.value }))}
                placeholder="https://... (optionnel)"
                className={inputCls}
              />
            </div>
          </div>

          <div className="bg-[#0C0E14]/70 border border-white/10 rounded-2xl p-4 space-y-3">
            <label className="flex items-center justify-between cursor-pointer select-none">
              <span className="text-sm font-bold flex items-center gap-2">
                <Wrench className="w-4 h-4 text-amber-400" />
                Mode maintenance (écran de pause)
              </span>
              <input
                type="checkbox"
                checked={draft.maintenanceEnabled}
                onChange={e => setDraft(p => ({ ...p, maintenanceEnabled: e.target.checked }))}
                className="w-5 h-5 accent-amber-500 cursor-pointer"
              />
            </label>
            <textarea
              rows={4}
              maxLength={500}
              value={draft.maintenanceMessage}
              onChange={e => setDraft(p => ({ ...p, maintenanceMessage: e.target.value }))}
              placeholder="Message affiché pendant la maintenance..."
              className={inputCls}
            />
            <p className="text-[11px] opacity-70">
              L’administration reste toujours accessible même quand le mode maintenance est activé.
            </p>
          </div>
        </div>
      </div>

      {/* Feature Flags */}
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-4">
        <div className="flex items-center gap-2.5">
          <Sliders className="w-5 h-5 text-[var(--as-gold)]" />
          <h2 className="font-display text-lg font-bold">Interrupteurs de fonctionnalités</h2>
        </div>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {[
            { key: 'socialEnabled' as const, label: 'Onglet Social' },
            { key: 'commentsEnabled' as const, label: 'Commentaires' },
            { key: 'superSpeedEnabled' as const, label: 'Mode Super Vitesse' },
            { key: 'transferEnabled' as const, label: 'Transfert Hors-ligne' },
            { key: 'ratingPromptEnabled' as const, label: 'Demande de note J+3' }
          ].map(item => (
            <label
              key={item.key}
              className="flex items-center justify-between gap-3 bg-[#0C0E14]/70 border border-white/10 rounded-2xl px-4 py-3 cursor-pointer select-none"
            >
              <span className="text-sm font-semibold">{item.label}</span>
              <input
                type="checkbox"
                checked={draft[item.key]}
                onChange={e => setDraft(p => ({ ...p, [item.key]: e.target.checked }))}
                className="w-5 h-5 accent-[var(--as-accent)] cursor-pointer"
              />
            </label>
          ))}
        </div>
      </div>

      {/* Lecteurs, Curation & Modération */}
      <div className="grid gap-6 lg:grid-cols-2">
        <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-4">
          <div className="flex items-center gap-2.5">
            <Server className="w-5 h-5 text-[var(--as-gold)]" />
            <h2 className="font-display text-lg font-bold">Contrôle des lecteurs vidéo</h2>
          </div>
          <div className="space-y-2">
            <label className="text-xs font-semibold opacity-80">
              Serveurs masqués (1 mot-clé par ligne, ex : sibnet, streamtape)
            </label>
            <textarea
              rows={3}
              value={disabledServersText}
              onChange={e => setDisabledServersText(e.target.value)}
              placeholder="sibnet&#10;myvi"
              className={inputCls}
            />
          </div>
          <div className="space-y-2">
            <label className="text-xs font-semibold opacity-80">
              Ordre de priorité des serveurs (du plus prioritaire au moins prioritaire)
            </label>
            <textarea
              rows={3}
              value={priorityServersText}
              onChange={e => setPriorityServersText(e.target.value)}
              placeholder="voe&#10;sendvid&#10;uqload"
              className={inputCls}
            />
          </div>
        </div>

        <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-4">
          <div className="flex items-center gap-2.5">
            <Sparkles className="w-5 h-5 text-[var(--as-gold)]" />
            <h2 className="font-display text-lg font-bold">Curation de l’accueil</h2>
          </div>
          <div className="space-y-2">
            <label className="text-xs font-semibold opacity-80">
              Animés épinglés « À la une » (IDs ou titres exacts, 1 par ligne)
            </label>
            <textarea
              rows={3}
              value={pinnedWorksText}
              onChange={e => setPinnedWorksText(e.target.value)}
              placeholder="anime::solo leveling"
              className={inputCls}
            />
          </div>
          <div className="space-y-2">
            <label className="text-xs font-semibold opacity-80">
              Animés masqués temporairement (IDs, 1 par ligne)
            </label>
            <textarea
              rows={3}
              value={hiddenWorksText}
              onChange={e => setHiddenWorksText(e.target.value)}
              placeholder="anime::titre casse"
              className={inputCls}
            />
          </div>
        </div>
      </div>

      {/* Liste noire + Supabase failover */}
      <div className="grid gap-6 lg:grid-cols-2">
        <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-3">
          <div className="flex items-center gap-2.5">
            <Ban className="w-5 h-5 text-rose-400" />
            <div>
              <h2 className="font-display text-lg font-bold">Modération · Liste noire</h2>
              <p className="text-xs opacity-75">
                Bloque les `visitorId` (commentaires, signalements, requêtes) côté UI et Firestore.
              </p>
            </div>
          </div>
          <textarea
            rows={4}
            value={blockedVisitorsText}
            onChange={e => setBlockedVisitorsText(e.target.value)}
            placeholder="vis_..."
            className={inputCls}
          />
          <p className="text-[11px] opacity-65">
            {parseBoundedTokenList(blockedVisitorsText, 200, 128, false).length} identifiant(s) bloqué(s).
          </p>
        </div>

        <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-3">
          <div className="flex items-center gap-2.5">
            <Database className="w-5 h-5 text-[var(--as-gold)]" />
            <div>
              <h2 className="font-display text-lg font-bold">Source Supabase de secours</h2>
              <p className="text-xs opacity-75">
                Laissez vide pour utiliser la source par défaut. Clé publique anon uniquement.
              </p>
            </div>
          </div>
          <input
            type="url"
            maxLength={200}
            value={draft.supabaseUrlOverride}
            onChange={e => setDraft(p => ({ ...p, supabaseUrlOverride: e.target.value }))}
            placeholder="https://xxxx.supabase.co"
            className={inputCls}
          />
          <input
            type="text"
            maxLength={400}
            value={draft.supabaseAnonKeyOverride}
            onChange={e => setDraft(p => ({ ...p, supabaseAnonKeyOverride: e.target.value }))}
            placeholder="Clé anon publique (optionnelle)"
            className={inputCls}
          />
        </div>
      </div>

      <div className="flex justify-end">
        <button
          type="button"
          onClick={() => void handleSaveRemote()}
          disabled={savingRemote}
          className="inline-flex items-center gap-2 px-6 py-3 rounded-2xl bg-[var(--as-accent)] text-[var(--as-accent-text)] font-bold text-sm hover:opacity-95 disabled:opacity-60 cursor-pointer"
        >
          {savingRemote ? <Loader2 className="w-4 h-4 animate-spin" /> : <Save className="w-4 h-4" />}
          Enregistrer le pilotage à distance
        </button>
      </div>

      {/* Notification globale in-app (1 seul document Firestore!) */}
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-[var(--as-gold)]/30 rounded-3xl p-6 space-y-4">
        <div className="flex items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <BellRing className="w-5 h-5 text-[var(--as-gold)]" />
            <div>
              <h2 className="font-display text-lg font-bold">Notification globale in-app</h2>
              <p className="text-xs opacity-75">
                Stockée dans un seul document (`app_config/broadcast`) pour préserver votre quota.
              </p>
            </div>
          </div>
          <label className="inline-flex items-center gap-2 cursor-pointer select-none">
            <input
              type="checkbox"
              checked={broadcastDraft.enabled}
              onChange={e => setBroadcastDraft(p => ({ ...p, enabled: e.target.checked }))}
              className="w-5 h-5 accent-[var(--as-accent)] cursor-pointer"
            />
            <span className="text-xs font-bold">
              {broadcastDraft.enabled ? 'Active' : 'Désactivée'}
            </span>
          </label>
        </div>

        <div className="grid gap-3 sm:grid-cols-2">
          <input
            type="text"
            maxLength={100}
            value={broadcastDraft.title}
            onChange={e => setBroadcastDraft(p => ({ ...p, title: e.target.value }))}
            placeholder="Titre de la notification"
            className={inputCls}
          />
          <div className="grid grid-cols-3 gap-2">
            {PLATFORM_OPTIONS.map(opt => (
              <button
                key={opt.value}
                type="button"
                onClick={() => setBroadcastDraft(p => ({ ...p, targetPlatform: opt.value }))}
                className={`px-3 py-2 rounded-xl text-xs font-semibold border cursor-pointer ${
                  broadcastDraft.targetPlatform === opt.value
                    ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] border-transparent'
                    : 'bg-[#0C0E14] border-white/10 text-zinc-300'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
          <textarea
            rows={3}
            maxLength={500}
            value={broadcastDraft.message}
            onChange={e => setBroadcastDraft(p => ({ ...p, message: e.target.value }))}
            placeholder="Message envoyé à tous les utilisateurs ciblés..."
            className={`${inputCls} sm:col-span-2`}
          />
          <input
            type="text"
            maxLength={40}
            value={broadcastDraft.actionLabel}
            onChange={e => setBroadcastDraft(p => ({ ...p, actionLabel: e.target.value }))}
            placeholder="Bouton (ex: Découvrir)"
            className={inputCls}
          />
          <input
            type="url"
            maxLength={500}
            value={broadcastDraft.actionUrl}
            onChange={e => setBroadcastDraft(p => ({ ...p, actionUrl: e.target.value }))}
            placeholder="https://... (optionnel)"
            className={inputCls}
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
          <div className="flex gap-2">
            {LEVEL_OPTIONS.map(opt => (
              <button
                key={opt.value}
                type="button"
                onClick={() => setBroadcastDraft(p => ({ ...p, level: opt.value }))}
                className={`px-3 py-1.5 rounded-xl text-xs font-semibold border cursor-pointer ${
                  broadcastDraft.level === opt.value
                    ? 'bg-[var(--as-gold)] text-black border-transparent'
                    : 'bg-[#0C0E14] border-white/10 text-zinc-300'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>

          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => void handlePublishBroadcast(false)}
              disabled={savingBroadcast}
              className="inline-flex items-center gap-2 px-4 py-2.5 rounded-xl bg-[#0C0E14] border border-white/15 text-xs font-semibold text-white hover:border-white/30 disabled:opacity-60 cursor-pointer"
            >
              {savingBroadcast && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
              Mettre à jour
            </button>
            <button
              type="button"
              onClick={() => void handlePublishBroadcast(true)}
              disabled={savingBroadcast}
              className="inline-flex items-center gap-2 px-4 py-2.5 rounded-xl bg-[var(--as-gold)] text-black text-xs font-bold hover:opacity-95 disabled:opacity-60 cursor-pointer"
            >
              {savingBroadcast ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <BellRing className="w-3.5 h-3.5" />}
              Envoyer à tous (nouvelle notif)
            </button>
          </div>
        </div>
      </div>

      {/* Message privé direct à un utilisateur */}
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-3xl p-6 space-y-4">
        <div className="flex items-center gap-2.5">
          <Mail className="w-5 h-5 text-[var(--as-gold)]" />
          <div>
            <h2 className="font-display text-lg font-bold">Message privé à un utilisateur</h2>
            <p className="text-xs opacity-75">
              Envoie une notification directement dans la cloche d’un utilisateur précis.
            </p>
          </div>
        </div>

        {knownUsers.length > 0 && (
          <div className="flex flex-wrap gap-1.5">
            {knownUsers.slice(0, 12).map(u => {
              const isSelected = dmVisitorId.trim() === u.visitorId;
              return (
                <button
                  key={u.visitorId}
                  type="button"
                  onClick={() => setDmVisitorId(u.visitorId)}
                  className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold border cursor-pointer transition-colors ${
                    isSelected
                      ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] border-transparent'
                      : 'bg-[#0C0E14] border-white/10 text-zinc-300 hover:border-white/25'
                  }`}
                >
                  {u.visitorLabel} · #{u.visitorId.slice(-4)} ({u.platform === 'android' ? 'Android' : 'Web'})
                </button>
              );
            })}
          </div>
        )}

        <div className="grid gap-3 md:grid-cols-2">
          <input
            type="text"
            maxLength={128}
            value={dmVisitorId}
            onChange={e => setDmVisitorId(e.target.value)}
            placeholder="visitorId (ex : vis_...)"
            className={inputCls}
          />
          <input
            type="text"
            maxLength={180}
            value={dmTitle}
            onChange={e => setDmTitle(e.target.value)}
            placeholder="Titre (ex : Merci pour ton retour !)"
            className={inputCls}
          />
        </div>
        <textarea
          rows={3}
          maxLength={500}
          value={dmMessage}
          onChange={e => setDmMessage(e.target.value)}
          placeholder="Écris ton message privé ici…"
          className={inputCls}
        />
        <div className="flex justify-end">
          <button
            type="button"
            disabled={sendingDm || !dmVisitorId.trim() || !dmMessage.trim()}
            onClick={() => void handleSendDirectMessage()}
            className="inline-flex items-center gap-2 px-5 py-2.5 rounded-xl bg-[var(--as-accent)] text-[var(--as-accent-text)] text-xs font-bold hover:opacity-95 disabled:opacity-50 cursor-pointer"
          >
            {sendingDm ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Send className="w-3.5 h-3.5" />}
            Envoyer le message
          </button>
        </div>
      </div>
    </div>
  );
};
