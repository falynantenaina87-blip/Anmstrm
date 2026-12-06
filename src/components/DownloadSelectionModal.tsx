import React, { useEffect, useMemo, useState } from 'react';
import {
  DownloadQuality,
  EpisodeQualityState,
  GroupedEpisode,
  GroupedWork,
  LanguageCode
} from '../types';
import { selectEpisodeRange } from '../utils/streamAndQueueLogic';
import { probeEpisodesQualitiesPool } from '../utils/streamExtractor';
import { Check, CheckCircle2, Download, Layers, Loader2, X } from 'lucide-react';

const QUALITY_OPTIONS: DownloadQuality[] = ['Auto', '1080p', '720p', '480p', '360p', '240p'];

interface DownloadSelectionModalProps {
  work: GroupedWork;
  season: number;
  episodes: GroupedEpisode[];
  downloadedKeys: string[];
  initialLanguage?: LanguageCode | null;
  initialQuality?: DownloadQuality;
  externalQualityMap?: Record<string, EpisodeQualityState>;
  onUpdateQualityMap?: (episodeKey: string, state: EpisodeQualityState) => void;
  onHydrateEpisodeLecteurs?: (episode: GroupedEpisode) => Promise<GroupedEpisode>;
  onClose: () => void;
  onConfirm: (
    selectedEpisodes: GroupedEpisode[],
    languageFilter: LanguageCode | null,
    quality: DownloadQuality
  ) => void;
}

