import React, { useEffect, useRef, useState } from 'react';
import { Bell, Check, Search, Trash2, X } from 'lucide-react';
import { AnimstreamMark } from './IntroSplash';
import { VisitorNotification } from '../services/communityService';

export type NavSection = 'discover' | 'popular' | 'newest' | 'catalog' | 'downloads';

interface NavbarProps {
  activeSection: NavSection;
  setActiveSection: (section: NavSection) => void;
  searchQuery: string;
  setSearchQuery: (q: string) => void;
  downloadsCount: number;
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
  activeSection,
  setActiveSection,
  searchQuery,
  setSearchQuery,
  downloadsCount,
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
    window.addEventListener('pointerdown', handleOutside);
    return () => window.removeEventListener('pointerdown', handleOutside);
  }, [notifOpen]);

  const navItems: { id: NavSection; label: string }[] = [
    { id: 'discover', label: 'Découvrir' },
    { id: 'popular', label: 'Populaires' },
    { id: 'newest', label: 'Nouveautés' },
    { id: 'catalog', label: 'Catalogue A–Z' },
    {
      id: 'downloads',
      label: downloadsCount > 0 ? `Hors-ligne (${downloadsCount})` : 'Hors-ligne'
    }
  ];

  return (
    <header className="sticky top-0 z-40 bg-[#08090C]/90 backdrop-blur-md border-b border-white/[0.06] px-4 lg:px-8">
      <div className="max-w-7xl mx-auto h-16 flex items-center justify-between gap-4 lg:gap-8">
        {/* Zone 1: Brand Mark + Single-line Wordmark */}
        <button
          type="button"
          onClick={() => setActiveSection('discover')}
          className="flex items-center gap-2.5 text-left whitespace-nowrap shrink-0 cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-rose-500 rounded-lg"
        >
          <AnimstreamMark className="w-8 h-8 shrink-0" />
          <span className="font-display text-lg font-extrabold tracking-tight text-white whitespace-nowrap shrink-0">
            Anim<span className="text-rose-500">stream</span>
          </span>
        </button>

        {/* Zone 2: Clean Single-Line Typography Nav Links */}
        <nav
          className="hidden md:flex items-center gap-6 text-sm font-medium"
          aria-label="Navigation principale"
        >
          {navItems.map(item => {
            const isActive = activeSection === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setActiveSection(item.id)}
                className={`relative py-2 whitespace-nowrap shrink-0 transition-colors cursor-pointer ${
                  isActive ? 'text-white font-semibold' : 'text-zinc-400 hover:text-zinc-100'
                }`}
              >
                <span>{item.label}</span>
                {isActive && (
                  <span
                    aria-hidden="true"
                    className="absolute left-0 right-0 -bottom-[1px] h-0.5 bg-rose-500 rounded-full"
                  />
                )}
              </button>
            );
          })}
        </nav>

        {/* Zone 3: Search Action + Notifications */}
        <div className="flex items-center gap-2.5 shrink-0">
          <div className="relative w-36 sm:w-56 lg:w-64 shrink-0">
            <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-zinc-500 pointer-events-none" />
            <input
              type="search"
              aria-label="Rechercher un animé"
              placeholder="Rechercher un animé…"
              value={searchQuery}
              onChange={e => {
                setSearchQuery(e.target.value);
                if (e.target.value.trim() && activeSection === 'downloads') {
                  setActiveSection('discover');
                }
              }}
              className="w-full h-10 bg-[#11131B] border border-white/[0.08] rounded-xl pl-9 pr-3 text-sm text-white placeholder-zinc-500 focus:outline-none focus:border-rose-500 transition-colors"
            />
          </div>

          <div className="relative" ref={notifBoxRef}>
            <button
              type="button"
              onClick={() => setNotifOpen(prev => !prev)}
              aria-label="Notifications"
              className="relative w-10 h-10 rounded-xl bg-[#11131B] border border-white/[0.08] text-zinc-300 hover:text-white flex items-center justify-center transition-colors cursor-pointer"
            >
              <Bell className="w-4 h-4" />
              {unreadCount > 0 && (
                <span className="absolute -top-1 -right-1 min-w-[18px] h-[18px] px-1 rounded-full bg-rose-600 text-white text-[10px] font-bold flex items-center justify-center tabular-nums">
                  {unreadCount}
                </span>
              )}
            </button>

            {notifOpen && (
              <div className="absolute right-0 mt-2 w-80 sm:w-96 bg-[#11131B] border border-white/[0.08] rounded-2xl shadow-2xl overflow-hidden z-50">
                <div className="px-4 py-3 border-b border-white/[0.06] flex items-center justify-between gap-2">
                  <div>
                    <h3 className="font-display text-sm font-bold text-white">
                      Notifications
                    </h3>
                    <p className="text-[11px] text-zinc-400">
                      Identifiant : <span className="text-zinc-200 font-semibold">{visitorLabel}</span>
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => setNotifOpen(false)}
                    aria-label="Fermer les notifications"
                    className="p-1.5 rounded-lg text-zinc-400 hover:text-white hover:bg-white/[0.06] cursor-pointer"
                  >
                    <X className="w-4 h-4" />
                  </button>
                </div>

                <div className="max-h-80 overflow-y-auto divide-y divide-white/[0.06]">
                  {notifications.length === 0 ? (
                    <div className="p-6 text-center text-xs text-zinc-400">
                      Aucune notification pour le moment. Vous serez prévenu ici dès qu’un de vos signalements est réglé.
                    </div>
                  ) : (
                    notifications.map(notif => (
                      <div
                        key={notif.id}
                        className={`p-4 space-y-2 ${
                          notif.read ? 'bg-transparent' : 'bg-rose-950/20'
                        }`}
                      >
                        <div className="flex items-start justify-between gap-2">
                          <p className="text-xs text-zinc-200 leading-relaxed">
                            {notif.message}
                          </p>
                          <div className="flex items-center gap-1 shrink-0">
                            {!notif.read && (
                              <button
                                type="button"
                                onClick={() => onMarkNotificationRead(notif.id)}
                                title="Marquer comme lu"
                                aria-label="Marquer comme lu"
                                className="p-1 rounded-lg text-emerald-400 hover:bg-emerald-500/10 cursor-pointer"
                              >
                                <Check className="w-3.5 h-3.5" />
                              </button>
                            )}
                            <button
                              type="button"
                              onClick={() => onDeleteNotification(notif.id)}
                              title="Supprimer"
                              aria-label="Supprimer la notification"
                              className="p-1 rounded-lg text-zinc-500 hover:text-rose-400 hover:bg-white/[0.06] cursor-pointer"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                            </button>
                          </div>
                        </div>
                        <p className="text-[10px] text-zinc-500 tabular-nums">
                          {formatNotifDate(notif.createdAt)}
                        </p>
                      </div>
                    ))
                  )}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Mobile compact navigation row */}
      <nav
        aria-label="Navigation mobile"
        className="flex md:hidden items-center gap-4 overflow-x-auto pb-2.5 pt-0.5 text-xs font-medium no-scrollbar"
      >
        {navItems.map(item => {
          const isActive = activeSection === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => setActiveSection(item.id)}
              className={`py-1.5 whitespace-nowrap shrink-0 border-b-2 transition-colors ${
                isActive
                  ? 'text-white border-rose-500 font-semibold'
                  : 'text-zinc-400 border-transparent hover:text-zinc-200'
              }`}
            >
              {item.label}
            </button>
          );
        })}
      </nav>
    </header>
  );
};
