import React from 'react';
import { Film as FilmIcon, Download, Code2, Search, Settings } from 'lucide-react';

interface NavbarProps {
  activeTab: 'catalog' | 'downloads' | 'code';
  setActiveTab: (tab: 'catalog' | 'downloads' | 'code') => void;
  searchQuery: string;
  setSearchQuery: (q: string) => void;
  downloadsCount: number;
  onOpenConfig: () => void;
}

export const Navbar: React.FC<NavbarProps> = ({
  activeTab,
  setActiveTab,
  searchQuery,
  setSearchQuery,
  downloadsCount,
  onOpenConfig
}) => {
  return (
    <header className="sticky top-0 z-40 bg-zinc-950/90 backdrop-blur-md border-b border-zinc-800 px-4 lg:px-8 py-3">
      <div className="max-w-7xl mx-auto flex flex-col md:flex-row items-center justify-between gap-4">
        
        {/* Brand / Logo */}
        <div className="flex items-center justify-between w-full md:w-auto">
          <button
            type="button"
            onClick={() => setActiveTab('catalog')}
            className="flex items-center gap-3 cursor-pointer group text-left"
          >
            <div className="w-10 h-10 rounded-xl bg-gradient-to-tr from-red-600 to-rose-500 flex items-center justify-center shadow-lg shadow-red-600/30 group-hover:scale-105 transition-transform">
              <FilmIcon className="w-5 h-5 text-white" />
            </div>
            <div>
              <h1 className="text-xl font-black tracking-wider text-white flex items-center gap-1.5">
                CINE<span className="text-red-500">FLOW</span>
              </h1>
              <p className="text-[10px] text-zinc-400 font-medium tracking-wide">
                Streaming HD & Mode Hors-Ligne
              </p>
            </div>
          </button>

          <button 
            type="button"
            onClick={onOpenConfig}
            aria-label="Paramètres de connexion"
            className="md:hidden p-2 rounded-lg bg-zinc-900 border border-zinc-800 text-zinc-300 hover:text-white"
          >
            <Settings className="w-5 h-5" />
          </button>
        </div>

        {/* Search Bar */}
        {activeTab === 'catalog' && (
          <div className="relative w-full md:w-80">
            <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-zinc-400 pointer-events-none" />
            <input
              type="search"
              aria-label="Rechercher un film, une série ou un animé"
              placeholder="Rechercher un film, une série, un animé..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full bg-zinc-900/80 border border-zinc-800 rounded-xl pl-10 pr-4 py-2 text-sm text-white placeholder-zinc-500 focus:outline-none focus:border-red-500 focus:ring-1 focus:ring-red-500 transition-all"
            />
          </div>
        )}

        {/* Navigation Tabs */}
        <nav className="flex items-center gap-2 w-full md:w-auto justify-center" aria-label="Navigation principale">
          <button
            type="button"
            onClick={() => setActiveTab('catalog')}
            className={`flex-1 md:flex-initial flex items-center justify-center gap-2 px-4 py-2 rounded-xl text-sm font-medium transition-all ${
              activeTab === 'catalog'
                ? 'bg-red-600 text-white shadow-lg shadow-red-600/25'
                : 'bg-zinc-900 text-zinc-400 hover:text-white hover:bg-zinc-800/80 border border-zinc-800'
            }`}
          >
            <FilmIcon className="w-4 h-4" />
            <span>Catalogue</span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('downloads')}
            className={`flex-1 md:flex-initial flex items-center justify-center gap-2 px-4 py-2 rounded-xl text-sm font-medium transition-all relative ${
              activeTab === 'downloads'
                ? 'bg-red-600 text-white shadow-lg shadow-red-600/25'
                : 'bg-zinc-900 text-zinc-400 hover:text-white hover:bg-zinc-800/80 border border-zinc-800'
            }`}
          >
            <Download className="w-4 h-4" />
            <span>Hors-ligne</span>
            {downloadsCount > 0 && (
              <span
                aria-label={`${downloadsCount} téléchargements`}
                className="bg-rose-500 text-white text-[10px] font-bold px-1.5 py-0.5 rounded-full shadow"
              >
                {downloadsCount}
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={() => setActiveTab('code')}
            className={`flex-1 md:flex-initial flex items-center justify-center gap-2 px-4 py-2 rounded-xl text-sm font-medium transition-all ${
              activeTab === 'code'
                ? 'bg-red-600 text-white shadow-lg shadow-red-600/25'
                : 'bg-zinc-900 text-zinc-400 hover:text-white hover:bg-zinc-800/80 border border-zinc-800'
            }`}
          >
            <Code2 className="w-4 h-4" />
            <span>Code Android</span>
          </button>

          <button
            type="button"
            onClick={onOpenConfig}
            aria-label="Configurer la source"
            className="hidden md:flex items-center gap-1.5 p-2 rounded-xl bg-zinc-900 border border-zinc-800 text-zinc-300 hover:text-white hover:bg-zinc-800 text-sm font-medium transition-all"
          >
            <Settings className="w-4 h-4" />
          </button>
        </nav>

      </div>
    </header>
  );
};
