import React, { useEffect, useMemo, useRef, useState } from 'react';
import { GroupedWork } from '../types';
import { smartSearchWorks } from '../utils/catalogLogic';
import { ResumeWorkItem } from '../utils/resumeHelper';
import { CachedAnimePosterEntry, fetchAnimePosterFromFirestore } from '../services/communityService';
import { AnimeFilterSection } from './Navbar';
import {
  AlertCircle,
  ChevronRight,
  Heart,
  LayoutGrid,
  List,
  Loader2,
  Play,
  RefreshCw,
  Search,
  Tv,
  X
} from 'lucide-react';

interface HomeCatalogProps {
  works: GroupedWork[];
  popularWorks: GroupedWork[];
  newestWorks: GroupedWork[];
  favoriteWorks: GroupedWork[];
  favoriteIds: Set<string>;
  resumeItems: ResumeWorkItem[];
  activeFilter: AnimeFilterSection;
  onChangeFilter: (filter: AnimeFilterSection) => void;
  searchQuery: string;
  onSearchQueryChange: (q: string) => void;
  onSelectWork: (work: GroupedWork) => void;
  onResumeItem: (item: ResumeWorkItem) => void;
  onToggleFavorite: (work: GroupedWork) => void;
  isLoading: boolean;
  syncStatusText?: string | null;
  error: string | null;
  onRetry: () => void;
  viewMode: 'grid' | 'list';
  onViewModeChange: (mode: 'grid' | 'list') => void;
}

const INITIAL_RENDER_LIMIT = 80;
const ALPHABET = ['Tous', '#', ...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('')];

function buildWorkMetaLine(work: GroupedWork): string {
  const parts: string[] = [];
  if (work.release_year > 1900) parts.push(String(work.release_year));
  if (work.seasons.length > 0) {
    parts.push(`${work.seasons.length} ${work.seasons.length > 1 ? 'saisons' : 'saison'}`);
  }
  if (work.availableLanguages.length > 0) {
    parts.push(work.availableLanguages.slice(0, 2).join(' · '));
  }
  return parts.join(' · ');
}

interface OverlaidAnimeCardProps {
  work: GroupedWork;
  isFavorite: boolean;
  onToggleFavorite: (work: GroupedWork) => void;
  onClick: () => void;
  subtitle?: string;
  progressPercent?: number;
  className?: string;
}

const OverlaidAnimeCard: React.FC<OverlaidAnimeCardProps> = ({
  work,
  isFavorite,
  onToggleFavorite,
  onClick,
  subtitle,
  progressPercent,
  className = 'h-[146px] sm:h-[168px] w-full'
}) => {
  const [imgError, setImgError] = useState(false);
  const imgUrl = !imgError ? work.backdrop_url || work.poster_url : '';
  const monogram = work.titre_serie.trim().slice(0, 2).toUpperCase() || 'AN';
  const metaText = subtitle || (work.availableLanguages.length > 0 ? work.availableLanguages.slice(0, 2).join(' · ') : '');

  return (
    <div
      className={`group relative rounded-2xl overflow-hidden bg-gradient-to-br from-[#2B2638] via-[#1C1826] to-[#110F18] border border-white/[0.08] shadow-sm transition-all duration-200 hover:border-white/25 hover:-translate-y-0.5 ${className}`}
    >
      <button
        type="button"
        onClick={onClick}
        className="w-full h-full text-left cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] block relative"
        aria-label={`Ouvrir ${work.titre_serie}`}
      >
        {imgUrl ? (
          <img
            src={imgUrl}
            alt={work.titre_serie}
            loading="lazy"
            referrerPolicy="no-referrer"
            onError={() => setImgError(true)}
            className="absolute inset-0 w-full h-full object-cover object-center transition-transform duration-300 group-hover:scale-105"
          />
        ) : (
          <div
            aria-hidden="true"
            className="absolute inset-0 flex items-center justify-center pb-8 opacity-20"
          >
            <span className="font-display text-3xl font-black text-white tracking-wider">
              {monogram}
            </span>
          </div>
        )}

        <div
          aria-hidden="true"
          className="absolute inset-0 bg-gradient-to-t from-black/92 via-black/38 to-black/10"
        />

        <div className="relative z-10 h-full flex flex-col justify-end text-left p-3 sm:p-3.5">
          <h4 className="font-display font-bold text-[13px] sm:text-[15px] text-white leading-snug line-clamp-2 drop-shadow">
            {work.titre_serie}
          </h4>
          {metaText && (
            <p className="mt-0.5 text-[11px] font-medium text-white/65 tabular-nums truncate">
              {metaText}
            </p>
          )}
        </div>

        {typeof progressPercent === 'number' && (
          <div className="absolute inset-x-3 bottom-1.5 h-[3px] rounded-full bg-white/20 overflow-hidden z-20">
            <div
              className="h-full bg-[#FB7185] rounded-full"
              style={{ width: `${Math.max(5, Math.min(100, progressPercent))}%` }}
            />
          </div>
        )}
      </button>

      <button
        type="button"
        onClick={e => {
          e.stopPropagation();
          onToggleFavorite(work);
        }}
        aria-label={
          isFavorite
            ? `Retirer ${work.titre_serie} des favoris`
            : `Ajouter ${work.titre_serie} aux favoris`
        }
        className={`absolute top-2 right-2 z-20 w-8 h-8 rounded-full flex items-center justify-center transition-all cursor-pointer ${
          isFavorite
            ? 'bg-black/65 opacity-100'
            : 'bg-black/45 opacity-85 sm:opacity-0 sm:group-hover:opacity-100 focus:opacity-100 hover:bg-black/75'
        }`}
      >
        <Heart
          className={`w-3.5 h-3.5 ${
            isFavorite ? 'fill-[#E11D48] text-[#E11D48]' : 'text-white/90'
          }`}
        />
      </button>
    </div>
  );
};

