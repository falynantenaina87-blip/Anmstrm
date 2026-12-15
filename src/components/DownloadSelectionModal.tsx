import React, { useEffect, useMemo, useState } from 'react';
import {
  DownloadLanguage,
  DownloadQuality,
  EpisodeQualityState,
  GroupedEpisode,
  GroupedWork,
  LanguageCode
} from '../types';
import { selectEpisodeRange } from '../utils/streamAndQueueLogic';
import {
  DOWNLOAD_LANGUAGES,
  getEpisodeAvailableDownloadLanguages,
  normalizeDownloadLanguage,
  probeEpisodesQualitiesPool
} from '../utils/streamExtractor';
import { Check, CheckCircle2, Download, Layers, Loader2, X } from 'lucide-react';

const QUALITY_OPTIONS: DownloadQuality[] = ['Auto', '1080p', '720p', '480p', '360p', '240p'];

interface DownloadSelectionModalProps {
  work: GroupedWork;
  season: number;
  episodes: GroupedEpisode[];
  downloadedKeys: string[];
  downloadedLanguageMap?: Record<string, LanguageCode | undefined>;
  initialLanguage?: DownloadLanguage | LanguageCode | null;
  initialQuality?: DownloadQuality;
  externalQualityMap?: Record<string, EpisodeQualityState>;
  onUpdateQualityMap?: (episodeKey: string, state: EpisodeQualityState) => void;
  onHydrateEpisodeLecteurs?: (episode: GroupedEpisode) => Promise<GroupedEpisode>;
  onClose: () => void;
  onConfirm: (
    selectedEpisodes: GroupedEpisode[],
    languageFilter: DownloadLanguage,
    quality: DownloadQuality
  ) => void;
}

