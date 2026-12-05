import React, { useState, useMemo } from 'react';
import { ConnectionStatus, GroupedWork, ServiceCheckResult } from '../types';
import { smartSearchWorks } from '../utils/catalogLogic';
import {
  Play,
  Star,
  Calendar,
  Sparkles,
  Tv,
  Clapperboard,
  Flame,
  Database,
  Loader2,
  AlertCircle,
  RefreshCw,
  Film,
  Settings,
  LayoutGrid,
  List
} from 'lucide-react';

interface HomeCatalogProps {
  works: GroupedWork[];
  searchQuery: string;
  onSelectWork: (work: GroupedWork) => void;
  isConfigured: boolean;
  isLoading: boolean;
  isLoadingMore?: boolean;
  hasMore?: boolean;
  onLoadMore?: () => void;
  selectedCategory?: 'all' | 'film' | 'serie' | 'anime';
  onCategoryChange?: (category: 'all' | 'film' | 'serie' | 'anime') => void;
  connectionStatus?: ConnectionStatus;
  error: string | null;
  onOpenConfig: () => void;
  onRetry: () => void;
  viewMode: 'grid' | 'list';
  onViewModeChange: (mode: 'grid' | 'list') => void;
  skipExternalMetadata: boolean;
  onToggleSkipExternalMetadata: () => void;
}

const StatusBadge: React.FC<{
  label: string;
  check: ServiceCheckResult;
  onClick?: () => void;
}> = ({ label, check, onClick }) => {
  const dotClass =
    check.status === 'connected'
      ? 'bg-emerald-400'
      : check.status === 'checking'
      ? 'bg-amber-400 animate-pulse'
      : check.status === 'not_configured'
      ? 'bg-amber-400'
      : 'bg-rose-500';

  const borderClass =
    check.status === 'connected'
      ? 'border-emerald-500/30 bg-emerald-950/30 text-emerald-200'
      : check.status === 'error'
      ? 'border-rose-500/40 bg-rose-950/30 text-rose-200'
      : 'border-zinc-800 bg-zinc-900/90 text-zinc-300';

  return (
    <button
      type="button"
      onClick={onClick}
      className={`inline-flex items-center gap-2 px-3 py-1.5 rounded-xl border text-xs font-medium transition-colors hover:border-zinc-600 ${borderClass}`}
    >
      <span className={`w-2 h-2 rounded-full shrink-0 ${dotClass}`} />
      <span className="font-bold text-white">{label}</span>
      <span className="text-zinc-300 truncate max-w-[200px]">{check.detail}</span>
    </button>
  );
};

const INITIAL_RENDER_LIMIT = 60;

