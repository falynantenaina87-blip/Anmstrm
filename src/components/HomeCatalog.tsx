import React, { useMemo, useState } from 'react';
import { GroupedWork } from '../types';
import { smartSearchWorks } from '../utils/catalogLogic';
import { NavSection } from './Navbar';
import {
  Play,
  Loader2,
  AlertCircle,
  RefreshCw,
  LayoutGrid,
  List,
  ChevronRight,
  Tv
} from 'lucide-react';

interface HomeCatalogProps {
  works: GroupedWork[];
  popularWorks: GroupedWork[];
  newestWorks: GroupedWork[];
  activeSection: Exclude<NavSection, 'downloads'>;
  onNavigateSection: (section: NavSection) => void;
  searchQuery: string;
  onSelectWork: (work: GroupedWork) => void;
  isLoading: boolean;
  syncStatusText?: string | null;
  error: string | null;
  onRetry: () => void;
  viewMode: 'grid' | 'list';
  onViewModeChange: (mode: 'grid' | 'list') => void;
}

const INITIAL_RENDER_LIMIT = 80;
const ALPHABET = ['Tous', '#', ...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'.split('')];

const PosterCard: React.FC<{
  work: GroupedWork;
  rank?: number;
  onClick: () => void;
}> = ({ work, rank, onClick }) => {
  const [imgError, setImgError] = useState(false);
  const showImage = Boolean(work.poster_url) && !imgError;
  const monogram = work.titre_serie.trim().slice(0, 2).toUpperCase() || 'AN';
  const metaParts = [
    work.release_year > 1900 ? String(work.release_year) : null,
    work.seasons.length > 0
      ? `${work.seasons.length} ${work.seasons.length > 1 ? 'saisons' : 'saison'}`
      : null
  ].filter(Boolean);

  return (
    <button
      type="button"
      onClick={onClick}
      className="group text-left shrink-0 w-full cursor-pointer focus:outline-none focus-visible:ring-2 focus-visible:ring-rose-500 rounded-2xl"
    >
      <div className="relative aspect-[2/3] w-full rounded-2xl overflow-hidden bg-[#12141E] border border-white/[0.06] transition-transform duration-200 group-hover:scale-[1.02]">
        {showImage ? (
          <img
            src={work.poster_url}
            alt={work.titre_serie}
            loading="lazy"
            referrerPolicy="no-referrer"
            onError={() => setImgError(true)}
            className="w-full h-full object-cover"
          />
        ) : (
          <div className="w-full h-full bg-gradient-to-br from-[#171A26] via-[#10121A] to-rose-950/35 flex flex-col items-center justify-center p-3 text-center">
            <span className="font-display text-3xl font-black tracking-tight text-zinc-600 group-hover:text-rose-400 transition-colors">
              {monogram}
            </span>
          </div>
        )}
        <div
          aria-hidden="true"
          className="absolute inset-x-0 bottom-0 h-20 bg-gradient-to-t from-black/75 via-black/25 to-transparent"
        />
        {typeof rank === 'number' && (
          <span className="absolute bottom-2 left-2.5 font-mono text-xs font-semibold text-white/95 tabular-nums">
            #{rank}
          </span>
        )}
      </div>

      <div className="mt-2.5 space-y-0.5 px-0.5">
        <h4 className="font-display font-bold text-sm text-zinc-100 group-hover:text-rose-400 transition-colors line-clamp-2 leading-snug">
          {work.titre_serie}
        </h4>
        {metaParts.length > 0 && (
          <p className="text-xs text-zinc-400 truncate tabular-nums">
            {metaParts.join(' · ')}
          </p>
        )}
      </div>
    </button>
  );
};

export const HomeCatalog: React.FC<HomeCatalogProps> = ({
  works,
  popularWorks,
  newestWorks,
  activeSection,
  onNavigateSection,
  searchQuery,
  onSelectWork,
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

  if (isLoading && works.length === 0) {
    return (
      <div className="py-24 flex flex-col items-center justify-center gap-3 text-center">
        <Loader2 className="w-10 h-10 text-rose-500 animate-spin" />
        <p className="font-display text-zinc-100 font-semibold text-base">
          {syncStatusText || 'Chargement du catalogue animés…'}
        </p>
        <p className="text-zinc-500 text-xs max-w-sm">
          Préparation des titres pour un accès rapide et fluide.
        </p>
      </div>
    );
  }

  if (error && works.length === 0) {
    return (
      <div className="py-16 flex items-center justify-center">
        <div className="max-w-md w-full bg-[#11131B] border border-white/[0.07] rounded-3xl p-8 text-center space-y-5">
          <div className="w-12 h-12 rounded-2xl bg-rose-950/60 text-rose-400 flex items-center justify-center mx-auto">
            <AlertCircle className="w-6 h-6" />
          </div>
          <div className="space-y-2">
            <h2 className="font-display text-xl font-bold text-white">
              Catalogue momentanément indisponible
            </h2>
            <p className="text-sm text-zinc-400">{error}</p>
          </div>
          <button
            type="button"
            onClick={onRetry}
            className="px-5 py-2.5 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-sm font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
          >
            <RefreshCw className="w-4 h-4" />
            <span>Réessayer</span>
          </button>
        </div>
      </div>
    );
  }

  if (works.length === 0) {
    return (
      <div className="py-20 flex items-center justify-center">
        <div className="max-w-md w-full bg-[#11131B] border border-white/[0.07] rounded-3xl p-8 text-center space-y-4">
          <div className="w-12 h-12 rounded-2xl bg-zinc-900 text-zinc-400 flex items-center justify-center mx-auto">
            <Tv className="w-6 h-6" />
          </div>
          <div className="space-y-1.5">
            <h2 className="font-display text-xl font-bold text-white">
              Aucun animé disponible
            </h2>
            <p className="text-sm text-zinc-400">
              Vérifiez votre connexion internet et actualisez le catalogue.
            </p>
          </div>
          <button
            type="button"
            onClick={onRetry}
            className="px-5 py-2.5 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-sm font-semibold inline-flex items-center gap-2 cursor-pointer transition-colors"
          >
            <RefreshCw className="w-4 h-4" />
            <span>Actualiser</span>
          </button>
        </div>
      </div>
    );
  }

  // Recherche active prioritaire depuis n'importe quel onglet catalogue
  if (searchQuery.trim()) {
    return (
      <section className="space-y-5 pb-16">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="font-display text-xl font-bold text-white">
              Résultats pour « {searchQuery.trim()} »
            </h2>
            <p className="text-xs text-zinc-400 tabular-nums mt-0.5">
              {filteredAtoZ.length} {filteredAtoZ.length > 1 ? 'animés trouvés' : 'animé trouvé'}
            </p>
          </div>
        </div>
        <AtoZCatalogList
          works={visibleAtoZ}
          totalCount={filteredAtoZ.length}
          viewMode={viewMode}
          onSelectWork={onSelectWork}
          onLoadMore={() => setRenderLimit(prev => prev + 80)}
        />
      </section>
    );
  }

  if (activeSection === 'popular') {
    return (
      <section className="space-y-6 pb-16">
        <div className="flex items-end justify-between gap-4">
          <div>
            <h2 className="font-display text-2xl font-extrabold text-white tracking-tight">
              Animés populaires
            </h2>
            <p className="text-sm text-zinc-400 mt-1">
              Les séries les plus suivies du moment.
            </p>
          </div>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-5">
          {popularWorks.map((work, index) => (
            <PosterCard
              key={work.id}
              work={work}
              rank={index + 1}
              onClick={() => onSelectWork(work)}
            />
          ))}
        </div>
      </section>
    );
  }

  if (activeSection === 'newest') {
    return (
      <section className="space-y-6 pb-16">
        <div className="flex items-end justify-between gap-4">
          <div>
            <h2 className="font-display text-2xl font-extrabold text-white tracking-tight">
              Nouveautés animés
            </h2>
            <p className="text-sm text-zinc-400 mt-1">
              Diffusions en cours et sorties récentes.
            </p>
          </div>
        </div>
        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-5">
          {newestWorks.map(work => (
            <PosterCard
              key={work.id}
              work={work}
              onClick={() => onSelectWork(work)}
            />
          ))}
        </div>
      </section>
    );
  }

  if (activeSection === 'catalog') {
    return (
      <section className="space-y-6 pb-16">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="font-display text-2xl font-extrabold text-white tracking-tight">
              Catalogue A–Z
            </h2>
            <p className="text-xs text-zinc-400 tabular-nums mt-0.5">
              {filteredAtoZ.length.toLocaleString('fr-FR')} animés disponibles
            </p>
          </div>

          <div className="flex items-center gap-2">
            <div className="inline-flex items-center bg-[#11131B] border border-white/[0.07] rounded-xl p-1">
              <button
                type="button"
                onClick={() => onViewModeChange('list')}
                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                  viewMode === 'list' ? 'bg-zinc-800 text-white' : 'text-zinc-400 hover:text-white'
                }`}
              >
                <List className="w-3.5 h-3.5" />
                <span>Liste</span>
              </button>
              <button
                type="button"
                onClick={() => onViewModeChange('grid')}
                className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                  viewMode === 'grid' ? 'bg-zinc-800 text-white' : 'text-zinc-400 hover:text-white'
                }`}
              >
                <LayoutGrid className="w-3.5 h-3.5" />
                <span>Grille</span>
              </button>
            </div>

            <button
              type="button"
              onClick={onRetry}
              aria-label="Actualiser le catalogue"
              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-[#11131B] border border-white/[0.07] text-xs font-semibold text-zinc-300 hover:text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Actualiser</span>
            </button>
          </div>
        </div>

        {/* Barre alphabétique A–Z */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1">
          {ALPHABET.map(letter => (
            <button
              key={letter}
              type="button"
              onClick={() => {
                setSelectedLetter(letter);
                setRenderLimit(INITIAL_RENDER_LIMIT);
              }}
              className={`min-w-[36px] h-9 px-2.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                selectedLetter === letter
                  ? 'bg-rose-600 text-white'
                  : 'bg-[#11131B] border border-white/[0.06] text-zinc-400 hover:text-white'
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
          onSelectWork={onSelectWork}
          onLoadMore={() => setRenderLimit(prev => prev + 80)}
        />
      </section>
    );
  }

  // Vue par défaut : Découvrir (Hero Spotlight + Populaires + Nouveautés + Accès A–Z)
  return (
    <div className="space-y-12 pb-16">
      {featuredAnime && (
        <section className="relative rounded-3xl overflow-hidden bg-[#11131B] border border-white/[0.07] min-h-[270px] md:min-h-[340px] flex items-end">
          {(featuredAnime.backdrop_url || featuredAnime.poster_url) && !heroImgError ? (
            <img
              src={featuredAnime.backdrop_url || featuredAnime.poster_url}
              alt={featuredAnime.titre_serie}
              referrerPolicy="no-referrer"
              onError={() => setHeroImgError(true)}
              className="absolute inset-0 w-full h-full object-cover object-center opacity-55"
            />
          ) : (
            <div
              aria-hidden="true"
              className="absolute inset-0 bg-gradient-to-br from-[#161925] via-[#0E1018] to-rose-950/35"
            />
          )}
          <div
            aria-hidden="true"
            className="absolute inset-0 bg-gradient-to-t from-[#08090C] via-[#08090C]/70 to-transparent"
          />
          <div
            aria-hidden="true"
            className="absolute inset-0 bg-gradient-to-r from-[#08090C]/90 via-[#08090C]/45 to-transparent"
          />

          <div className="relative z-10 p-6 md:p-10 max-w-2xl space-y-3">
            <p className="text-xs font-semibold text-rose-400 tracking-wide">
              Tendance du moment · Animé
            </p>
            <h2 className="font-display text-2xl sm:text-4xl font-extrabold text-white tracking-tight text-balance">
              {featuredAnime.titre_serie}
            </h2>
            <p className="text-sm text-zinc-300 tabular-nums">
              {[
                featuredAnime.release_year > 1900 ? String(featuredAnime.release_year) : null,
                `${featuredAnime.seasons.length} ${featuredAnime.seasons.length > 1 ? 'saisons' : 'saison'}`,
                featuredAnime.availableLanguages.length > 0
                  ? featuredAnime.availableLanguages.slice(0, 3).join(' · ')
                  : null
              ]
                .filter(Boolean)
                .join(' · ')}
            </p>
            <div className="pt-2">
              <button
                type="button"
                onClick={() => onSelectWork(featuredAnime)}
                className="inline-flex items-center gap-2 px-6 py-3 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-sm font-semibold transition-colors cursor-pointer whitespace-nowrap"
              >
                <Play className="w-4 h-4 fill-current" />
                <span>Regarder maintenant</span>
              </button>
            </div>
          </div>
        </section>
      )}

      {popularWorks.length > 0 && (
        <section className="space-y-4">
          <div className="flex items-center justify-between gap-4">
            <h3 className="font-display text-xl font-bold text-white tracking-tight">
              Populaires du moment
            </h3>
            <button
              type="button"
              onClick={() => onNavigateSection('popular')}
              className="inline-flex items-center gap-1 text-xs font-semibold text-zinc-400 hover:text-rose-400 transition-colors cursor-pointer whitespace-nowrap shrink-0"
            >
              <span>Tout voir</span>
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>
          <div className="flex gap-4 overflow-x-auto pb-2">
            {popularWorks.map((work, idx) => (
              <div key={work.id} className="w-36 sm:w-44 shrink-0">
                <PosterCard
                  work={work}
                  rank={idx + 1}
                  onClick={() => onSelectWork(work)}
                />
              </div>
            ))}
          </div>
        </section>
      )}

      {newestWorks.length > 0 && (
        <section className="space-y-4">
          <div className="flex items-center justify-between gap-4">
            <h3 className="font-display text-xl font-bold text-white tracking-tight">
              Nouveautés
            </h3>
            <button
              type="button"
              onClick={() => onNavigateSection('newest')}
              className="inline-flex items-center gap-1 text-xs font-semibold text-zinc-400 hover:text-rose-400 transition-colors cursor-pointer whitespace-nowrap shrink-0"
            >
              <span>Tout voir</span>
              <ChevronRight className="w-4 h-4" />
            </button>
          </div>
          <div className="flex gap-4 overflow-x-auto pb-2">
            {newestWorks.map(work => (
              <div key={work.id} className="w-36 sm:w-44 shrink-0">
                <PosterCard
                  work={work}
                  onClick={() => onSelectWork(work)}
                />
              </div>
            ))}
          </div>
        </section>
      )}

      <section className="space-y-4">
        <div className="flex items-center justify-between gap-4">
          <div>
            <h3 className="font-display text-xl font-bold text-white tracking-tight">
              Catalogue complet A–Z
            </h3>
            <p className="text-xs text-zinc-400 tabular-nums mt-0.5">
              {works.length.toLocaleString('fr-FR')} animés classés par ordre alphabétique
            </p>
          </div>
          <button
            type="button"
            onClick={() => onNavigateSection('catalog')}
            className="inline-flex items-center gap-1 text-xs font-semibold text-zinc-400 hover:text-rose-400 transition-colors cursor-pointer whitespace-nowrap shrink-0"
          >
            <span>Explorer tout</span>
            <ChevronRight className="w-4 h-4" />
          </button>
        </div>

        <AtoZCatalogList
          works={works.slice(0, 24)}
          totalCount={works.length}
          viewMode="list"
          onSelectWork={onSelectWork}
          onLoadMore={() => onNavigateSection('catalog')}
          loadMoreLabel="Ouvrir tout le catalogue A–Z"
        />
      </section>
    </div>
  );
};

const AtoZCatalogList: React.FC<{
  works: GroupedWork[];
  totalCount: number;
  viewMode: 'grid' | 'list';
  onSelectWork: (work: GroupedWork) => void;
  onLoadMore: () => void;
  loadMoreLabel?: string;
}> = ({ works, totalCount, viewMode, onSelectWork, onLoadMore, loadMoreLabel }) => {
  if (works.length === 0) {
    return (
      <div className="text-center py-16 bg-[#11131B] rounded-2xl border border-white/[0.06]">
        <p className="font-display text-zinc-200 font-semibold">Aucun animé trouvé</p>
        <p className="text-zinc-500 text-xs mt-1">Essayez un autre mot-clé ou une autre lettre.</p>
      </div>
    );
  }

  return (
    <div>
      {viewMode === 'list' ? (
        <div data-testid="catalog-list" className="divide-y divide-white/[0.06] bg-[#11131B] border border-white/[0.07] rounded-2xl overflow-hidden">
          {works.map(work => {
            const initial = work.titre_serie.trim().charAt(0).toUpperCase() || 'A';
            const cachedEpCount = work.episodesCached ? work.episodes.length : 0;
            const meta = [
              work.release_year > 1900 ? String(work.release_year) : null,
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
              <button
                key={work.id}
                type="button"
                onClick={() => onSelectWork(work)}
                aria-label={`Ouvrir ${work.titre_serie}`}
                className="w-full min-h-[60px] px-4 py-3 flex items-center justify-between gap-4 text-left hover:bg-white/[0.03] transition-colors cursor-pointer"
              >
                <div className="flex items-center gap-3.5 min-w-0 flex-1">
                  <span className="w-10 h-10 rounded-xl bg-[#181B26] border border-white/[0.07] font-display font-bold text-sm text-rose-400 flex items-center justify-center shrink-0">
                    {initial}
                  </span>
                  <div className="min-w-0 flex-1">
                    <h4 className="font-display font-semibold text-sm md:text-base text-zinc-100 truncate">
                      {work.titre_serie}
                    </h4>
                    {meta && (
                      <p className="text-xs text-zinc-400 truncate tabular-nums mt-0.5">
                        {meta}
                      </p>
                    )}
                  </div>
                </div>
                <ChevronRight className="w-4 h-4 text-zinc-500 shrink-0" />
              </button>
            );
          })}
        </div>
      ) : (
        <div
          data-testid="catalog-grid"
          className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 gap-3.5"
        >
          {works.map(work => {
            const initial = work.titre_serie.trim().charAt(0).toUpperCase() || 'A';
            const cachedEpCount = work.episodesCached ? work.episodes.length : 0;
            const meta = [
              work.release_year > 1900 ? String(work.release_year) : null,
              cachedEpCount > 0
                ? `${cachedEpCount} ép.`
                : `${work.seasons.length} ${work.seasons.length > 1 ? 'saisons' : 'saison'}`
            ]
              .filter(Boolean)
              .join(' · ');

            return (
              <button
                key={work.id}
                type="button"
                onClick={() => onSelectWork(work)}
                aria-label={`Ouvrir ${work.titre_serie}`}
                className="group text-left bg-[#11131B] hover:bg-[#161925] border border-white/[0.07] hover:border-rose-500/40 rounded-2xl p-4 min-h-[124px] flex flex-col justify-between transition-colors cursor-pointer"
              >
                <div className="flex items-center justify-between w-full">
                  <span className="font-display text-xs font-bold text-rose-400">
                    {initial}
                  </span>
                  <Play className="w-3.5 h-3.5 text-zinc-600 group-hover:text-rose-400 transition-colors" />
                </div>
                <div className="mt-3 space-y-1">
                  <h4 className="font-display font-bold text-sm text-zinc-100 group-hover:text-rose-400 line-clamp-2 transition-colors">
                    {work.titre_serie}
                  </h4>
                  <p className="text-xs text-zinc-400 tabular-nums truncate">
                    {meta}
                  </p>
                </div>
              </button>
            );
          })}
        </div>
      )}

      {totalCount > works.length && (
        <div className="mt-6 flex justify-center">
          <button
            type="button"
            onClick={onLoadMore}
            className="px-5 py-2.5 rounded-xl bg-[#11131B] hover:bg-[#181B26] border border-white/[0.08] text-xs font-semibold text-zinc-200 cursor-pointer transition-colors"
          >
            {loadMoreLabel || `Afficher plus (${(totalCount - works.length).toLocaleString('fr-FR')} restants)`}
          </button>
        </div>
      )}
    </div>
  );
};