export const DownloadSelectionModal: React.FC<DownloadSelectionModalProps> = ({
  work,
  season,
  episodes,
  downloadedKeys,
  downloadedLanguageMap,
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

  const languageAvailability = useMemo(() => {
    const counts: Record<DownloadLanguage, number> = { VF: 0, VOSTFR: 0 };
    let unknownCount = 0;
    for (const ep of sortedEpisodes) {
      const langs = getEpisodeAvailableDownloadLanguages(ep);
      if (langs.length === 0 && !ep.lecteursLoaded && ep.languages.length === 0) {
        unknownCount++;
      } else {
        if (langs.includes('VF')) counts.VF++;
        if (langs.includes('VOSTFR')) counts.VOSTFR++;
      }
    }
    return {
      VF: counts.VF > 0 || unknownCount > 0,
      VOSTFR: counts.VOSTFR > 0 || unknownCount > 0,
      counts
    };
  }, [sortedEpisodes]);

  const [selectedLang, setSelectedLang] = useState<DownloadLanguage>(() => {
    const normalizedInit = normalizeDownloadLanguage(initialLanguage);
    if (normalizedInit && languageAvailability[normalizedInit]) return normalizedInit;
    if (languageAvailability.VF) return 'VF';
    if (languageAvailability.VOSTFR) return 'VOSTFR';
    return 'VF';
  });

  const isEpisodeOfflineInLang = (ep: GroupedEpisode, lang: DownloadLanguage): boolean => {
    if (!downloadedSet.has(ep.key)) return false;
    if (downloadedLanguageMap && downloadedLanguageMap[ep.key]) {
      return normalizeDownloadLanguage(downloadedLanguageMap[ep.key]) === lang;
    }
    return true;
  };

  const episodeSupportsLang = (ep: GroupedEpisode, lang: DownloadLanguage): boolean => {
    const langs = getEpisodeAvailableDownloadLanguages(ep);
    if (langs.length === 0) {
      return !ep.lecteursLoaded && ep.languages.length === 0;
    }
    return langs.includes(lang);
  };

  const getExcludedKeysForLang = (lang: DownloadLanguage): Set<string> => {
    const excluded = new Set<string>();
    for (const ep of sortedEpisodes) {
      if (isEpisodeOfflineInLang(ep, lang) || !episodeSupportsLang(ep, lang)) {
        excluded.add(ep.key);
      }
    }
    return excluded;
  };

  const defaultRange = useMemo(() => {
    const excluded = getExcludedKeysForLang(selectedLang);
    const selectable = sortedEpisodes.filter(ep => !excluded.has(ep.key));
    const pool = selectable.length > 0 ? selectable : sortedEpisodes;
    return {
      from: pool[0]?.episode ?? 1,
      to: pool[pool.length - 1]?.episode ?? 1
    };
  }, [sortedEpisodes, downloadedSet, selectedLang]);

  const [fromEp, setFromEp] = useState<number>(defaultRange.from);
  const [toEp, setToEp] = useState<number>(defaultRange.to);
  const [selectedKeys, setSelectedKeys] = useState<Set<string>>(() => {
    const excluded = getExcludedKeysForLang(selectedLang);
    const initial = selectEpisodeRange(sortedEpisodes, defaultRange.from, defaultRange.to, excluded);
    return new Set(initial.map(ep => ep.key));
  });
  const [selectedQuality, setSelectedQuality] = useState<DownloadQuality>(initialQuality);
  const [langQualityMap, setLangQualityMap] = useState<Record<string, EpisodeQualityState>>({});

  useEffect(() => {
    const controller = new AbortController();
    const missing = sortedEpisodes.filter(ep => {
      if (!episodeSupportsLang(ep, selectedLang)) return false;
      const key = `${selectedLang}::${ep.key}`;
      const current = langQualityMap[key];
      return !current || current.status === 'idle';
    });

    if (missing.length > 0) {
      void probeEpisodesQualitiesPool(missing, {
        concurrency: 4,
        languageFilter: selectedLang,
        signal: controller.signal,
        hydrateLecteurs: onHydrateEpisodeLecteurs,
        onEpisodeUpdate: (epKey, state) => {
          setLangQualityMap(prev => ({ ...prev, [`${selectedLang}::${epKey}`]: state }));
          onUpdateQualityMap?.(epKey, state);
        }
      });
    }

    return () => controller.abort();
  }, [sortedEpisodes, selectedLang]);

  const handleLanguageChange = (nextLang: DownloadLanguage) => {
    setSelectedLang(nextLang);
    const excluded = getExcludedKeysForLang(nextLang);
    const inRange = selectEpisodeRange(sortedEpisodes, fromEp, toEp, excluded);
    setSelectedKeys(new Set(inRange.map(ep => ep.key)));
  };

  const applyRangeSelection = (nextFrom: number, nextTo: number) => {
    setFromEp(nextFrom);
    setToEp(nextTo);
    const excluded = getExcludedKeysForLang(selectedLang);
    const inRange = selectEpisodeRange(sortedEpisodes, nextFrom, nextTo, excluded);
    setSelectedKeys(new Set(inRange.map(ep => ep.key)));
  };

  const toggleEpisode = (ep: GroupedEpisode) => {
    if (isEpisodeOfflineInLang(ep, selectedLang) || !episodeSupportsLang(ep, selectedLang)) return;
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
    () =>
      sortedEpisodes.filter(
        ep =>
          selectedKeys.has(ep.key) &&
          !isEpisodeOfflineInLang(ep, selectedLang) &&
          episodeSupportsLang(ep, selectedLang)
      ),
    [sortedEpisodes, selectedKeys, selectedLang]
  );

  const selectableCount = useMemo(() => {
    const excluded = getExcludedKeysForLang(selectedLang);
    return sortedEpisodes.filter(ep => !excluded.has(ep.key)).length;
  }, [sortedEpisodes, downloadedSet, selectedLang]);

  const anyDetecting = useMemo(
    () =>
      sortedEpisodes.some(ep => {
        if (!episodeSupportsLang(ep, selectedLang)) return false;
        const st = langQualityMap[`${selectedLang}::${ep.key}`] || externalQualityMap?.[ep.key];
        return !st || st.status === 'detecting' || st.status === 'idle';
      }),
    [sortedEpisodes, selectedLang, langQualityMap, externalQualityMap]
  );

  const detectedQualitySet = useMemo(() => {
    const set = new Set<DownloadQuality>();
    for (const ep of sortedEpisodes) {
      if (!episodeSupportsLang(ep, selectedLang)) continue;
      const st = langQualityMap[`${selectedLang}::${ep.key}`] || externalQualityMap?.[ep.key];
      st?.qualities?.forEach(q => set.add(q));
    }
    return set;
  }, [sortedEpisodes, selectedLang, langQualityMap, externalQualityMap]);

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
              <span>
                Saison {season} ·{' '}
                {anyDetecting ? 'Détection sur le 1er lecteur…' : 'Sélection d’épisodes'}
              </span>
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
                Tout ({selectableCount})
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

          {/* Language (strictly VF & VOSTFR) & Target Quality */}
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div className="flex items-center gap-1.5 flex-wrap">
              <span className="text-[11px] font-semibold text-zinc-400 mr-1">Langue :</span>
              {DOWNLOAD_LANGUAGES.map(lang => {
                const isAvailable = languageAvailability[lang];
                const isActive = selectedLang === lang;
                return (
                  <button
                    key={lang}
                    type="button"
                    disabled={!isAvailable}
                    onClick={() => isAvailable && handleLanguageChange(lang)}
                    className={`px-3 py-1 rounded-lg text-[11px] font-bold transition-colors ${
                      !isAvailable
                        ? 'bg-[#181B26]/50 text-zinc-600 border border-white/[0.03] cursor-not-allowed'
                        : isActive
                        ? 'bg-rose-600 text-white cursor-pointer'
                        : 'bg-[#181B26] text-zinc-300 border border-white/[0.06] hover:text-white cursor-pointer'
                    }`}
                  >
                    {lang}
                  </button>
                );
              })}
            </div>

            <div className="flex items-center gap-1 flex-wrap">
              <span className="text-[11px] font-semibold text-zinc-400 mr-1">Qualité :</span>
              {QUALITY_OPTIONS.map(q => {
                const isDetected = q === 'Auto' || detectedQualitySet.has(q);
                return (
                  <button
                    key={q}
                    type="button"
                    onClick={() => setSelectedQuality(q)}
                    className={`px-2.5 py-1 rounded-lg text-[11px] font-bold cursor-pointer ${
                      selectedQuality === q
                        ? 'bg-rose-600 text-white'
                        : isDetected
                        ? 'bg-[#181B26] text-emerald-300 border border-emerald-500/30 hover:text-white'
                        : 'bg-[#181B26] text-zinc-400 border border-white/[0.06] hover:text-white'
                    }`}
                  >
                    {q}
                  </button>
                );
              })}
            </div>
          </div>
        </div>

        {/* Episode Checklist with Detected Qualities Next to Name/Number */}
        <div className="flex-1 overflow-y-auto divide-y divide-white/[0.05] bg-[#0A0B10]">
          {sortedEpisodes.map(ep => {
            const isOfflineSameLang = isEpisodeOfflineInLang(ep, selectedLang);
            const existingOfflineLang = downloadedSet.has(ep.key)
              ? normalizeDownloadLanguage(downloadedLanguageMap?.[ep.key])
              : null;
            const supportsLang = episodeSupportsLang(ep, selectedLang);
            const isDisabled = isOfflineSameLang || !supportsLang;
            const isChecked = !isDisabled && selectedKeys.has(ep.key);
            const qState =
              langQualityMap[`${selectedLang}::${ep.key}`] || externalQualityMap?.[ep.key];
            const isDetecting =
              supportsLang && (!qState || qState.status === 'detecting' || qState.status === 'idle');
            const qualities = qState?.qualities || [];

            return (
              <button
                key={ep.key}
                type="button"
                disabled={isDisabled}
                onClick={() => toggleEpisode(ep)}
                className={`w-full text-left px-5 py-3 flex items-center justify-between gap-3 transition-colors ${
                  isOfflineSameLang
                    ? 'opacity-50 cursor-default bg-emerald-950/10'
                    : !supportsLang
                    ? 'opacity-45 cursor-not-allowed bg-zinc-950/40'
                    : isChecked
                    ? 'bg-rose-950/20 hover:bg-rose-950/30 cursor-pointer'
                    : 'hover:bg-white/[0.02] cursor-pointer'
                }`}
              >
                <div className="flex items-center gap-3 min-w-0 flex-1">
                  <span
                    className={`w-5 h-5 rounded-md border flex items-center justify-center shrink-0 transition-colors ${
                      isOfflineSameLang
                        ? 'bg-emerald-600/20 border-emerald-600/50 text-emerald-400'
                        : !supportsLang
                        ? 'border-zinc-800 bg-zinc-900/50'
                        : isChecked
                        ? 'bg-rose-600 border-rose-500 text-white'
                        : 'border-zinc-700 bg-[#141722]'
                    }`}
                  >
                    {(isChecked || isOfflineSameLang) && <Check className="w-3.5 h-3.5" />}
                  </span>

                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2 flex-wrap">
                      <span className="font-mono text-xs font-bold text-rose-400 shrink-0 tabular-nums">
                        {ep.code_episode || `Ép. ${ep.episode}`}
                      </span>
                      <span className="text-xs sm:text-sm font-semibold text-white truncate max-w-[230px] sm:max-w-[300px]">
                        {ep.episode_title}
                      </span>

                      {!supportsLang ? (
                        <span className="px-1.5 py-0.5 rounded bg-zinc-900 border border-white/5 text-[10px] font-semibold text-zinc-500">
                          Pas de {selectedLang}
                        </span>
                      ) : isDetecting ? (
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

                {isOfflineSameLang ? (
                  <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-400 shrink-0">
                    <CheckCircle2 className="w-3.5 h-3.5" />
                    <span className="hidden sm:inline">Hors-ligne ({selectedLang})</span>
                  </span>
                ) : (
                  existingOfflineLang &&
                  existingOfflineLang !== selectedLang &&
                  supportsLang && (
                    <span className="text-[10px] font-semibold text-amber-300 shrink-0">
                      Remplacera {existingOfflineLang}
                    </span>
                  )
                )}
              </button>
            );
          })}
        </div>

        {/* Footer */}
        <div className="px-6 py-4 bg-[#0C0E14] border-t border-white/[0.07] flex items-center justify-between gap-3 shrink-0">
          <span className="text-xs text-zinc-400 tabular-nums">
            {selectedList.length} {selectedList.length > 1 ? 'épisodes sélectionnés' : 'épisode sélectionné'} · {selectedLang}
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
                Télécharger ({selectedList.length} ép. · {selectedLang} · {selectedQuality})
              </span>
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