export const HomeCatalog: React.FC<HomeCatalogProps> = ({
  works,
  popularWorks,
  newestWorks,
  favoriteWorks,
  favoriteIds,
  resumeItems,
  activeFilter,
  onChangeFilter,
  searchQuery,
  onSearchQueryChange,
  onSelectWork,
  onResumeItem,
  onToggleFavorite,
  isLoading,
  syncStatusText,
  error,
  onRetry,
  viewMode,
  onViewModeChange
}) => {
  const [selectedLetter, setSelectedLetter] = useState<string>('Tous');
  const [renderLimit, setRenderLimit] = useState<number>(INITIAL_RENDER_LIMIT);
  const [heroImgError, setHeroImgError] = useState(false);

  const filteredAtoZ = useMemo(() => {
    const base = searchQuery.trim() ? smartSearchWorks(works, searchQuery) : works;
    if (selectedLetter === 'Tous' || searchQuery.trim()) return base;
    return base.filter(w => {
      const first = (w.titre_serie || '').trim().charAt(0).toUpperCase();
      if (selectedLetter === '#') return !/[A-Z]/.test(first);
      return first === selectedLetter;
    });
  }, [works, searchQuery, selectedLetter]);

  const visibleAtoZ = useMemo(
    () => filteredAtoZ.slice(0, renderLimit),
    [filteredAtoZ, renderLimit]
  );

  const featuredAnime = popularWorks[0] || newestWorks[0] || works[0] || null;

  const filterTabs: Array<{ id: AnimeFilterSection; label: string }> = [
    { id: 'discover', label: 'Découvrir' },
    { id: 'popular', label: 'Populaire' },
    { id: 'newest', label: 'Nouveautés' },
    {
      id: 'favorites',
      label: favoriteWorks.length > 0 ? `Favoris · ${favoriteWorks.length}` : 'Favoris'
    },
    { id: 'catalog', label: 'A–Z' }
  ];

  // Unified single-row toolbar: segmented filter bar + inline search
  const renderTopControls = () => (
    <div className="flex flex-col-reverse md:flex-row md:items-center md:justify-between gap-3">
      <div
        role="tablist"
        aria-label="Filtrer le catalogue"
        className="flex items-center gap-1 p-1 bg-[var(--as-surface)]/75 border border-white/[0.08] rounded-xl overflow-x-auto no-scrollbar max-w-full"
      >
        {filterTabs.map(tab => {
          const isActive = !searchQuery.trim() && activeFilter === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              role="tab"
              aria-selected={isActive}
              onClick={() => {
                if (searchQuery.trim()) onSearchQueryChange('');
                onChangeFilter(tab.id);
              }}
              className={`min-h-[38px] px-3.5 sm:px-4 rounded-lg text-xs sm:text-[13px] font-medium transition-all whitespace-nowrap shrink-0 cursor-pointer ${
                isActive
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] font-semibold shadow-sm'
                  : 'text-white/70 hover:text-white hover:bg-white/[0.06]'
              }`}
            >
              {tab.label}
            </button>
          );
        })}
      </div>

      <div className="relative w-full md:w-72 lg:w-80 shrink-0">
        <Search
          className="absolute left-3.5 top-1/2 -translate-y-1/2 w-4 h-4 text-white/55 pointer-events-none"
          strokeWidth={2.2}
        />
        <input
          type="search"
          aria-label="Rechercher un animé"
          placeholder="Rechercher un animé…"
          value={searchQuery}
          onChange={e => onSearchQueryChange(e.target.value)}
          className="w-full h-11 bg-[var(--as-surface)]/75 border border-white/[0.1] rounded-xl pl-10 pr-9 text-sm text-white placeholder:text-white/45 focus:outline-none focus:border-[#FB7185]/70 transition-colors"
        />
        {searchQuery.trim() && (
          <button
            type="button"
            onClick={() => onSearchQueryChange('')}
            aria-label="Effacer la recherche"
            className="absolute right-2.5 top-1/2 -translate-y-1/2 w-6 h-6 rounded-full bg-white/15 text-white hover:bg-white/25 flex items-center justify-center cursor-pointer"
          >
            <X className="w-3.5 h-3.5" />
          </button>
        )}
      </div>
    </div>
  );

  if (isLoading && works.length === 0) {
    return (
      <div className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="py-24 flex flex-col items-center justify-center gap-3 text-center">
          <Loader2 className="w-9 h-9 text-[#FB7185] animate-spin" />
          <p className="font-display text-white font-semibold text-base">
            {syncStatusText || 'Chargement du catalogue…'}
          </p>
          <p className="text-white/55 text-xs max-w-sm">
            Préparation des titres pour un accès rapide.
          </p>
        </div>
      </div>
    );
  }

  if (error && works.length === 0) {
    return (
      <div className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="py-12 flex items-center justify-center">
          <div className="max-w-md w-full bg-[var(--as-surface)]/90 border border-white/10 rounded-2xl p-8 text-center space-y-5 shadow-xl">
            <div className="w-12 h-12 rounded-xl bg-[var(--as-accent)]/30 text-[#FB7185] flex items-center justify-center mx-auto">
              <AlertCircle className="w-6 h-6" />
            </div>
            <div className="space-y-2">
              <h2 className="font-display text-xl font-bold text-white">
                Catalogue indisponible
              </h2>
              <p className="text-sm text-white/70">{error}</p>
            </div>
            <button
              type="button"
              onClick={onRetry}
              className="px-5 py-2.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-sm font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
            >
              <RefreshCw className="w-4 h-4" />
              <span>Réessayer</span>
            </button>
          </div>
        </div>
      </div>
    );
  }

  if (works.length === 0) {
    return (
      <div className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="py-16 flex items-center justify-center">
          <div className="max-w-md w-full bg-[var(--as-surface)]/90 border border-white/10 rounded-2xl p-8 text-center space-y-4">
            <Tv className="w-10 h-10 text-white/50 mx-auto" />
            <div className="space-y-1">
              <h2 className="font-display text-xl font-bold text-white">Aucun animé disponible</h2>
              <p className="text-sm text-white/65">
                Vérifiez votre connexion et actualisez le catalogue.
              </p>
            </div>
            <button
              type="button"
              onClick={onRetry}
              className="px-5 py-2.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-sm font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
            >
              <RefreshCw className="w-4 h-4" />
              <span>Actualiser</span>
            </button>
          </div>
        </div>
      </div>
    );
  }

  // Active Search view
  if (searchQuery.trim()) {
    const isActivelySearching = isLoading && filteredAtoZ.length === 0;
    return (
      <section className="space-y-5 pb-24">
        {renderTopControls()}
        <div className="flex flex-wrap items-baseline justify-between gap-2 border-b border-white/[0.08] pb-3">
          <h2 className="font-display text-xl font-bold text-white">
            Résultats pour « {searchQuery.trim()} »
          </h2>
          <p className="text-xs text-white/60 tabular-nums">
            {isActivelySearching
              ? 'Recherche…'
              : `${filteredAtoZ.length.toLocaleString('fr-FR')} ${
                  filteredAtoZ.length > 1 ? 'titres' : 'titre'
                }`}
          </p>
        </div>
        {isActivelySearching ? (
          <div className="py-16 bg-[var(--as-surface)]/70 rounded-2xl border border-white/[0.08] flex flex-col items-center justify-center gap-3 text-center">
            <Loader2 className="w-7 h-7 text-[#FB7185] animate-spin" />
            <p className="font-display font-semibold text-sm text-white">Recherche en cours…</p>
          </div>
        ) : (
          <AtoZCatalogList
            works={visibleAtoZ}
            totalCount={filteredAtoZ.length}
            viewMode={viewMode}
            favoriteIds={favoriteIds}
            onToggleFavorite={onToggleFavorite}
            onSelectWork={onSelectWork}
            onLoadMore={() => setRenderLimit(prev => prev + 80)}
          />
        )}
      </section>
    );
  }

  // Populaire Tab
  if (activeFilter === 'popular') {
    return (
      <section className="space-y-5 pb-24">
        {renderTopControls()}
        <div className="flex items-baseline justify-between border-b border-white/[0.08] pb-3">
          <h2 className="font-display text-xl sm:text-2xl font-bold text-white">Populaire</h2>
          <span className="text-xs text-white/55 tabular-nums">{popularWorks.length} titres</span>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5 sm:gap-4">
          {popularWorks.map(work => (
            <OverlaidAnimeCard
              key={work.id}
              work={work}
              isFavorite={favoriteIds.has(work.id)}
              onToggleFavorite={onToggleFavorite}
              onClick={() => onSelectWork(work)}
            />
          ))}
        </div>
      </section>
    );
  }

  // Nouveautés Tab
  if (activeFilter === 'newest') {
    return (
      <section className="space-y-5 pb-24">
        {renderTopControls()}
        <div className="flex items-baseline justify-between border-b border-white/[0.08] pb-3">
          <h2 className="font-display text-xl sm:text-2xl font-bold text-white">Nouveautés</h2>
          <span className="text-xs text-white/55 tabular-nums">{newestWorks.length} titres</span>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5 sm:gap-4">
          {newestWorks.map(work => (
            <OverlaidAnimeCard
              key={work.id}
              work={work}
              isFavorite={favoriteIds.has(work.id)}
              onToggleFavorite={onToggleFavorite}
              onClick={() => onSelectWork(work)}
            />
          ))}
        </div>
      </section>
    );
  }

  // Favoris Tab
  if (activeFilter === 'favorites') {
    return (
      <section className="space-y-5 pb-24">
        {renderTopControls()}
        <div className="flex items-baseline justify-between border-b border-white/[0.08] pb-3">
          <h2 className="font-display text-xl sm:text-2xl font-bold text-white">Mes Favoris</h2>
          <span className="text-xs text-white/55 tabular-nums">{favoriteWorks.length} titres</span>
        </div>

        {favoriteWorks.length === 0 ? (
          <div className="bg-[var(--as-surface)]/75 border border-white/[0.08] rounded-2xl p-12 text-center space-y-3">
            <Heart className="w-9 h-9 text-white/40 mx-auto" />
            <p className="font-display font-bold text-lg text-white">Aucun favori enregistré</p>
            <p className="text-sm text-white/65 max-w-md mx-auto">
              Ajoutez vos animés préférés avec le cœur pour les retrouver ici instantanément.
            </p>
            <button
              type="button"
              onClick={() => onChangeFilter('discover')}
              className="mt-2 px-5 py-2.5 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold cursor-pointer"
            >
              Découvrir le catalogue
            </button>
          </div>
        ) : (
          <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5 sm:gap-4">
            {favoriteWorks.map(work => (
              <OverlaidAnimeCard
                key={work.id}
                work={work}
                isFavorite={true}
                onToggleFavorite={onToggleFavorite}
                onClick={() => onSelectWork(work)}
              />
            ))}
          </div>
        )}
      </section>
    );
  }

  // Catalogue A–Z Tab
  if (activeFilter === 'catalog') {
    return (
      <section className="space-y-5 pb-24">
        {renderTopControls()}
        <div className="flex flex-wrap items-center justify-between gap-4 border-b border-white/[0.08] pb-3">
          <div>
            <h2 className="font-display text-xl sm:text-2xl font-bold text-white">
              Catalogue A–Z
            </h2>
            <p className="text-xs text-white/60 tabular-nums mt-0.5">
              {filteredAtoZ.length.toLocaleString('fr-FR')} animés disponibles
            </p>
          </div>

          <div className="inline-flex items-center bg-[var(--as-surface)]/80 border border-white/[0.08] rounded-xl p-1">
            <button
              type="button"
              onClick={() => onViewModeChange('list')}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium transition-colors cursor-pointer ${
                viewMode === 'list'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] font-semibold'
                  : 'text-white/65 hover:text-white'
              }`}
            >
              <List className="w-3.5 h-3.5" />
              <span>Liste</span>
            </button>
            <button
              type="button"
              onClick={() => onViewModeChange('grid')}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-medium transition-colors cursor-pointer ${
                viewMode === 'grid'
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] font-semibold'
                  : 'text-white/65 hover:text-white'
              }`}
            >
              <LayoutGrid className="w-3.5 h-3.5" />
              <span>Grille</span>
            </button>
          </div>
        </div>

        {/* Minimal Alphabet Strip */}
        <div className="flex items-center gap-1 overflow-x-auto pb-1 no-scrollbar">
          {ALPHABET.map(letter => (
            <button
              key={letter}
              type="button"
              onClick={() => {
                setSelectedLetter(letter);
                setRenderLimit(INITIAL_RENDER_LIMIT);
              }}
              className={`min-w-[34px] h-9 px-2 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                selectedLetter === letter
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'text-white/65 hover:text-white hover:bg-white/[0.08]'
              }`}
            >
              {letter}
            </button>
          ))}
        </div>

        <AtoZCatalogList
          works={visibleAtoZ}
          totalCount={filteredAtoZ.length}
          viewMode={viewMode}
          favoriteIds={favoriteIds}
          onToggleFavorite={onToggleFavorite}
          onSelectWork={onSelectWork}
          onLoadMore={() => setRenderLimit(prev => prev + 80)}
        />
      </section>
    );
  }

  // Default View: Découvrir — Sleek Cinema Editorial Layout
  const heroIsFav = featuredAnime ? favoriteIds.has(featuredAnime.id) : false;
  const heroMeta = featuredAnime ? buildWorkMetaLine(featuredAnime) : '';

  return (
    <div className="space-y-8 sm:space-y-10 pb-24">
      {renderTopControls()}

      {/* Hero Spotlight */}
      {featuredAnime && (
        <section className="relative rounded-[24px] overflow-hidden bg-gradient-to-br from-[#2B2638] via-[#1B1726] to-[#0D0B12] border border-white/[0.08] h-[270px] sm:h-[340px] md:h-[400px] shadow-2xl group">
          {(featuredAnime.backdrop_url || featuredAnime.poster_url) && !heroImgError && (
            <img
              src={featuredAnime.backdrop_url || featuredAnime.poster_url}
              alt={featuredAnime.titre_serie}
              referrerPolicy="no-referrer"
              onError={() => setHeroImgError(true)}
              className="absolute inset-0 w-full h-full object-cover object-center transition-transform duration-700 group-hover:scale-[1.02]"
            />
          )}

          <div
            aria-hidden="true"
            className="absolute inset-0 bg-gradient-to-t from-black/95 via-black/48 to-black/15"
          />
          <div
            aria-hidden="true"
            className="absolute inset-0 bg-gradient-to-r from-black/80 via-black/25 to-transparent"
          />

          <div className="relative z-10 h-full flex flex-col justify-end p-5 sm:p-8 md:p-10 max-w-2xl">
            <p className="text-xs font-medium text-[#FB7185] mb-1.5 tracking-wide">
              À la une
            </p>
            <h1 className="font-display text-2xl sm:text-4xl md:text-5xl font-extrabold text-white tracking-tight leading-[1.08] text-balance drop-shadow-md">
              {featuredAnime.titre_serie}
            </h1>
            {heroMeta && (
              <p className="mt-2 text-xs sm:text-sm text-white/75 tabular-nums">
                {heroMeta}
              </p>
            )}

            <div className="mt-5 flex items-center gap-2.5">
              <button
                type="button"
                onClick={() => onSelectWork(featuredAnime)}
                className="min-h-[44px] px-6 rounded-xl bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-sm font-semibold inline-flex items-center gap-2 shadow-lg transition-colors cursor-pointer"
              >
                <Play className="w-4 h-4 fill-current" />
                <span>Regarder</span>
              </button>

              <button
                type="button"
                onClick={() => onToggleFavorite(featuredAnime)}
                aria-label={
                  heroIsFav
                    ? `Retirer ${featuredAnime.titre_serie} des favoris`
                    : `Ajouter ${featuredAnime.titre_serie} aux favoris`
                }
                title={heroIsFav ? 'Retirer des favoris' : 'Ajouter aux favoris'}
                className="w-11 h-11 rounded-xl bg-white/12 hover:bg-white/22 border border-white/15 flex items-center justify-center transition-colors cursor-pointer backdrop-blur-sm"
              >
                <Heart
                  className={`w-[18px] h-[18px] ${
                    heroIsFav ? 'fill-[#E11D48] text-[#E11D48]' : 'text-white'
                  }`}
                />
              </button>
            </div>
          </div>
        </section>
      )}

      {/* Reprendre la lecture */}
      {resumeItems.length > 0 && (
        <section className="space-y-3.5">
          <div className="flex items-baseline justify-between gap-3">
            <h2 className="font-display text-lg sm:text-xl font-bold text-white">
              Reprendre la lecture
            </h2>
            <span className="text-xs text-white/50 tabular-nums">
              {resumeItems.length} en cours
            </span>
          </div>

          <div className="flex gap-3.5 overflow-x-auto pb-1 no-scrollbar">
            {resumeItems.map(item => (
              <div key={item.work.id} className="w-[188px] sm:w-[228px] shrink-0">
                <OverlaidAnimeCard
                  work={item.work}
                  isFavorite={favoriteIds.has(item.work.id)}
                  onToggleFavorite={onToggleFavorite}
                  onClick={() => onResumeItem(item)}
                  subtitle={`S${item.seasonNumber} · Ép. ${item.episodeNumber}`}
                  progressPercent={item.percent}
                  className="h-[118px] sm:h-[138px] w-full"
                />
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Populaire */}
      {popularWorks.length > 0 && (
        <section className="space-y-3.5">
          <div className="flex items-center justify-between gap-3">
            <h2 className="font-display text-lg sm:text-xl font-bold text-white">
              Populaire
            </h2>
            <button
              type="button"
              onClick={() => onChangeFilter('popular')}
              className="inline-flex items-center gap-0.5 text-xs font-medium text-white/65 hover:text-white cursor-pointer transition-colors"
            >
              <span>Tout voir</span>
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>

          <div className="grid grid-flow-col grid-rows-2 auto-cols-[164px] sm:auto-cols-[196px] md:grid-flow-row md:grid-rows-none md:grid-cols-4 lg:grid-cols-5 gap-3.5 sm:gap-4 overflow-x-auto md:overflow-visible pb-1 no-scrollbar">
            {popularWorks.slice(0, 10).map(work => (
              <OverlaidAnimeCard
                key={work.id}
                work={work}
                isFavorite={favoriteIds.has(work.id)}
                onToggleFavorite={onToggleFavorite}
                onClick={() => onSelectWork(work)}
                className="h-[132px] sm:h-[154px] w-full"
              />
            ))}
          </div>
        </section>
      )}

      {/* Nouveautés */}
      {newestWorks.length > 0 && (
        <section className="space-y-3.5">
          <div className="flex items-center justify-between gap-3">
            <h2 className="font-display text-lg sm:text-xl font-bold text-white">
              Nouveautés
            </h2>
            <button
              type="button"
              onClick={() => onChangeFilter('newest')}
              className="inline-flex items-center gap-0.5 text-xs font-medium text-white/65 hover:text-white cursor-pointer transition-colors"
            >
              <span>Tout voir</span>
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>

          <div className="flex gap-3.5 overflow-x-auto md:grid md:grid-cols-4 lg:grid-cols-5 md:gap-4 md:overflow-visible pb-1 no-scrollbar">
            {newestWorks.slice(0, 10).map(work => (
              <div key={work.id} className="w-[164px] sm:w-[196px] md:w-auto shrink-0">
                <OverlaidAnimeCard
                  work={work}
                  isFavorite={favoriteIds.has(work.id)}
                  onToggleFavorite={onToggleFavorite}
                  onClick={() => onSelectWork(work)}
                  className="h-[132px] sm:h-[154px] w-full"
                />
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Minimal footer callout to full Catalogue A–Z */}
      <div className="border-t border-white/[0.08] pt-6 flex flex-wrap items-center justify-between gap-4">
        <div>
          <h3 className="font-display text-base sm:text-lg font-bold text-white">
            Explorer tout le catalogue
          </h3>
          <p className="text-xs text-white/55 tabular-nums mt-0.5">
            {works.length.toLocaleString('fr-FR')} animés classés de A à Z
          </p>
        </div>
        <button
          type="button"
          onClick={() => onChangeFilter('catalog')}
          className="min-h-[40px] px-5 rounded-xl bg-[var(--as-surface)] hover:bg-[var(--as-accent)] border border-white/[0.1] text-white text-xs font-semibold inline-flex items-center gap-1.5 transition-colors cursor-pointer"
        >
          <span>Ouvrir A–Z</span>
          <ChevronRight className="w-4 h-4" />
        </button>
      </div>
    </div>
  );
};

const AtoZCatalogList: React.FC<{
  works: GroupedWork[];
  totalCount: number;
  viewMode: 'grid' | 'list';
  favoriteIds: Set<string>;
  onToggleFavorite: (work: GroupedWork) => void;
  onSelectWork: (work: GroupedWork) => void;
  onLoadMore: () => void;
  loadMoreLabel?: string;
}> = ({
  works,
  totalCount,
  viewMode,
  favoriteIds,
  onToggleFavorite,
  onSelectWork,
  onLoadMore,
  loadMoreLabel
}) => {
  const [cachedPosters, setCachedPosters] = useState<Record<string, CachedAnimePosterEntry>>({});
  const fetchedIdsRef = useRef<Set<string>>(new Set());

  useEffect(() => {
    const missing = works
      .slice(0, 12)
      .filter(w => !w.poster_url && !fetchedIdsRef.current.has(w.id));
    if (missing.length === 0) return;

    let cancelled = false;
    const timer = window.setTimeout(() => {
      missing.forEach(w => fetchedIdsRef.current.add(w.id));
      void (async () => {
        const results = await Promise.all(
          missing.map(async w => {
            const entry = await fetchAnimePosterFromFirestore(w.id);
            return entry ? ([w.id, entry] as const) : null;
          })
        );
        if (cancelled) return;
        const updates: Record<string, CachedAnimePosterEntry> = {};
        for (const pair of results) {
          if (pair) updates[pair[0]] = pair[1];
        }
        if (Object.keys(updates).length > 0) {
          setCachedPosters(prev => ({ ...prev, ...updates }));
        }
      })();
    }, 350);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [works]);

  if (works.length === 0) {
    return (
      <div className="text-center py-14 bg-[var(--as-surface)]/75 rounded-2xl border border-white/[0.08]">
        <p className="font-display font-semibold text-white">Aucun animé trouvé</p>
        <p className="text-white/55 text-xs mt-1">Essayez un autre mot-clé ou une autre lettre.</p>
      </div>
    );
  }

  return (
    <div>
      {viewMode === 'list' ? (
        <div
          data-testid="catalog-list"
          className="divide-y divide-white/[0.07] bg-[var(--as-surface)]/70 border border-white/[0.08] rounded-2xl overflow-hidden"
        >
          {works.map(work => {
            const initial = work.titre_serie.trim().charAt(0).toUpperCase() || 'A';
            const cachedMeta = cachedPosters[work.id];
            const posterUrl = work.poster_url || cachedMeta?.posterUrl || '';
            const displayYear =
              cachedMeta?.releaseYear && cachedMeta.releaseYear > 1900
                ? cachedMeta.releaseYear
                : work.release_year;
            const cachedEpCount = work.episodesCached ? work.episodes.length : 0;
            const isFav = favoriteIds.has(work.id);
            const meta = [
              displayYear > 1900 ? String(displayYear) : null,
              work.seasons.length > 0
                ? `${work.seasons.length} ${work.seasons.length > 1 ? 'saisons' : 'saison'}`
                : null,
              cachedEpCount > 0 ? `${cachedEpCount} ép.` : null,
              work.availableLanguages.length > 0
                ? work.availableLanguages.slice(0, 3).join(' · ')
                : null
            ]
              .filter(Boolean)
              .join(' · ');

            return (
              <div
                key={work.id}
                className="min-h-[64px] px-4 py-2.5 flex items-center justify-between gap-3 hover:bg-white/[0.04] transition-colors"
              >
                <button
                  type="button"
                  onClick={() => onSelectWork(work)}
                  aria-label={`Ouvrir ${work.titre_serie}`}
                  className="flex items-center gap-3.5 min-w-0 flex-1 text-left cursor-pointer"
                >
                  {posterUrl ? (
                    <img
                      src={posterUrl}
                      alt={work.titre_serie}
                      loading="lazy"
                      className="w-10 h-14 rounded-lg object-cover bg-[var(--as-surface-muted)] shrink-0"
                    />
                  ) : (
                    <span className="w-10 h-14 rounded-lg bg-[var(--as-surface-muted)] font-display font-bold text-sm text-[var(--as-gold)] flex items-center justify-center shrink-0">
                      {initial}
                    </span>
                  )}
                  <div className="min-w-0 flex-1">
                    <h4 className="font-display font-semibold text-sm md:text-[15px] text-white truncate">
                      {work.titre_serie}
                    </h4>
                    {meta && (
                      <p className="text-xs text-white/55 truncate tabular-nums mt-0.5">{meta}</p>
                    )}
                  </div>
                </button>

                <div className="flex items-center gap-0.5 shrink-0">
                  <button
                    type="button"
                    onClick={() => onToggleFavorite(work)}
                    aria-label={
                      isFav
                        ? `Retirer ${work.titre_serie} des favoris`
                        : `Ajouter ${work.titre_serie} aux favoris`
                    }
                    className="w-9 h-9 rounded-full hover:bg-white/10 flex items-center justify-center cursor-pointer"
                  >
                    <Heart
                      className={`w-4 h-4 ${
                        isFav ? 'fill-[#E11D48] text-[#E11D48]' : 'text-white/50 hover:text-white'
                      }`}
                    />
                  </button>
                  <button
                    type="button"
                    onClick={() => onSelectWork(work)}
                    aria-label={`Voir ${work.titre_serie}`}
                    className="w-8 h-8 rounded-full flex items-center justify-center text-white/45 hover:text-white cursor-pointer"
                  >
                    <ChevronRight className="w-4 h-4" />
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      ) : (
        <div
          data-testid="catalog-grid"
          className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5 sm:gap-4"
        >
          {works.map(work => (
            <OverlaidAnimeCard
              key={work.id}
              work={work}
              isFavorite={favoriteIds.has(work.id)}
              onToggleFavorite={onToggleFavorite}
              onClick={() => onSelectWork(work)}
            />
          ))}
        </div>
      )}

      {totalCount > works.length && (
        <div className="mt-6 flex justify-center">
          <button
            type="button"
            onClick={onLoadMore}
            className="px-6 py-2.5 rounded-xl bg-[var(--as-surface)] hover:bg-[var(--as-accent)] border border-white/[0.1] text-xs font-semibold text-white cursor-pointer transition-colors"
          >
            {loadMoreLabel ||
              `Afficher plus (${(totalCount - works.length).toLocaleString('fr-FR')} restants)`}
          </button>
        </div>
      )}
    </div>
  );
};
