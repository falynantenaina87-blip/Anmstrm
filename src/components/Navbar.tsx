import React, { useEffect, useRef, useState } from 'react';
import {
  Bell,
  Check,
  Download,
  Heart,
  Home,
  Info,
  Menu,
  MessageSquare,
  Palette,
  RefreshCw,
  Trash2,
  Trophy,
  X
} from 'lucide-react';
import { AnimstreamLogoMark, AnimstreamScriptWordmark } from './IntroSplash';
import { VisitorNotification } from '../services/communityService';

export type AppPrimaryTab = 'anime' | 'social' | 'offline';
export type AnimeFilterSection = 'discover' | 'popular' | 'newest' | 'favorites' | 'catalog';

interface NavbarProps {
  activeTab: AppPrimaryTab;
  onSelectTab: (tab: AppPrimaryTab) => void;
  showSocialTab?: boolean;
  downloadsCount?: number;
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
  activeTab,
  onSelectTab,
  showSocialTab = true,
  downloadsCount = 0,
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
  const [menuOpen, setMenuOpen] = useState(false);
  const notifBoxRef = useRef<HTMLDivElement | null>(null);
  const menuBoxRef = useRef<HTMLDivElement | null>(null);

  const unreadCount = notifications.filter(n => !n.read).length;

  useEffect(() => {
    if (!notifOpen && !menuOpen) return;
    const handleOutside = (e: PointerEvent) => {
      if (notifOpen && notifBoxRef.current && !notifBoxRef.current.contains(e.target as Node)) {
        setNotifOpen(false);
      }
      if (menuOpen && menuBoxRef.current && !menuBoxRef.current.contains(e.target as Node)) {
        setMenuOpen(false);
      }
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setNotifOpen(false);
        setMenuOpen(false);
      }
    };
    window.addEventListener('pointerdown', handleOutside);
    window.addEventListener('keydown', handleKey);
    return () => {
      window.removeEventListener('pointerdown', handleOutside);
      window.removeEventListener('keydown', handleKey);
    };
  }, [notifOpen, menuOpen]);

  const navItems: Array<{ id: AppPrimaryTab; label: string; count?: number }> = [
    { id: 'anime', label: 'Accueil' },
    ...(showSocialTab ? [{ id: 'social' as AppPrimaryTab, label: 'Social' }] : []),
    { id: 'offline', label: 'Hors-ligne', count: downloadsCount > 0 ? downloadsCount : undefined }
  ];

  return (
    <header className="sticky top-0 z-40 bg-[var(--as-surface)]/88 backdrop-blur-xl border-b border-white/[0.08] px-3.5 sm:px-6 lg:px-8 transition-colors">
      <div className="max-w-7xl mx-auto h-14 sm:h-16 flex items-center justify-between gap-4 sm:gap-8">
        {/* Zone 1: Official App Icon + Clean Wordmark */}
        <button
          type="button"
          onClick={onBrandClick}
          className="flex items-center gap-2.5 text-left whitespace-nowrap shrink-0 cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] rounded-xl py-1 pr-2"
          aria-label="Accueil Animstream"
        >
          <AnimstreamLogoMark className="w-8 h-8 sm:w-9 sm:h-9" rounded="rounded-[10px]" />
          <AnimstreamScriptWordmark className="text-[19px] sm:text-[21px]" />
        </button>

        {/* Zone 2: Clean Typography Desktop Navigation */}
        <nav
          aria-label="Navigation principale"
          className="hidden md:flex items-center gap-7 h-full"
        >
          {navItems.map(item => {
            const isActive = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => onSelectTab(item.id)}
                className={`relative h-full inline-flex items-center text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] rounded-md ${
                  isActive
                    ? 'text-white font-semibold'
                    : 'text-white/65 hover:text-white'
                }`}
              >
                <span className="inline-flex items-center gap-1.5">
                  <span>{item.label}</span>
                  {typeof item.count === 'number' && (
                    <span className="text-[11px] font-semibold text-[var(--as-gold)] tabular-nums">
                      {item.count}
                    </span>
                  )}
                </span>
                {isActive && (
                  <span
                    aria-hidden="true"
                    className="absolute inset-x-0 bottom-0 h-[2px] rounded-full bg-[#FB7185]"
                  />
                )}
              </button>
            );
          })}
        </nav>

        {/* Zone 3: Grouped Actions (Notifications + Consolidated Menu) */}
        <div className="flex items-center gap-1.5 shrink-0">
          {/* Notifications Bell */}
          <div className="relative" ref={notifBoxRef}>
            <button
              type="button"
              onClick={() => {
                setMenuOpen(false);
                setNotifOpen(prev => !prev);
              }}
              aria-label="Notifications"
              aria-expanded={notifOpen}
              title="Notifications"
              className={`relative w-10 h-10 rounded-full flex items-center justify-center transition-colors cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] ${
                notifOpen ? 'bg-white/15 text-white' : 'text-white/80 hover:bg-white/10 hover:text-white'
              }`}
            >
              <Bell className="w-[19px] h-[19px]" strokeWidth={2} />
              {unreadCount > 0 && (
                <span className="absolute top-1.5 right-1.5 min-w-[16px] h-[16px] px-1 rounded-full bg-[#E11D48] text-white text-[10px] font-bold flex items-center justify-center tabular-nums shadow">
                  {unreadCount}
                </span>
              )}
            </button>

            {notifOpen && (
              <div className="fixed sm:absolute right-3 sm:right-0 top-14 sm:top-full mt-2 w-[calc(100vw-24px)] max-w-sm sm:w-96 bg-[var(--as-surface-muted)]/98 backdrop-blur-xl border border-white/12 rounded-2xl shadow-2xl overflow-hidden z-50">
                <div className="px-4 py-3 border-b border-white/10 flex items-center justify-between gap-2">
                  <div>
                    <h3 className="font-display text-sm font-bold text-white">Notifications</h3>
                    <p className="text-[11px] text-white/60 tabular-nums">
                      Session · {visitorLabel}
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => setNotifOpen(false)}
                    aria-label="Fermer les notifications"
                    className="w-8 h-8 rounded-full flex items-center justify-center text-white/65 hover:text-white hover:bg-white/10 cursor-pointer"
                  >
                    <X className="w-4 h-4" />
                  </button>
                </div>

                <div className="max-h-80 overflow-y-auto divide-y divide-white/[0.08]">
                  {notifications.length === 0 ? (
                    <div className="p-6 text-center text-xs text-white/65">
                      Aucune notification pour le moment. Vous serez prévenu ici dès qu’un signalement est réglé.
                    </div>
                  ) : (
                    notifications.map(notif => {
                      const isAward = notif.workId === 'monthly_award';
                      return (
                        <div
                          key={notif.id}
                          className={`p-4 space-y-1.5 ${
                            isAward
                              ? notif.read
                                ? 'bg-amber-400/[0.05]'
                                : 'bg-amber-400/[0.12]'
                              : notif.read
                                ? 'bg-transparent'
                                : 'bg-[var(--as-accent)]/30'
                          }`}
                        >
                          <div className="flex items-start justify-between gap-2">
                            <div className="space-y-1 min-w-0">
                              {isAward && (
                                <p className="inline-flex items-center gap-1.5 text-[11px] font-semibold text-amber-300">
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
                                className="p-1.5 rounded-lg text-white/55 hover:text-rose-300 hover:bg-white/10 cursor-pointer"
                              >
                                <Trash2 className="w-3.5 h-3.5" />
                              </button>
                            </div>
                          </div>
                          <p className="text-[11px] text-white/50 tabular-nums">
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

          {/* Grouped Menu Dropdown (replaces Palette, Info, Refresh, Donate buttons) */}
          <div className="relative" ref={menuBoxRef}>
            <button
              type="button"
              onClick={() => {
                setNotifOpen(false);
                setMenuOpen(prev => !prev);
              }}
              aria-label="Menu"
              aria-expanded={menuOpen}
              title="Menu et préférences"
              className={`h-10 px-3 rounded-full border flex items-center gap-2 text-xs font-semibold transition-colors cursor-pointer whitespace-nowrap shrink-0 focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] ${
                menuOpen
                  ? 'bg-white/15 border-white/25 text-white'
                  : 'bg-white/[0.06] border-white/[0.1] text-white/90 hover:bg-white/12 hover:text-white'
              }`}
            >
              {menuOpen ? (
                <X className="w-4 h-4" strokeWidth={2.1} />
              ) : (
                <Menu className="w-4 h-4" strokeWidth={2.1} />
              )}
              <span className="hidden sm:inline">Menu</span>
            </button>

            {menuOpen && (
              <div
                role="menu"
                aria-label="Actions rapides"
                className="absolute right-0 top-full mt-2 w-60 bg-[var(--as-surface-muted)]/98 backdrop-blur-xl border border-white/12 rounded-2xl shadow-2xl overflow-hidden z-50 py-1.5"
              >
                <div className="px-4 py-2.5 border-b border-white/[0.08] flex items-center gap-2.5">
                  <AnimstreamLogoMark className="w-8 h-8" rounded="rounded-lg" />
                  <div className="min-w-0">
                    <p className="font-display text-xs font-bold text-white truncate">Animstream</p>
                    <p className="text-[11px] text-white/55 truncate tabular-nums">{visitorLabel}</p>
                  </div>
                </div>

                <div className="py-1">
                  <button
                    type="button"
                    role="menuitem"
                    disabled={isRefreshing}
                    onClick={() => {
                      setMenuOpen(false);
                      onRefresh();
                    }}
                    className="w-full px-4 py-2.5 flex items-center gap-3 text-left text-sm text-white/90 hover:bg-white/[0.08] hover:text-white disabled:opacity-50 transition-colors cursor-pointer"
                  >
                    <RefreshCw
                      className={`w-4 h-4 text-[var(--as-gold)] shrink-0 ${isRefreshing ? 'animate-spin' : ''}`}
                    />
                    <span>Actualiser le catalogue</span>
                  </button>

                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setMenuOpen(false);
                      onOpenThemeCustomizer();
                    }}
                    className="w-full px-4 py-2.5 flex items-center gap-3 text-left text-sm text-white/90 hover:bg-white/[0.08] hover:text-white transition-colors cursor-pointer"
                  >
                    <Palette className="w-4 h-4 text-[var(--as-gold)] shrink-0" />
                    <span>Apparence & couleurs</span>
                  </button>

                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setMenuOpen(false);
                      onOpenInfo();
                    }}
                    className="w-full px-4 py-2.5 flex items-center gap-3 text-left text-sm text-white/90 hover:bg-white/[0.08] hover:text-white transition-colors cursor-pointer"
                  >
                    <Info className="w-4 h-4 text-[var(--as-gold)] shrink-0" />
                    <span>À propos & note</span>
                  </button>

                  {showDonateButton && (
                    <>
                      <div className="my-1 border-t border-white/[0.08]" />
                      <button
                        type="button"
                        role="menuitem"
                        onClick={() => {
                          setMenuOpen(false);
                          onOpenDonate();
                        }}
                        className="w-full px-4 py-2.5 flex items-center gap-3 text-left text-sm text-rose-200 hover:bg-rose-500/15 hover:text-white transition-colors cursor-pointer"
                      >
                        <Heart className="w-4 h-4 fill-[#E11D48] text-[#E11D48] shrink-0" />
                        <span>Soutenir le projet</span>
                      </button>
                    </>
                  )}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </header>
  );
};

interface BottomCapsuleDockProps {
  activeTab: AppPrimaryTab;
  onSelectTab: (tab: AppPrimaryTab) => void;
  showSocialTab?: boolean;
  downloadsCount: number;
}

export const BottomCapsuleDock: React.FC<BottomCapsuleDockProps> = ({
  activeTab,
  onSelectTab,
  showSocialTab = true,
  downloadsCount
}) => {
  const items: Array<{
    id: AppPrimaryTab;
    label: string;
    icon: React.ComponentType<{ className?: string; strokeWidth?: number }>;
    badge?: number;
  }> = [
    { id: 'anime', label: 'Accueil', icon: Home },
    ...(showSocialTab ? [{ id: 'social' as AppPrimaryTab, label: 'Social', icon: MessageSquare }] : []),
    {
      id: 'offline',
      label: 'Hors-ligne',
      icon: Download,
      badge: downloadsCount > 0 ? downloadsCount : undefined
    }
  ];

  return (
    <nav
      aria-label="Navigation mobile"
      className={`md:hidden fixed bottom-0 inset-x-0 z-40 bg-[var(--as-surface)]/92 backdrop-blur-xl border-t border-white/[0.08] grid ${
        items.length === 2 ? 'grid-cols-2' : 'grid-cols-3'
      } h-16 px-2 pb-[env(safe-area-inset-bottom)] transition-colors`}
    >
      {items.map(item => {
        const isActive = activeTab === item.id;
        const Icon = item.icon;
        return (
          <button
            key={item.id}
            type="button"
            onClick={() => onSelectTab(item.id)}
            className={`relative flex flex-col items-center justify-center gap-0.5 min-h-[44px] transition-colors cursor-pointer whitespace-nowrap focus:outline-none ${
              isActive ? 'text-white' : 'text-white/55 hover:text-white/85'
            }`}
          >
            {isActive && (
              <span
                aria-hidden="true"
                className="absolute top-0 w-10 h-[2px] rounded-full bg-[#FB7185]"
              />
            )}
            <span className="relative flex items-center justify-center">
              <Icon
                className={`w-5 h-5 ${isActive ? 'text-[#FB7185]' : ''}`}
                strokeWidth={isActive ? 2.3 : 1.9}
              />
              {typeof item.badge === 'number' && (
                <span className="absolute -top-1.5 -right-3 min-w-[16px] h-[16px] px-1 rounded-full bg-[#E11D48] text-white text-[10px] font-bold flex items-center justify-center tabular-nums leading-none">
                  {item.badge}
                </span>
              )}
            </span>
            <span className="text-[11px] font-medium tracking-tight">{item.label}</span>
          </button>
        );
      })}
    </nav>
  );
};
