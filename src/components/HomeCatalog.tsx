import React, { useEffect, useMemo, useRef, useState } from 'react';
import { GroupedWork } from '../types';
import { smartSearchWorks } from '../utils/catalogLogic';
import { ResumeWorkItem } from '../utils/resumeHelper';
import { CachedAnimePosterEntry, fetchAnimePosterFromFirestore } from '../services/communityService';
import { AnimeFilterSection } from './Navbar';
import {
  AlertCircle,
  ChevronRight,
  Flame,
  Heart,
  LayoutGrid,
  List,
  Loader2,
  Play,
  RefreshCw,
  Search,
  Sparkles,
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
  className = 'h-[126px] sm:h-[146px] w-full'
}) => {
  const [imgError, setImgError] = useState(false);
  const imgUrl = !imgError ? work.backdrop_url || work.poster_url : '';
  const monogram = work.titre_serie.trim().slice(0, 2).toUpperCase() || 'AN';

  return (
    <div
      className={`group relative rounded-[30px] overflow-hidden bg-gradient-to-br from-[#8988A3] via-[#514E6E] to-[#1D1623] border border-white/10 shadow-md transition-transform duration-200 hover:scale-[1.02] ${className}`}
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
            className="absolute inset-0 flex items-start justify-center pt-4 opacity-25"
          >
            <span className="font-display text-3xl font-black text-white tracking-wider">
              {monogram}
            </span>
          </div>
        )}

        <div
          aria-hidden="true"
          className="absolute inset-0 bg-gradient-to-t from-black/95 via-black/45 to-black/10"
        />

        <div className="relative z-10 h-full flex flex-col justify-end items-center text-center px-3.5 pb-3.5 pt-8">
          <h4 className="font-display font-extrabold text-sm sm:text-base text-white leading-tight line-clamp-2 drop-shadow">
            {work.titre_serie}
          </h4>
          {subtitle && (
            <p className="mt-0.5 text-[11px] font-semibold text-white/80 tabular-nums truncate max-w-full">
              {subtitle}
            </p>
          )}
        </div>

        {typeof progressPercent === 'number' && (
          <div className="absolute inset-x-4 bottom-1.5 h-1 rounded-full bg-white/25 overflow-hidden z-20">
            <div
              className="h-full bg-[var(--as-gold)] rounded-full"
              style={{ width: `${Math.max(4, Math.min(100, progressPercent))}%` }}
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
        className="absolute top-2 right-2 z-20 w-9 h-9 rounded-full bg-black/45 hover:bg-black/70 flex items-center justify-center transition-colors cursor-pointer"
      >
        <Heart
          className={`w-4 h-4 ${
            isFavorite ? 'fill-[#DC2626] text-[#DC2626]' : 'text-white/85'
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

  const filterPills: Array<{ id: AnimeFilterSection; label: string; count?: number }> = [
    { id: 'discover', label: 'Découvrir' },
    { id: 'popular', label: 'Populaire' },
    { id: 'newest', label: 'Nouveautés' },
    {
      id: 'favorites',
      label: favoriteWorks.length > 0 ? `Favoris (${favoriteWorks.length})` : 'Favoris'
    },
    { id: 'catalog', label: 'Catalogue A–Z' }
  ];

  const renderTopControls = () => (
    <div className="space-y-3.5">
      {/* Right-aligned rounded Search Pill matching mockup */}
      <div className="flex justify-end">
        <div className="relative w-[64%] sm:w-80">
          <Search
            className="absolute left-3.5 top-1/2 -translate-y-1/2 w-5 h-5 text-[var(--as-text)] opacity-75 pointer-events-none"
            strokeWidth={2.2}
          />
          <input
            type="search"
            aria-label="Rechercher un animé"
            placeholder="Rechercher…"
            value={searchQuery}
            onChange={e => onSearchQueryChange(e.target.value)}
            className="w-full h-11 bg-[var(--as-search-bg)] border-2 border-[var(--as-search-border)] rounded-full pl-11 pr-9 text-sm font-medium text-[var(--as-text)] placeholder:text-[var(--as-text)]/60 focus:outline-none focus:border-[var(--as-gold)] transition-colors"
          />
          {searchQuery.trim() && (
            <button
              type="button"
              onClick={() => onSearchQueryChange('')}
              aria-label="Effacer la recherche"
              className="absolute right-2.5 top-1/2 -translate-y-1/2 w-7 h-7 rounded-full bg-black/30 text-white hover:bg-black/50 flex items-center justify-center cursor-pointer"
            >
              <X className="w-3.5 h-3.5" />
            </button>
          )}
        </div>
      </div>

      {/* Filter Pills Bar */}
      <div className="flex items-center gap-1.5 sm:gap-2 overflow-x-auto pb-1 no-scrollbar max-w-full">
        {filterPills.map(pill => {
          const isActive = !searchQuery.trim() && activeFilter === pill.id;
          return (
            <button
              key={pill.id}
              type="button"
              onClick={() => {
                if (searchQuery.trim()) onSearchQueryChange('');
                onChangeFilter(pill.id);
              }}
              className={`min-h-[40px] px-3 sm:px-5 py-2 rounded-full text-xs sm:text-sm font-medium transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                isActive
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)] font-semibold shadow-sm'
                  : 'bg-[var(--as-pill)] text-[var(--as-surface-text)]/95 hover:bg-[var(--as-pill-hover)]'
              }`}
            >
              {pill.label}
            </button>
          );
        })}
      </div>
    </div>
  );

  if (isLoading && works.length === 0) {
    return (
      <div className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="py-24 flex flex-col items-center justify-center gap-3 text-center">
          <Loader2 className="w-10 h-10 text-[var(--as-gold)] animate-spin" />
          <p className="font-display text-[var(--as-text)] font-semibold text-base">
            {syncStatusText || 'Chargement du catalogue animés…'}
          </p>
          <p className="text-[var(--as-text)]/75 text-xs max-w-sm">
            Préparation des titres pour un accès rapide et fluide.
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
          <div className="max-w-md w-full bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-[28px] p-8 text-center space-y-5 shadow-xl">
            <div className="w-12 h-12 rounded-2xl bg-[var(--as-accent)] text-[var(--as-gold)] flex items-center justify-center mx-auto">
              <AlertCircle className="w-6 h-6" />
            </div>
            <div className="space-y-2">
              <h2 className="font-display text-xl font-bold text-[var(--as-surface-text)]">
                Catalogue momentanément indisponible
              </h2>
              <p className="text-sm text-[var(--as-surface-text)]/80">{error}</p>
            </div>
            <button
              type="button"
              onClick={onRetry}
              className="px-5 py-2.5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-sm font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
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
          <div className="max-w-md w-full bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/15 rounded-[28px] p-8 text-center space-y-4">
            <div className="w-12 h-12 rounded-2xl bg-[var(--as-surface-muted)] text-[var(--as-gold)] flex items-center justify-center mx-auto">
              <Tv className="w-6 h-6" />
            </div>
            <div className="space-y-1.5">
              <h2 className="font-display text-xl font-bold text-[var(--as-surface-text)]">Aucun animé disponible</h2>
              <p className="text-sm text-[var(--as-surface-text)]/80">
                Vérifiez votre connexion internet et actualisez le catalogue.
              </p>
            </div>
            <button
              type="button"
              onClick={onRetry}
              className="px-5 py-2.5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-sm font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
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
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="font-display text-xl font-bold text-white">
              Résultats pour « {searchQuery.trim()} »
            </h2>
            <p className="text-xs text-white/80 tabular-nums mt-0.5">
              {isActivelySearching
                ? 'Recherche en cours…'
                : isLoading
                ? `${filteredAtoZ.length} ${filteredAtoZ.length > 1 ? 'animés trouvés' : 'animé trouvé'} · recherche…`
                : `${filteredAtoZ.length} ${filteredAtoZ.length > 1 ? 'animés trouvés' : 'animé trouvé'}`}
            </p>
          </div>
        </div>
        {isActivelySearching ? (
          <div className="py-16 bg-[var(--as-surface)] text-[var(--as-surface-text)] rounded-[28px] border border-white/10 flex flex-col items-center justify-center gap-3 text-center">
            <Loader2 className="w-7 h-7 text-[var(--as-gold)] animate-spin" />
            <p className="font-display font-semibold text-sm">Recherche dans le catalogue…</p>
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
      <section className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="flex items-center gap-2">
          <Flame className="w-5 h-5 fill-white text-white" />
          <h2 className="font-display text-xl sm:text-2xl font-extrabold text-white">
            Populaire
          </h2>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5">
          {popularWorks.map(work => (
            <OverlaidAnimeCard
              key={work.id}
              work={work}
              isFavorite={favoriteIds.has(work.id)}
              onToggleFavorite={onToggleFavorite}
              onClick={() => onSelectWork(work)}
              className="h-[145px] sm:h-[170px] w-full"
            />
          ))}
        </div>
      </section>
    );
  }

  // Nouveautés Tab
  if (activeFilter === 'newest') {
    return (
      <section className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="flex items-center gap-2">
          <Sparkles className="w-5 h-5 text-[var(--as-gold)]" />
          <h2 className="font-display text-xl sm:text-2xl font-extrabold text-[var(--as-text)]">
            Nouveautés
          </h2>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5">
          {newestWorks.map(work => (
            <OverlaidAnimeCard
              key={work.id}
              work={work}
              isFavorite={favoriteIds.has(work.id)}
              onToggleFavorite={onToggleFavorite}
              onClick={() => onSelectWork(work)}
              className="h-[145px] sm:h-[170px] w-full"
            />
          ))}
        </div>
      </section>
    );
  }

  // Favoris Tab
  if (activeFilter === 'favorites') {
    return (
      <section className="space-y-6 pb-24">
        {renderTopControls()}
        <div className="flex items-center gap-2">
          <Heart className="w-5 h-5 fill-[#DC2626] text-[#DC2626]" />
          <h2 className="font-display text-xl sm:text-2xl font-extrabold text-[var(--as-text)]">
            Mes Favoris
          </h2>
        </div>

        {favoriteWorks.length === 0 ? (
          <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-12 text-center space-y-3 shadow-lg">
            <Heart className="w-10 h-10 text-[#DC2626] mx-auto" />
            <p className="font-display font-bold text-lg text-[var(--as-surface-text)]">
              Aucun favori enregistré
            </p>
            <p className="text-sm text-[var(--as-surface-text)]/80 max-w-md mx-auto">
              Appuyez sur le cœur d’un animé pour le retrouver instantanément ici.
            </p>
            <button
              type="button"
              onClick={() => onChangeFilter('discover')}
              className="mt-2 px-5 py-2.5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold cursor-pointer"
            >
              Découvrir le catalogue
            </button>
          </div>
        ) : (
          <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5">
            {favoriteWorks.map(work => (
              <OverlaidAnimeCard
                key={work.id}
                work={work}
                isFavorite={true}
                onToggleFavorite={onToggleFavorite}
                onClick={() => onSelectWork(work)}
                className="h-[145px] sm:h-[170px] w-full"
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
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="font-display text-xl sm:text-2xl font-extrabold text-white">
              Catalogue A–Z
            </h2>
            <p className="text-xs text-white/80 tabular-nums mt-0.5">
              {filteredAtoZ.length.toLocaleString('fr-FR')} animés disponibles
            </p>
          </div>

          <div className="inline-flex items-center bg-[var(--as-surface)] border border-white/10 rounded-full p-1">
            <button
              type="button"
              onClick={() => onViewModeChange('list')}
              className={`inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-full text-xs font-semibold transition-colors cursor-pointer ${
                viewMode === 'list' ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]' : 'text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <List className="w-3.5 h-3.5" />
              <span>Liste</span>
            </button>
            <button
              type="button"
              onClick={() => onViewModeChange('grid')}
              className={`inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-full text-xs font-semibold transition-colors cursor-pointer ${
                viewMode === 'grid' ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]' : 'text-[var(--as-surface-text)]/80 hover:text-[var(--as-surface-text)]'
              }`}
            >
              <LayoutGrid className="w-3.5 h-3.5" />
              <span>Grille</span>
            </button>
          </div>
        </div>

        {/* Alphabet bar */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1 no-scrollbar">
          {ALPHABET.map(letter => (
            <button
              key={letter}
              type="button"
              onClick={() => {
                setSelectedLetter(letter);
                setRenderLimit(INITIAL_RENDER_LIMIT);
              }}
              className={`min-w-[36px] h-9 px-2.5 rounded-full text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                selectedLetter === letter
                  ? 'bg-[var(--as-accent)] text-[var(--as-accent-text)]'
                  : 'bg-[var(--as-pill)] text-[var(--as-surface-text)]/85 hover:bg-[var(--as-pill-hover)]'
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

  // Default View: Découvrir (exact layout matching user's mockup!)
  const heroIsFav = featuredAnime ? favoriteIds.has(featuredAnime.id) : false;

  return (
    <div className="space-y-6 pb-24">
      {renderTopControls()}

      {/* Main Hero Spotlight Card */}
      {featuredAnime && (
        <div className="relative rounded-[30px] overflow-hidden bg-gradient-to-br from-[#B5B4C7] via-[#676484] to-[#1A1420] border border-white/10 h-[250px] sm:h-[310px] md:h-[360px] shadow-xl">
          <button
            type="button"
            onClick={() => onSelectWork(featuredAnime)}
            className="w-full h-full text-left cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--as-gold)] block relative"
            aria-label={`Ouvrir ${featuredAnime.titre_serie}`}
          >
            {(featuredAnime.backdrop_url || featuredAnime.poster_url) && !heroImgError && (
              <img
                src={featuredAnime.backdrop_url || featuredAnime.poster_url}
                alt={featuredAnime.titre_serie}
                referrerPolicy="no-referrer"
                onError={() => setHeroImgError(true)}
                className="absolute inset-0 w-full h-full object-cover object-center"
              />
            )}

            <div
              aria-hidden="true"
              className="absolute inset-0 bg-gradient-to-t from-black/95 via-black/45 to-transparent"
            />

            <div className="relative z-10 h-full flex flex-col justify-end p-6 sm:p-8 md:p-10 max-w-2xl">
              <h2 className="font-display text-3xl sm:text-4xl md:text-5xl font-extrabold text-white tracking-tight leading-tight text-balance drop-shadow-md">
                {featuredAnime.titre_serie}
              </h2>
            </div>
          </button>

          <button
            type="button"
            onClick={e => {
              e.stopPropagation();
              onToggleFavorite(featuredAnime);
            }}
            aria-label={
              heroIsFav
                ? `Retirer ${featuredAnime.titre_serie} des favoris`
                : `Ajouter ${featuredAnime.titre_serie} aux favoris`
            }
            className="absolute top-4 right-4 z-20 w-11 h-11 rounded-full bg-black/45 hover:bg-black/70 flex items-center justify-center transition-colors cursor-pointer"
          >
            <Heart
              className={`w-5 h-5 ${
                heroIsFav ? 'fill-[#DC2626] text-[#DC2626]' : 'text-white'
              }`}
            />
          </button>
        </div>
      )}

      {/* ▶ Reprendre la lecture */}
      <section className="space-y-3">
        <div className="flex items-center gap-2.5">
          <Play className="w-5 h-5 fill-white text-white shrink-0" />
          <h3 className="font-display text-lg sm:text-xl font-extrabold text-white">
            Reprendre la lecture
          </h3>
        </div>

        {resumeItems.length > 0 ? (
          <div className="flex gap-3.5 overflow-x-auto pb-2 no-scrollbar">
            {resumeItems.map(item => (
              <div key={item.work.id} className="w-[172px] sm:w-[215px] shrink-0">
                <OverlaidAnimeCard
                  work={item.work}
                  isFavorite={favoriteIds.has(item.work.id)}
                  onToggleFavorite={onToggleFavorite}
                  onClick={() => onResumeItem(item)}
                  subtitle={`S${item.seasonNumber} · Ép. ${item.episodeNumber}`}
                  progressPercent={item.percent}
                  className="h-[112px] sm:h-[136px] w-full"
                />
              </div>
            ))}
          </div>
        ) : (
          <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[26px] px-5 py-4 text-xs sm:text-sm flex items-center justify-between gap-3">
            <span>
              Votre historique de lecture apparaîtra ici dès votre premier épisode lancé.
            </span>
            {featuredAnime && (
              <button
                type="button"
                onClick={() => onSelectWork(featuredAnime)}
                className="px-4 py-2 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold shrink-0 cursor-pointer"
              >
                Commencer
              </button>
            )}
          </div>
        )}
      </section>

      {/* 🔥 Populaire (2 rows horizontal scroll on mobile just like mockup, full grid on desktop) */}
      {popularWorks.length > 0 && (
        <section className="space-y-3">
          <div className="flex items-center justify-between gap-3">
            <div className="flex items-center gap-2">
              <Flame className="w-5 h-5 fill-current text-[var(--as-text)] shrink-0" />
              <h3 className="font-display text-lg sm:text-xl font-extrabold text-[var(--as-text)]">
                Populaire
              </h3>
            </div>
            <button
              type="button"
              onClick={() => onChangeFilter('popular')}
              className="inline-flex items-center gap-1 text-xs font-semibold text-[var(--as-text)]/80 hover:text-[var(--as-gold)] cursor-pointer"
            >
              <span>Tout voir</span>
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>

          <div className="grid grid-flow-col grid-rows-2 auto-cols-[164px] sm:auto-cols-[192px] md:grid-flow-row md:grid-rows-none md:grid-cols-4 lg:grid-cols-5 gap-3.5 overflow-x-auto md:overflow-visible pb-2 no-scrollbar">
            {popularWorks.slice(0, 10).map(work => (
              <OverlaidAnimeCard
                key={work.id}
                work={work}
                isFavorite={favoriteIds.has(work.id)}
                onToggleFavorite={onToggleFavorite}
                onClick={() => onSelectWork(work)}
                className="h-[124px] sm:h-[146px] w-full"
              />
            ))}
          </div>
        </section>
      )}

      {/* Nouveautés */}
      {newestWorks.length > 0 && (
        <section className="space-y-3">
          <div className="flex items-center justify-between gap-3">
            <div className="flex items-center gap-2">
              <Sparkles className="w-5 h-5 text-[var(--as-gold)] shrink-0" />
              <h3 className="font-display text-lg sm:text-xl font-extrabold text-[var(--as-text)]">
                Nouveautés
              </h3>
            </div>
            <button
              type="button"
              onClick={() => onChangeFilter('newest')}
              className="inline-flex items-center gap-1 text-xs font-semibold text-[var(--as-text)]/80 hover:text-[var(--as-gold)] cursor-pointer"
            >
              <span>Tout voir</span>
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>

          <div className="flex gap-3.5 overflow-x-auto md:grid md:grid-cols-4 lg:grid-cols-5 md:overflow-visible pb-2 no-scrollbar">
            {newestWorks.slice(0, 10).map(work => (
              <div key={work.id} className="w-[164px] sm:w-[192px] md:w-auto shrink-0">
                <OverlaidAnimeCard
                  work={work}
                  isFavorite={favoriteIds.has(work.id)}
                  onToggleFavorite={onToggleFavorite}
                  onClick={() => onSelectWork(work)}
                  className="h-[124px] sm:h-[146px] w-full"
                />
              </div>
            ))}
          </div>
        </section>
      )}

      {/* Quick jump to full Catalogue A–Z */}
      <div className="bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] p-5 flex flex-wrap items-center justify-between gap-4 shadow-md">
        <div>
          <h3 className="font-display text-base sm:text-lg font-extrabold text-[var(--as-surface-text)]">
            Catalogue complet A–Z
          </h3>
          <p className="text-xs text-[var(--as-surface-text)]/80 tabular-nums mt-0.5">
            {works.length.toLocaleString('fr-FR')} animés classés par ordre alphabétique
          </p>
        </div>
        <button
          type="button"
          onClick={() => onChangeFilter('catalog')}
          className="min-h-[42px] px-5 rounded-full bg-[var(--as-accent)] hover:bg-[var(--as-accent-hover)] text-[var(--as-accent-text)] text-xs font-semibold inline-flex items-center gap-1.5 cursor-pointer"
        >
          <span>Explorer tout</span>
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
      .slice(0, 24)
      .filter(w => !w.poster_url && !fetchedIdsRef.current.has(w.id));
    if (missing.length === 0) return;

    let cancelled = false;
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

    return () => {
      cancelled = true;
    };
  }, [works]);

  if (works.length === 0) {
    return (
      <div className="text-center py-14 bg-[var(--as-surface)] text-[var(--as-surface-text)] rounded-[28px] border border-white/10">
        <p className="font-display font-semibold">Aucun animé trouvé</p>
        <p className="opacity-75 text-xs mt-1">Essayez un autre mot-clé ou une autre lettre.</p>
      </div>
    );
  }

  return (
    <div>
      {viewMode === 'list' ? (
        <div
          data-testid="catalog-list"
          className="divide-y divide-white/10 bg-[var(--as-surface)] text-[var(--as-surface-text)] border border-white/10 rounded-[28px] overflow-hidden shadow-lg"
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
                className="min-h-[64px] px-4 py-3 flex items-center justify-between gap-3 hover:bg-white/[0.04] transition-colors"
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
                      className="w-11 h-[60px] rounded-xl object-cover bg-[var(--as-surface-muted)] border border-white/10 shrink-0"
                    />
                  ) : (
                    <span className="w-11 h-[60px] rounded-xl bg-[var(--as-surface-muted)] border border-white/10 font-display font-bold text-sm text-[var(--as-gold)] flex items-center justify-center shrink-0">
                      {initial}
                    </span>
                  )}
                  <div className="min-w-0 flex-1">
                    <h4 className="font-display font-semibold text-sm md:text-base text-[var(--as-surface-text)] truncate">
                      {work.titre_serie}
                    </h4>
                    {meta && (
                      <p className="text-xs text-[var(--as-surface-text)]/70 truncate tabular-nums mt-0.5">{meta}</p>
                    )}
                  </div>
                </button>

                <div className="flex items-center gap-1 shrink-0">
                  <button
                    type="button"
                    onClick={() => onToggleFavorite(work)}
                    aria-label={
                      isFav
                        ? `Retirer ${work.titre_serie} des favoris`
                        : `Ajouter ${work.titre_serie} aux favoris`
                    }
                    className="w-10 h-10 rounded-full hover:bg-white/10 flex items-center justify-center cursor-pointer"
                  >
                    <Heart
                      className={`w-4 h-4 ${
                        isFav ? 'fill-[#DC2626] text-[#DC2626]' : 'text-[var(--as-surface-text)]/65'
                      }`}
                    />
                  </button>
                  <button
                    type="button"
                    onClick={() => onSelectWork(work)}
                    aria-label={`Voir ${work.titre_serie}`}
                    className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--as-surface-text)]/65 hover:text-[var(--as-surface-text)] cursor-pointer"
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
          className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5"
        >
          {works.map(work => (
            <OverlaidAnimeCard
              key={work.id}
              work={work}
              isFavorite={favoriteIds.has(work.id)}
              onToggleFavorite={onToggleFavorite}
              onClick={() => onSelectWork(work)}
              className="h-[138px] sm:h-[160px] w-full"
            />
          ))}
        </div>
      )}

      {totalCount > works.length && (
        <div className="mt-6 flex justify-center">
          <button
            type="button"
            onClick={onLoadMore}
            className="px-6 py-2.5 rounded-full bg-[var(--as-surface)] hover:bg-[var(--as-pill-hover)] border border-white/15 text-xs font-semibold text-[var(--as-surface-text)] cursor-pointer transition-colors"
          >
            {loadMoreLabel ||
              `Afficher plus (${(totalCount - works.length).toLocaleString('fr-FR')} restants)`}
          </button>
        </div>
      )}
    </div>
  );
};