export const HomeCatalog: React.FC<HomeCatalogProps> = ({
  works,
  searchQuery,
  onSelectWork,
  isConfigured,
  isLoading,
  isLoadingMore = false,
  hasMore = false,
  onLoadMore,
  selectedCategory: controlledCategory,
  onCategoryChange,
  connectionStatus,
  error,
  onOpenConfig,
  onRetry,
  viewMode,
  onViewModeChange,
  skipExternalMetadata,
  onToggleSkipExternalMetadata
}) => {
  const [internalCategory, setInternalCategory] = useState<'all' | 'film' | 'serie' | 'anime'>('all');
  const selectedCategory = controlledCategory ?? internalCategory;
  const setSelectedCategory = (cat: 'all' | 'film' | 'serie' | 'anime') => {
    setInternalCategory(cat);
    onCategoryChange?.(cat);
  };
  const [selectedGenre, setSelectedGenre] = useState<string>('all');
  const [renderLimit, setRenderLimit] = useState<number>(INITIAL_RENDER_LIMIT);

  const allGenres = useMemo(
    () => Array.from(new Set(works.flatMap(w => w.genres))),
    [works]
  );

  const filteredWorks = useMemo(() => {
    const searched = smartSearchWorks(works, searchQuery);
    return searched.filter(work => {
      const matchesCat = selectedCategory === 'all' || work.type === selectedCategory;
      const matchesGenre = selectedGenre === 'all' || work.genres.includes(selectedGenre);
      return matchesCat && matchesGenre;
    });
  }, [works, searchQuery, selectedCategory, selectedGenre]);

  const visibleWorks = useMemo(
    () => filteredWorks.slice(0, renderLimit),
    [filteredWorks, renderLimit]
  );

  const featuredWork = works[0];

  if (!isConfigured && works.length === 0) {
    return (
      <div className="py-16 flex items-center justify-center">
        <div className="max-w-lg w-full bg-zinc-900 border border-zinc-800 rounded-3xl p-8 md:p-10 text-center space-y-5 shadow-2xl">
          <div className="w-16 h-16 rounded-2xl bg-red-600/15 border border-red-500/30 text-red-500 flex items-center justify-center mx-auto">
            <Database className="w-8 h-8" />
          </div>
          <div className="space-y-2">
            <h2 className="text-2xl font-black text-white">Connectez votre catalogue</h2>
            <p className="text-sm text-zinc-400 leading-relaxed">
              Renseignez l’URL et la clé publique <code className="text-zinc-200">anon</code> de votre projet Supabase (ou définissez <code className="text-zinc-200">VITE_SUPABASE_URL</code> et <code className="text-zinc-200">VITE_SUPABASE_ANON_KEY</code> dans <code className="text-zinc-200">.env</code>) pour afficher vos films, séries et animés.
            </p>
          </div>
          <button
            type="button"
            onClick={onOpenConfig}
            className="w-full sm:w-auto px-6 py-3 rounded-2xl bg-red-600 hover:bg-red-500 text-white font-bold text-sm shadow-lg shadow-red-600/30 transition-all inline-flex items-center justify-center gap-2"
          >
            <Database className="w-4 h-4" />
            <span>Configurer la connexion</span>
          </button>
        </div>
      </div>
    );
  }

  if (isLoading) {
    return (
      <div className="py-24 flex flex-col items-center justify-center gap-3 text-center">
        <Loader2 className="w-10 h-10 text-red-600 animate-spin" />
        <p className="text-zinc-300 font-semibold text-base">Chargement du catalogue...</p>
      </div>
    );
  }

  if (error) {
    return (
      <div className="py-16 flex items-center justify-center">
        <div className="max-w-lg w-full bg-zinc-900 border border-rose-900/50 rounded-3xl p-8 text-center space-y-5 shadow-xl">
          <div className="w-14 h-14 rounded-2xl bg-rose-950/80 border border-rose-800/60 text-rose-400 flex items-center justify-center mx-auto">
            <AlertCircle className="w-7 h-7" />
          </div>
          <div className="space-y-2">
            <h2 className="text-xl font-bold text-white">Impossible de charger le catalogue</h2>
            <p className="text-sm text-zinc-400">{error}</p>
          </div>
          <div className="flex flex-wrap items-center justify-center gap-3">
            <button
              type="button"
              onClick={onRetry}
              className="px-5 py-2.5 rounded-xl bg-red-600 hover:bg-red-500 text-white text-sm font-bold flex items-center gap-2"
            >
              <RefreshCw className="w-4 h-4" />
              <span>Réessayer</span>
            </button>
            <button
              type="button"
              onClick={onOpenConfig}
              className="px-5 py-2.5 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-zinc-200 text-sm font-semibold"
            >
              Paramètres de connexion
            </button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-8 pb-16">
      {connectionStatus && (
        <div
          data-testid="connection-status-bar"
          className="flex flex-wrap items-center justify-between gap-2 bg-zinc-900/70 border border-zinc-800/80 rounded-2xl px-4 py-2.5"
        >
          <div className="flex flex-wrap items-center gap-2">
            <StatusBadge label="Supabase" check={connectionStatus.supabase} onClick={onOpenConfig} />
            {!skipExternalMetadata && (
              <StatusBadge label="TMDB" check={connectionStatus.tmdb} onClick={onOpenConfig} />
            )}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={onToggleSkipExternalMetadata}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border text-xs font-semibold transition-colors ${
                skipExternalMetadata
                  ? 'border-emerald-500/40 bg-emerald-950/40 text-emerald-300'
                  : 'border-zinc-800 bg-zinc-900 text-zinc-300 hover:text-white'
              }`}
            >
              <span>{skipExternalMetadata ? 'Sans TMDB (léger)' : 'Avec TMDB'}</span>
            </button>
            <div className="inline-flex items-center bg-zinc-950 border border-zinc-800 rounded-xl p-0.5">
              <button
                type="button"
                onClick={() => onViewModeChange('grid')}
                aria-label="Affichage en grille"
                className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-semibold transition-colors ${
                  viewMode === 'grid' ? 'bg-zinc-800 text-white' : 'text-zinc-400 hover:text-white'
                }`}
              >
                <LayoutGrid className="w-3.5 h-3.5" />
                <span>Grille</span>
              </button>
              <button
                type="button"
                onClick={() => onViewModeChange('list')}
                aria-label="Affichage en liste"
                className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-xs font-semibold transition-colors ${
                  viewMode === 'list' ? 'bg-zinc-800 text-white' : 'text-zinc-400 hover:text-white'
                }`}
              >
                <List className="w-3.5 h-3.5" />
                <span>Liste</span>
              </button>
            </div>
            <button
              type="button"
              onClick={onRetry}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-zinc-900 border border-zinc-800 text-xs font-semibold text-zinc-300 hover:text-white hover:border-zinc-700"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Actualiser</span>
            </button>
            <button
              type="button"
              onClick={onOpenConfig}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-zinc-900 border border-zinc-800 text-xs font-semibold text-zinc-300 hover:text-white hover:border-zinc-700"
            >
              <Settings className="w-3.5 h-3.5" />
              <span>Clés</span>
            </button>
          </div>
        </div>
      )}

      {/* Hero Banner (masqué en mode Liste léger) */}
      {viewMode === 'grid' && !searchQuery && featuredWork && (
        <section className="relative rounded-3xl overflow-hidden border border-zinc-800/80 bg-zinc-900 shadow-2xl">
          <div className="absolute inset-0 z-10 bg-gradient-to-t from-zinc-950 via-zinc-950/40 to-transparent" />
          <div className="absolute inset-0 z-10 bg-gradient-to-r from-zinc-950 via-zinc-950/60 to-transparent w-full md:w-3/4" />
          
          {featuredWork.backdrop_url ? (
            <img 
              src={featuredWork.backdrop_url} 
              alt={featuredWork.titre_serie}
              className="w-full h-[380px] md:h-[460px] object-cover object-center"
            />
          ) : (
            <div className="w-full h-[380px] md:h-[460px] bg-gradient-to-br from-zinc-900 via-zinc-950 to-red-950/30 flex items-center justify-end pr-16">
              <Film className="w-40 h-40 text-zinc-800/60" />
            </div>
          )}

          <div className="absolute bottom-0 left-0 z-20 p-6 md:p-10 max-w-2xl space-y-4">
            <div className="flex flex-wrap items-center gap-2">
              <span className="bg-red-600/90 text-white text-xs font-bold px-2.5 py-1 rounded-full flex items-center gap-1 shadow">
                <Flame className="w-3.5 h-3.5 fill-current" /> À l'affiche
              </span>
              <span className="bg-zinc-800/80 backdrop-blur-md text-zinc-300 text-xs font-semibold px-2.5 py-1 rounded-full border border-zinc-700/50">
                {featuredWork.type === 'anime' ? 'Animé' : featuredWork.type === 'serie' ? 'Série' : 'Film'}
              </span>
              {featuredWork.rating > 0 && (
                <span className="flex items-center gap-1 text-amber-400 text-xs font-bold bg-zinc-900/80 px-2.5 py-1 rounded-full border border-zinc-800">
                  <Star className="w-3.5 h-3.5 fill-current" /> {featuredWork.rating}
                </span>
              )}
              {featuredWork.availableLanguages.map(lang => (
                <span key={lang} className="text-[11px] font-bold bg-zinc-900/90 border border-zinc-700 text-zinc-200 px-2 py-0.5 rounded-md">
                  {lang}
                </span>
              ))}
            </div>

            <h2 className="text-3xl md:text-5xl font-black text-white tracking-tight drop-shadow-md">
              {featuredWork.titre_serie}
            </h2>

            {featuredWork.synopsis && (
              <p className="text-zinc-300 text-sm md:text-base line-clamp-2 md:line-clamp-3 leading-relaxed">
                {featuredWork.synopsis}
              </p>
            )}

            <div className="flex flex-wrap items-center gap-3 pt-2">
              <button
                type="button"
                onClick={() => onSelectWork(featuredWork)}
                className="bg-red-600 hover:bg-red-500 text-white px-6 py-3 rounded-2xl font-bold flex items-center gap-2 shadow-lg shadow-red-600/40 transition-all hover:scale-105 active:scale-95"
              >
                <Play className="w-5 h-5 fill-current" />
                <span>Découvrir & Regarder</span>
              </button>

              <div className="flex items-center gap-2">
                {featuredWork.genres.map(g => (
                  <span key={g} className="text-xs bg-zinc-900/90 border border-zinc-800 text-zinc-400 px-3 py-1.5 rounded-xl">
                    {g}
                  </span>
                ))}
              </div>
            </div>
          </div>
        </section>
      )}

      {/* Filter Tabs & Genres */}
      {works.length > 0 && (
        <div className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            
            {/* Category Tabs */}
            <div className="flex items-center gap-1.5 bg-zinc-900/90 p-1.5 rounded-2xl border border-zinc-800/80 shrink-0">
              <button
                type="button"
                onClick={() => setSelectedCategory('all')}
                className={`px-4 py-2 rounded-xl text-sm font-semibold transition-all whitespace-nowrap ${
                  selectedCategory === 'all'
                    ? 'bg-zinc-800 text-white shadow'
                    : 'text-zinc-400 hover:text-white'
                }`}
              >
                Tous
              </button>
              <button
                type="button"
                onClick={() => setSelectedCategory('film')}
                className={`px-4 py-2 rounded-xl text-sm font-semibold transition-all flex items-center gap-1.5 whitespace-nowrap ${
                  selectedCategory === 'film'
                    ? 'bg-zinc-800 text-white shadow'
                    : 'text-zinc-400 hover:text-white'
                }`}
              >
                <Clapperboard className="w-4 h-4 text-red-500" />
                <span>Films</span>
              </button>
              <button
                type="button"
                onClick={() => setSelectedCategory('serie')}
                className={`px-4 py-2 rounded-xl text-sm font-semibold transition-all flex items-center gap-1.5 whitespace-nowrap ${
                  selectedCategory === 'serie'
                    ? 'bg-zinc-800 text-white shadow'
                    : 'text-zinc-400 hover:text-white'
                }`}
              >
                <Tv className="w-4 h-4 text-blue-500" />
                <span>Séries</span>
              </button>
              <button
                type="button"
                onClick={() => setSelectedCategory('anime')}
                className={`px-4 py-2 rounded-xl text-sm font-semibold transition-all flex items-center gap-1.5 whitespace-nowrap ${
                  selectedCategory === 'anime'
                    ? 'bg-zinc-800 text-white shadow'
                    : 'text-zinc-400 hover:text-white'
                }`}
              >
                <Sparkles className="w-4 h-4 text-purple-500" />
                <span>Animés</span>
              </button>
            </div>

            {/* Genre Filter */}
            {allGenres.length > 0 && (
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setSelectedGenre('all')}
                  className={`px-3 py-1.5 rounded-xl text-xs font-medium whitespace-nowrap transition-all ${
                    selectedGenre === 'all'
                      ? 'bg-red-600 text-white'
                      : 'bg-zinc-900 border border-zinc-800 text-zinc-400 hover:text-white'
                  }`}
                >
                  Tous les genres
                </button>
                {allGenres.map(genre => (
                  <button
                    type="button"
                    key={genre}
                    onClick={() => setSelectedGenre(genre)}
                    className={`px-3 py-1.5 rounded-xl text-xs font-medium whitespace-nowrap transition-all ${
                      selectedGenre === genre
                        ? 'bg-red-600 text-white'
                        : 'bg-zinc-900 border border-zinc-800 text-zinc-400 hover:text-white'
                    }`}
                  >
                    {genre}
                  </button>
                ))}
              </div>
            )}

          </div>
        </div>
      )}

      {/* Catalog Grid */}
      <section>
        <div className="flex items-center justify-between mb-6">
          <h3 className="text-xl font-bold text-white flex items-center gap-2">
            <span>{searchQuery ? `Résultats pour « ${searchQuery} »` : 'Catalogue'}</span>
            <span className="text-xs bg-zinc-900 border border-zinc-800 text-zinc-400 px-2.5 py-1 rounded-full font-normal">
              {filteredWorks.length} {filteredWorks.length > 1 ? 'œuvres' : 'œuvre'}
            </span>
          </h3>
        </div>

        {filteredWorks.length === 0 ? (
          <div className="text-center py-20 bg-zinc-900/40 rounded-3xl border border-zinc-800/80">
            <Clapperboard className="w-12 h-12 text-zinc-600 mx-auto mb-3" />
            <p className="text-zinc-300 font-semibold text-lg">
              {works.length === 0 ? 'Aucune œuvre dans votre catalogue' : 'Aucun résultat trouvé'}
            </p>
            <p className="text-zinc-500 text-sm mt-1">
              {works.length === 0
                ? 'Vérifiez que les tables films et lecteurs contiennent des entrées accessibles.'
                : 'Essayez de modifier vos filtres ou votre recherche.'}
            </p>
          </div>
        ) : viewMode === 'list' ? (
          <div data-testid="catalog-list" className="space-y-2">
            {visibleWorks.map(work => (
              <button
                type="button"
                key={work.id}
                onClick={() => onSelectWork(work)}
                aria-label={`Ouvrir ${work.titre_serie}`}
                className="w-full text-left bg-zinc-900/90 hover:bg-zinc-900 border border-zinc-800/80 hover:border-red-500/50 rounded-2xl px-4 py-3 flex items-center justify-between gap-4 transition-colors cursor-pointer"
              >
                <div className="min-w-0 flex-1 space-y-1">
                  <div className="flex items-center gap-2">
                    <span className="bg-red-600/90 text-white text-[10px] font-bold px-2 py-0.5 rounded-md uppercase shrink-0">
                      {work.type === 'anime' ? 'Animé' : work.type === 'serie' ? 'Série' : 'Film'}
                    </span>
                    <h4 className="font-bold text-white text-sm md:text-base truncate">
                      {work.titre_serie}
                    </h4>
                  </div>
                  <div className="flex flex-wrap items-center gap-2 text-xs text-zinc-400">
                    <span>{work.release_year}</span>
                    <span>•</span>
                    <span>
                      {work.type === 'film'
                        ? (work.duration || 'Film')
                        : `${work.seasons.length} ${work.seasons.length > 1 ? 'saisons' : 'saison'} • ${work.episodes.length} ép.`}
                    </span>
                    {work.availableLanguages.slice(0, 4).map(lang => (
                      <span
                        key={lang}
                        className="text-[10px] font-bold bg-zinc-950 border border-zinc-800 text-zinc-300 px-1.5 py-0.5 rounded"
                      >
                        {lang}
                      </span>
                    ))}
                  </div>
                </div>
                <div className="w-9 h-9 rounded-full bg-red-600/15 border border-red-500/30 text-red-400 flex items-center justify-center shrink-0">
                  <Play className="w-4 h-4 fill-current ml-0.5" />
                </div>
              </button>
            ))}
          </div>
        ) : (
          <div data-testid="catalog-grid" className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-6 gap-4 md:gap-6">
            {visibleWorks.map(work => (
              <button
                type="button"
                key={work.id}
                onClick={() => onSelectWork(work)}
                aria-label={`Ouvrir ${work.titre_serie}`}
                className="group relative text-left bg-zinc-900 rounded-2xl overflow-hidden border border-zinc-800/80 shadow-lg hover:border-red-500/50 hover:shadow-2xl hover:shadow-red-600/15 transition-all duration-300 cursor-pointer flex flex-col focus:outline-none focus:ring-2 focus:ring-red-500"
              >
                <div className="relative aspect-[2/3] w-full overflow-hidden bg-zinc-950">
                  {work.poster_url ? (
                    <img
                      src={work.poster_url}
                      alt={work.titre_serie}
                      className="w-full h-full object-cover group-hover:scale-110 transition-transform duration-500"
                      loading="lazy"
                    />
                  ) : (
                    <div className="w-full h-full flex flex-col items-center justify-center bg-gradient-to-br from-zinc-900 to-zinc-950 p-4 text-center">
                      <Film className="w-10 h-10 text-zinc-700 mb-2" />
                      <span className="text-xs font-semibold text-zinc-500 line-clamp-2">{work.titre_serie}</span>
                    </div>
                  )}
                  <div className="absolute inset-0 bg-gradient-to-t from-zinc-950 via-transparent to-transparent opacity-80 group-hover:opacity-60 transition-opacity" />
                  
                  {/* Rating Badge */}
                  {work.rating > 0 && (
                    <div className="absolute top-2.5 right-2.5 bg-zinc-950/80 backdrop-blur-md text-amber-400 text-xs font-bold px-2 py-1 rounded-lg border border-zinc-800 flex items-center gap-1 shadow">
                      <Star className="w-3 h-3 fill-current" />
                      <span>{work.rating}</span>
                    </div>
                  )}

                  {/* Type Badge */}
                  <div className="absolute top-2.5 left-2.5 bg-red-600/90 text-white text-[10px] font-bold px-2 py-0.5 rounded-lg shadow uppercase">
                    {work.type === 'anime' ? 'Animé' : work.type === 'serie' ? 'Série' : 'Film'}
                  </div>

                  {/* Play Overlay */}
                  <div className="absolute inset-0 flex items-center justify-center opacity-0 group-hover:opacity-100 transition-opacity bg-zinc-950/40 backdrop-blur-[2px]">
                    <div className="w-12 h-12 rounded-full bg-red-600 text-white flex items-center justify-center shadow-xl shadow-red-600/50 transform group-hover:scale-110 transition-transform">
                      <Play className="w-5 h-5 fill-current ml-0.5" />
                    </div>
                  </div>
                </div>

                <div className="p-3.5 flex flex-col flex-1 justify-between bg-zinc-900 w-full">
                  <div>
                    <h4 className="font-bold text-white text-sm line-clamp-1 group-hover:text-red-400 transition-colors">
                      {work.titre_serie}
                    </h4>
                    <div className="flex items-center gap-2 mt-1 text-xs text-zinc-400">
                      <span className="flex items-center gap-1">
                        <Calendar className="w-3 h-3" /> {work.release_year}
                      </span>
                      <span>•</span>
                      <span>
                        {work.type === 'film'
                          ? (work.duration || 'Film')
                          : `${work.seasons.length} ${work.seasons.length > 1 ? 'saisons' : 'saison'}`}
                      </span>
                    </div>
                  </div>

                  <div className="flex flex-wrap gap-1 mt-3">
                    {work.availableLanguages.slice(0, 3).map(lang => (
                      <span key={lang} className="text-[10px] font-bold bg-zinc-950 border border-zinc-800 text-zinc-300 px-2 py-0.5 rounded-md">
                        {lang}
                      </span>
                    ))}
                  </div>
                </div>
              </button>
            ))}
          </div>
        )}

        <div className="mt-8 flex flex-wrap items-center justify-center gap-3">
          {filteredWorks.length > visibleWorks.length && (
            <button
              type="button"
              onClick={() => setRenderLimit(prev => prev + 60)}
              className="px-6 py-3 rounded-2xl bg-zinc-900 hover:bg-zinc-800 border border-zinc-700 text-sm font-bold text-white"
            >
              Afficher plus ({filteredWorks.length - visibleWorks.length} restants)
            </button>
          )}
          {hasMore && onLoadMore && !searchQuery && (
            <button
              type="button"
              onClick={() => {
                setRenderLimit(prev => prev + 60);
                onLoadMore();
              }}
              disabled={isLoadingMore}
              className="px-6 py-3 rounded-2xl bg-zinc-900 hover:bg-zinc-800 border border-zinc-700 text-sm font-bold text-white flex items-center gap-2 disabled:opacity-60"
            >
              {isLoadingMore && <Loader2 className="w-4 h-4 animate-spin text-red-500" />}
              <span>{isLoadingMore ? 'Chargement...' : 'Charger plus depuis Supabase'}</span>
            </button>
          )}
        </div>
      </section>

    </div>
  );
};
