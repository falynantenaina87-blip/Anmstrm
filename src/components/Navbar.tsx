import React, { useEffect, useRef, useState } from 'react';
import { Bell, Check, Heart, Info, Palette, RefreshCw, Trash2, Trophy, X } from 'lucide-react';
import { AnimstreamScriptWordmark, PopcornBucketIcon } from './IntroSplash';
import { VisitorNotification } from '../services/communityService';

export type AppPrimaryTab = 'anime' | 'social' | 'offline';
export type AnimeFilterSection = 'discover' | 'popular' | 'newest' | 'favorites' | 'catalog';

interface NavbarProps {
  onBrandClick: () => void;
  showDonateButton: boolean;
  onOpenDonate: () => void;
  onOpenThemeCustomizer: () => void;
  onOpenInfo: () => void;
  onRefresh: () => void;
  isRefreshing: boolean;
  visitorLabel: string;
  notifications: VisitorNotification[];
  onMarkNotificationRead: (id: string) => void;
  onDeleteNotification: (id: string) => void;
}

function formatNotifDate(ms: number): string {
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

export const Navbar: React.FC<NavbarProps> = ({
  onBrandClick,
  showDonateButton,
  onOpenDonate,
  onOpenThemeCustomizer,
  onOpenInfo,
  onRefresh,
  isRefreshing,
  visitorLabel,
  notifications,
  onMarkNotificationRead,
  onDeleteNotification
}) => {
  const [notifOpen, setNotifOpen] = useState(false);
  const notifBoxRef = useRef<HTMLDivElement | null>(null);

  const unreadCount = notifications.filter(n => !n.read).length;

  useEffect(() => {
    if (!notifOpen) return;
    const handleOutside = (e: PointerEvent) => {
      if (notifBoxRef.current && !notifBoxRef.current.contains(e.target as Node)) {
        setNotifOpen(false);
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setNotifOpen(false);
    };
    window.addEventListener('pointerdown', handleOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      window.removeEventListener('pointerdown', handleOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [notifOpen]);

  return (
    <header className="sticky top-0 z-40 bg-[var(--as-surface)] border-b border-black/25 shadow-lg px-2.5 sm:px-6 lg:px-8 transition-colors">
      <div className="max-w-7xl mx-auto h-16 flex items-center justify-between gap-1 sm:gap-2">
        {/* Left: Popcorn emblem + golden ANIMESTREAM wordmark */}
        <button
          type="button"
          onClick={onBrandClick}
          className="flex items-center gap-1.5 sm:gap-2 text-left whitespace-nowrap shrink-0 cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] rounded-xl py-1 pr-1 sm:pr-2"
          aria-label="Accueil Animstream"
        >
          <PopcornBucketIcon className="w-8 h-8 sm:w-10 sm:h-10 shrink-0" />
          <AnimstreamScriptWordmark className="h-5 sm:h-7 w-auto shrink-0" />
        </button>

        {/* Right: Theme Palette, Notifications Bell, Info, Refresh, plus conditional Red Heart for Donations */}
        <div className="flex items-center gap-0 sm:gap-1 shrink-0">
          {/* 1. Theme Color Customizer */}
          <button
            type="button"
            onClick={onOpenThemeCustomizer}
            aria-label="Personnaliser les couleurs"
            title="Couleurs de l’application"
            className="w-9 h-9 sm:w-11 sm:h-11 rounded-full hover:bg-white/10 text-[var(--as-gold)] flex items-center justify-center transition-colors cursor-pointer"
          >
            <Palette className="w-[18px] h-[18px] sm:w-6 sm:h-6" strokeWidth={2.1} />
          </button>

          {/* 2. Notifications Bell */}
          <div className="relative" ref={notifBoxRef}>
            <button
              type="button"
              onClick={() => setNotifOpen(prev => !prev)}
              aria-label="Notifications"
              title="Notifications"
              className="relative w-9 h-9 sm:w-11 sm:h-11 rounded-full hover:bg-white/10 text-[var(--as-gold)] flex items-center justify-center transition-colors cursor-pointer"
            >
              <Bell className="w-[18px] h-[18px] sm:w-6 sm:h-6" strokeWidth={2} />
              {unreadCount > 0 && (
                <span className="absolute top-1 right-1 sm:top-1.5 sm:right-1.5 min-w-[17px] h-[17px] px-1 rounded-full bg-[#DC2626] text-white text-[10px] font-bold flex items-center justify-center tabular-nums shadow">
                  {unreadCount}
                </span>
              )}
            </button>

            {notifOpen && (
              <div className="fixed sm:absolute right-3 sm:right-0 top-16 sm:top-full mt-1 sm:mt-2 w-[calc(100vw-24px)] max-w-sm sm:w-96 bg-[var(--as-surface-muted)] border border-white/15 rounded-2xl shadow-2xl overflow-hidden z-50">
                <div className="px-4 py-3 border-b border-white/10 flex items-center justify-between gap-2 bg-[var(--as-surface)]">
                  <div>
                    <h3 className="font-display text-sm font-bold text-white">Notifications</h3>
                    <p className="text-[11px] text-white/70">
                      Identifiant : <span className="text-[var(--as-gold)] font-semibold">{visitorLabel}</span>
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => setNotifOpen(false)}
                    aria-label="Fermer les notifications"
                    className="w-9 h-9 rounded-full flex items-center justify-center text-white/75 hover:text-white hover:bg-white/10 cursor-pointer"
                  >
                    <X className="w-4 h-4" />
                  </button>
                </div>

                <div className="max-h-80 overflow-y-auto divide-y divide-white/10">
                  {notifications.length === 0 ? (
                    <div className="p-6 text-center text-xs text-white/75">
                      Aucune notification pour le moment. Vous serez prévenu ici dès qu’un de vos signalements est réglé.
                    </div>
                  ) : (
                    notifications.map(notif => {
                      const isAward = notif.workId === 'monthly_award';
                      return (
                        <div
                          key={notif.id}
                          className={`p-4 space-y-2 ${
                            isAward
                              ? notif.read
                                ? 'bg-amber-400/[0.06]'
                                : 'bg-amber-400/[0.14]'
                              : notif.read
                                ? 'bg-transparent'
                                : 'bg-[var(--as-accent)]/40'
                          }`}
                        >
                          <div className="flex items-start justify-between gap-2">
                            <div className="space-y-1 min-w-0">
                              {isAward && (
                                <p className="inline-flex items-center gap-1.5 text-[11px] font-extrabold text-amber-300">
                                  <Trophy className="w-3.5 h-3.5 shrink-0" />
                                  <span>
                                    {notif.workTitle || 'Utilisateur du mois'}
                                    {notif.episodeLabel ? ` · ${notif.episodeLabel}` : ''}
                                  </span>
                                </p>
                              )}
                              <p className="text-xs text-white/95 leading-relaxed">{notif.message}</p>
                            </div>
                            <div className="flex items-center gap-1 shrink-0">
                              {!notif.read && (
                                <button
                                  type="button"
                                  onClick={() => onMarkNotificationRead(notif.id)}
                                  title="Marquer comme lu"
                                  aria-label="Marquer comme lu"
                                  className="p-1.5 rounded-lg text-emerald-300 hover:bg-emerald-500/20 cursor-pointer"
                                >
                                  <Check className="w-3.5 h-3.5" />
                                </button>
                              )}
                              <button
                                type="button"
                                onClick={() => onDeleteNotification(notif.id)}
                                title="Supprimer"
                                aria-label="Supprimer la notification"
                                className="p-1.5 rounded-lg text-white/60 hover:text-rose-300 hover:bg-white/10 cursor-pointer"
                              >
                                <Trash2 className="w-3.5 h-3.5" />
                              </button>
                            </div>
                          </div>
                          <p className="text-[10px] text-white/60 tabular-nums">
                            {formatNotifDate(notif.createdAt)}
                          </p>
                        </div>
                      );
                    })
                  )}
                </div>
              </div>
            )}
          </div>

          {/* 3. Info / À propos */}
          <button
            type="button"
            onClick={onOpenInfo}
            aria-label="À propos et support"
            title="À propos et contact"
            className="w-9 h-9 sm:w-11 sm:h-11 rounded-full hover:bg-white/10 text-[var(--as-gold)] flex items-center justify-center transition-colors cursor-pointer"
          >
            <Info className="w-[18px] h-[18px] sm:w-6 sm:h-6" strokeWidth={2.2} />
          </button>

          {/* 4. Refresh Catalog */}
          <button
            type="button"
            onClick={onRefresh}
            disabled={isRefreshing}
            aria-label="Actualiser le catalogue"
            title="Actualiser"
            className="w-9 h-9 sm:w-11 sm:h-11 rounded-full hover:bg-white/10 text-[var(--as-gold)] flex items-center justify-center transition-colors cursor-pointer disabled:opacity-60"
          >
            <RefreshCw
              className={`w-[18px] h-[18px] sm:w-6 sm:h-6 ${isRefreshing ? 'animate-spin' : ''}`}
              strokeWidth={2.3}
            />
          </button>

          {/* 5. Red Heart Donations shortcut (only visible when donations are enabled) */}
          {showDonateButton && (
            <button
              type="button"
              onClick={onOpenDonate}
              aria-label="Soutenir Animstream"
              title="Soutenir le projet"
              className="w-9 h-9 sm:w-11 sm:h-11 rounded-full hover:bg-white/10 flex items-center justify-center transition-colors cursor-pointer"
            >
              <Heart className="w-[18px] h-[18px] sm:w-6 sm:h-6 fill-[#DC2626] text-[#DC2626]" />
            </button>
          )}
        </div>
      </div>
    </header>
  );
};

interface BottomCapsuleDockProps {
  activeTab: AppPrimaryTab;
  onSelectTab: (tab: AppPrimaryTab) => void;
  downloadsCount: number;
}

export const BottomCapsuleDock: React.FC<BottomCapsuleDockProps> = ({
  activeTab,
  onSelectTab,
  downloadsCount
}) => {
  const items: Array<{ id: AppPrimaryTab; label: string; badge?: number }> = [
    { id: 'anime', label: 'Anime' },
    { id: 'social', label: 'Social' },
    { id: 'offline', label: 'Offline', badge: downloadsCount > 0 ? downloadsCount : undefined }
  ];

  return (
    <div className="fixed bottom-4 inset-x-0 z-40 flex justify-center px-4 pointer-events-none">
      <nav
        aria-label="Navigation principale"
        className="pointer-events-auto inline-flex items-center gap-1 bg-[var(--as-surface)]/95 backdrop-blur-md border border-white/10 rounded-full p-1.5 shadow-[0_14px_34px_rgba(18,10,20,0.6)] transition-colors"
      >
        {items.map(item => {
          const isActive = activeTab === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => onSelectTab(item.id)}
              className={`min-h-[44px] px-5 sm:px-7 py-2 rounded-full font-display text-sm sm:text-base font-medium transition-all cursor-pointer flex items-center gap-1.5 whitespace-nowrap ${
                isActive
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] shadow-inner font-semibold'
                  : 'text-white/90 hover:text-white hover:bg-white/10'
              }`}
            >
              <span>{item.label}</span>
              {typeof item.badge === 'number' && (
                <span className="px-1.5 py-0.5 rounded-full bg-white/15 text-[11px] font-bold tabular-nums leading-none">
                  {item.badge}
                </span>
              )}
            </button>
          );
        })}
      </nav>
    </div>
  );
};