export const DownloadSelectionModal: React.FC<DownloadSelectionModalProps> = ({
  work,
  season,
  episodes,
  downloadedKeys,
  initialLanguage = null,
  initialQuality = '480p',
  externalQualityMap,
  onUpdateQualityMap,
  onHydrateEpisodeLecteurs,
  onClose,
  onConfirm
}) => {
  const sortedEpisodes = useMemo(
    () => [...episodes].sort((a, b) => a.episode - b.episode),
    [episodes]
  );

  const downloadedSet = useMemo(() => new Set(downloadedKeys), [downloadedKeys]);

  const availableLanguages = useMemo(() => {
    const langs = new Set<LanguageCode>();
    for (const ep of sortedEpisodes) {
      for (const l of ep.languages) langs.add(l);
    }
    return Array.from(langs);
  }, [sortedEpisodes]);

  const defaultRange = useMemo(() => {
    const undownloaded = sortedEpisodes.filter(ep => !downloadedSet.has(ep.key));
    const pool = undownloaded.length > 0 ? undownloaded : sortedEpisodes;
    return {
      from: pool[0]?.episode ?? 1,
      to: pool[pool.length - 1]?.episode ?? 1
    };
  }, [sortedEpisodes, downloadedSet]);

  const [fromEp, setFromEp] = useState<number>(defaultRange.from);
  const [toEp, setToEp] = useState<number>(defaultRange.to);
  const [selectedKeys, setSelectedKeys] = useState<Set<string>>(() => {
    const initial = selectEpisodeRange(sortedEpisodes, defaultRange.from, defaultRange.to, downloadedSet);
    return new Set(initial.map(ep => ep.key));
  });
  const [selectedLang, setSelectedLang] = useState<LanguageCode | null>(initialLanguage);
  const [selectedQuality, setSelectedQuality] = useState<DownloadQuality>(initialQuality);
  const [localQualityMap, setLocalQualityMap] = useState<Record<string, EpisodeQualityState>>(
    () => externalQualityMap || {}
  );

  useEffect(() => {
    if (externalQualityMap) {
      setLocalQualityMap(prev => ({ ...externalQualityMap, ...prev }));
    }
  }, [externalQualityMap]);

  useEffect(() => {
    const controller = new AbortController();
    const missing = sortedEpisodes.filter(ep => {
      const current = externalQualityMap?.[ep.key] || localQualityMap[ep.key];
      return !current || current.status === 'idle';
    });

    if (missing.length > 0) {
      void probeEpisodesQualitiesPool(missing, {
        concurrency: 4,
        signal: controller.signal,
        hydrateLecteurs: onHydrateEpisodeLecteurs,
        onEpisodeUpdate: (epKey, state) => {
          setLocalQualityMap(prev => ({ ...prev, [epKey]: state }));
          onUpdateQualityMap?.(epKey, state);
        }
      });
    }

    return () => controller.abort();
  }, [sortedEpisodes]);

  const applyRangeSelection = (nextFrom: number, nextTo: number) => {
    setFromEp(nextFrom);
    setToEp(nextTo);
    const inRange = selectEpisodeRange(sortedEpisodes, nextFrom, nextTo, downloadedSet);
    setSelectedKeys(new Set(inRange.map(ep => ep.key)));
  };

  const toggleEpisode = (ep: GroupedEpisode) => {
    if (downloadedSet.has(ep.key)) return;
    setSelectedKeys(prev => {
      const next = new Set(prev);
      if (next.has(ep.key)) {
        next.delete(ep.key);
      } else {
        next.add(ep.key);
      }
      return next;
    });
  };

  const selectedList = useMemo(
    () => sortedEpisodes.filter(ep => selectedKeys.has(ep.key)),
    [sortedEpisodes, selectedKeys]
  );

  const undownloadedCount = useMemo(
    () => sortedEpisodes.filter(ep => !downloadedSet.has(ep.key)).length,
    [sortedEpisodes, downloadedSet]
  );

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={`Télécharger des épisodes de ${work.titre_serie}`}
      className="fixed inset-0 z-[70] flex items-center justify-center p-3 md:p-6 bg-black/85 backdrop-blur-md"
    >
      <div className="w-full max-w-2xl bg-[#11131B] border border-white/[0.08] rounded-3xl shadow-2xl overflow-hidden flex flex-col max-h-[90vh]">
        {/* Header */}
        <div className="flex items-start justify-between gap-3 px-6 py-4 bg-[#0C0E14] border-b border-white/[0.07] shrink-0">
          <div className="min-w-0">
            <div className="flex items-center gap-2 text-xs font-semibold text-rose-400">
              <Layers className="w-3.5 h-3.5" />
              <span>Saison {season} · Sélection d’épisodes</span>
            </div>
            <h3 className="font-display text-base md:text-lg font-bold text-white truncate mt-0.5">
              {work.titre_serie}
            </h3>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer"
            className="w-9 h-9 rounded-full bg-[#181B26] border border-white/10 text-zinc-400 hover:text-white flex items-center justify-center shrink-0 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Range & Options */}
        <div className="px-6 py-4 border-b border-white/[0.06] bg-[#0E1018] space-y-4 shrink-0">
          {/* Episode-to-Episode Range Selector */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs font-semibold text-zinc-400">Plage :</span>
              <label className="flex items-center gap-1.5 text-xs text-zinc-300">
                <span>De</span>
                <select
                  aria-label="Épisode de début"
                  value={fromEp}
                  onChange={e => applyRangeSelection(Number(e.target.value), toEp)}
                  className="bg-[#181B26] border border-white/10 rounded-xl px-2.5 py-1.5 text-xs font-semibold text-white focus:outline-none focus:border-rose-500"
                >
                  {sortedEpisodes.map(ep => (
                    <option key={`from-${ep.key}`} value={ep.episode}>
                      Ép. {ep.episode}
                    </option>
                  ))}
                </select>
              </label>

              <label className="flex items-center gap-1.5 text-xs text-zinc-300">
                <span>à</span>
                <select
                  aria-label="Épisode de fin"
                  value={toEp}
                  onChange={e => applyRangeSelection(fromEp, Number(e.target.value))}
                  className="bg-[#181B26] border border-white/10 rounded-xl px-2.5 py-1.5 text-xs font-semibold text-white focus:outline-none focus:border-rose-500"
                >
                  {sortedEpisodes.map(ep => (
                    <option key={`to-${ep.key}`} value={ep.episode}>
                      Ép. {ep.episode}
                    </option>
                  ))}
                </select>
              </label>
            </div>

            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => {
                  const first = sortedEpisodes[0]?.episode ?? 1;
                  const last = sortedEpisodes[sortedEpisodes.length - 1]?.episode ?? 1;
                  applyRangeSelection(first, last);
                }}
                className="px-2.5 py-1.5 rounded-lg bg-[#181B26] hover:bg-zinc-800 border border-white/[0.08] text-[11px] font-semibold text-zinc-200 cursor-pointer"
              >
                Tout ({undownloadedCount})
              </button>
              <button
                type="button"
                onClick={() => setSelectedKeys(new Set())}
                className="px-2.5 py-1.5 rounded-lg bg-[#181B26] hover:bg-zinc-800 border border-white/[0.08] text-[11px] font-semibold text-zinc-400 hover:text-white cursor-pointer"
              >
                Aucun
              </button>
            </div>
          </div>

          {/* Language & Target Quality */}
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            {availableLanguages.length > 0 && (
              <div className="flex items-center gap-1.5 flex-wrap">
                <span className="text-[11px] font-semibold text-zinc-400 mr-1">Langue :</span>
                <button
                  type="button"
                  onClick={() => setSelectedLang(null)}
                  className={`px-2.5 py-1 rounded-lg text-[11px] font-bold cursor-pointer ${
                    selectedLang === null
                      ? 'bg-rose-600 text-white'
                      : 'bg-[#181B26] text-zinc-300 border border-white/[0.06]'
                  }`}
                >
                  Auto
                </button>
                {availableLanguages.map(lang => (
                  <button
                    key={lang}
                    type="button"
                    onClick={() => setSelectedLang(lang)}
                    className={`px-2.5 py-1 rounded-lg text-[11px] font-bold cursor-pointer ${
                      selectedLang === lang
                        ? 'bg-rose-600 text-white'
                        : 'bg-[#181B26] text-zinc-300 border border-white/[0.06]'
                    }`}
                  >
                    {lang}
                  </button>
                ))}
              </div>
            )}

            <div className="flex items-center gap-1 flex-wrap">
              <span className="text-[11px] font-semibold text-zinc-400 mr-1">Qualité :</span>
              {QUALITY_OPTIONS.map(q => (
                <button
                  key={q}
                  type="button"
                  onClick={() => setSelectedQuality(q)}
                  className={`px-2.5 py-1 rounded-lg text-[11px] font-bold cursor-pointer ${
                    selectedQuality === q
                      ? 'bg-rose-600 text-white'
                      : 'bg-[#181B26] text-zinc-300 border border-white/[0.06] hover:text-white'
                  }`}
                >
                  {q}
                </button>
              ))}
            </div>
          </div>
        </div>

        {/* Episode Checklist with Detected Qualities Next to Name/Number */}
        <div className="flex-1 overflow-y-auto divide-y divide-white/[0.05] bg-[#0A0B10]">
          {sortedEpisodes.map(ep => {
            const isAlreadyOffline = downloadedSet.has(ep.key);
            const isChecked = selectedKeys.has(ep.key);
            const qState = localQualityMap[ep.key] || externalQualityMap?.[ep.key];
            const isDetecting = !qState || qState.status === 'detecting' || qState.status === 'idle';
            const qualities = qState?.qualities || [];

            return (
              <button
                key={ep.key}
                type="button"
                disabled={isAlreadyOffline}
                onClick={() => toggleEpisode(ep)}
                className={`w-full text-left px-5 py-3 flex items-center justify-between gap-3 transition-colors ${
                  isAlreadyOffline
                    ? 'opacity-50 cursor-default bg-emerald-950/10'
                    : isChecked
                    ? 'bg-rose-950/20 hover:bg-rose-950/30 cursor-pointer'
                    : 'hover:bg-white/[0.02] cursor-pointer'
                }`}
              >
                <div className="flex items-center gap-3 min-w-0 flex-1">
                  <span
                    className={`w-5 h-5 rounded-md border flex items-center justify-center shrink-0 transition-colors ${
                      isAlreadyOffline
                        ? 'bg-emerald-600/20 border-emerald-600/50 text-emerald-400'
                        : isChecked
                        ? 'bg-rose-600 border-rose-500 text-white'
                        : 'border-zinc-700 bg-[#141722]'
                    }`}
                  >
                    {(isChecked || isAlreadyOffline) && <Check className="w-3.5 h-3.5" />}
                  </span>

                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2 flex-wrap">
                      <span className="font-mono text-xs font-bold text-rose-400 shrink-0 tabular-nums">
                        {ep.code_episode || `Ép. ${ep.episode}`}
                      </span>
                      <span className="text-xs sm:text-sm font-semibold text-white truncate max-w-[230px] sm:max-w-[300px]">
                        {ep.episode_title}
                      </span>

                      {isDetecting ? (
                        <span
                          className="inline-flex items-center gap-1 text-[10px] font-medium text-amber-300 shrink-0"
                          title="Détection des qualités disponibles…"
                        >
                          <Loader2 className="w-3 h-3 animate-spin" />
                        </span>
                      ) : qualities.length > 0 ? (
                        <span className="inline-flex items-center gap-1 flex-wrap">
                          {qualities.map(q => (
                            <span
                              key={`${ep.key}-${q}`}
                              className={`px-1.5 py-0.5 rounded text-[10px] font-bold tabular-nums border ${
                                q === selectedQuality
                                  ? 'bg-rose-600/25 border-rose-500/60 text-rose-300'
                                  : 'bg-[#181B26] border-white/10 text-zinc-300'
                              }`}
                            >
                              {q}
                            </span>
                          ))}
                        </span>
                      ) : (
                        <span className="text-[10px] text-zinc-500">Auto</span>
                      )}
                    </div>
                  </div>
                </div>

                {isAlreadyOffline && (
                  <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-400 shrink-0">
                    <CheckCircle2 className="w-3.5 h-3.5" />
                    <span className="hidden sm:inline">Hors-ligne</span>
                  </span>
                )}
              </button>
            );
          })}
        </div>

        {/* Footer */}
        <div className="px-6 py-4 bg-[#0C0E14] border-t border-white/[0.07] flex items-center justify-between gap-3 shrink-0">
          <span className="text-xs text-zinc-400 tabular-nums">
            {selectedList.length} {selectedList.length > 1 ? 'épisodes sélectionnés' : 'épisode sélectionné'}
          </span>

          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 rounded-xl text-xs font-semibold text-zinc-400 hover:text-white cursor-pointer"
            >
              Annuler
            </button>
            <button
              type="button"
              disabled={selectedList.length === 0}
              onClick={() => onConfirm(selectedList, selectedLang, selectedQuality)}
              className="px-5 py-2.5 rounded-xl bg-rose-600 hover:bg-rose-500 disabled:bg-zinc-800 disabled:text-zinc-500 text-white text-xs font-bold flex items-center gap-2 shadow-lg shadow-rose-600/25 cursor-pointer"
            >
              <Download className="w-4 h-4" />
              <span>
                Télécharger ({selectedList.length} ép. · {selectedQuality})
              </span>
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
