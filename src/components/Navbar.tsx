import React from 'react';
import { Search } from 'lucide-react';
import { AnimstreamMark } from './IntroSplash';

export type NavSection = 'discover' | 'popular' | 'newest' | 'catalog' | 'downloads';

interface NavbarProps {
  activeSection: NavSection;
  setActiveSection: (section: NavSection) => void;
  searchQuery: string;
  setSearchQuery: (q: string) => void;
  downloadsCount: number;
}

export const Navbar: React.FC<NavbarProps> = ({
  activeSection,
  setActiveSection,
  searchQuery,
  setSearchQuery,
  downloadsCount
}) => {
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
      <div className="max-w-7xl mx-auto h-16 flex items-center justify-between gap-8">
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

        {/* Zone 3: Search Action */}
        <div className="relative w-44 sm:w-64 shrink-0">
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
