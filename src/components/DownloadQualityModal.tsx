import React, { useEffect, useMemo, useState } from 'react';
import { DownloadLanguage, DownloadQuality, GroupedEpisode } from '../types';
import {
  DOWNLOAD_LANGUAGES,
  detectStreamsFromLecteurs,
  lecteurMatchesDownloadLanguage
} from '../utils/streamExtractor';
import { Download, Loader2, RotateCcw, X } from 'lucide-react';

interface DownloadQualityOption {
  value: DownloadQuality;
  hint: string;
}

const QUALITY_HEIGHT: Record<DownloadQuality, number> = {
  Auto: 0,
  '1080p': 1080,
  '720p': 720,
  '480p': 480,
  '360p': 360,
  '240p': 240
};

export const DOWNLOAD_QUALITY_OPTIONS: DownloadQualityOption[] = [
  { value: 'Auto', hint: "Qualité d'origine / maximale" },
  { value: '1080p', hint: 'Full HD • Fichier volumineux' },
  { value: '720p', hint: 'HD • Bon compromis' },
  { value: '480p', hint: 'SD • Équilibré & rapide' },
  { value: '360p', hint: 'Léger • Économie de données' },
  { value: '240p', hint: 'Très léger • Connexion faible' }
];

interface DownloadQualityModalProps {
  title: string;
  subtitle?: string;
  availableLanguages?: DownloadLanguage[];
  initialLanguage?: DownloadLanguage;
  initialQuality?: DownloadQuality;
  episode?: GroupedEpisode;
  preferredLecteurId?: string;
  initialQualities?: DownloadQuality[];
  onHydrateEpisodeLecteurs?: (ep: GroupedEpisode) => Promise<GroupedEpisode>;
  onClose: () => void;
  onConfirm: (quality: DownloadQuality, language: DownloadLanguage) => void;
}

export const DownloadQualityModal: React.FC<DownloadQualityModalProps> = ({
  title,
  subtitle,
  availableLanguages = DOWNLOAD_LANGUAGES,
  initialLanguage,
  initialQuality = '480p',
  episode,
  preferredLecteurId,
  initialQualities,
  onHydrateEpisodeLecteurs,
  onClose,
  onConfirm
}) => {
  const allowedLangs = useMemo(
    () => (availableLanguages.length > 0 ? availableLanguages : DOWNLOAD_LANGUAGES),
    [availableLanguages]
  );

  const [selectedLang, setSelectedLang] = useState<DownloadLanguage>(() => {
    if (initialLanguage && allowedLangs.includes(initialLanguage)) return initialLanguage;
    if (allowedLangs.includes('VF')) return 'VF';
    return allowedLangs[0] || 'VOSTFR';
  });
  const [selected, setSelected] = useState<DownloadQuality>(initialQuality);
  const [userPickedQuality, setUserPickedQuality] = useState(false);
  const [probeNonce, setProbeNonce] = useState(0);

  const targetLecteur = useMemo(() => {
    if (!episode) return null;
    const langPool = episode.lecteurs.filter(l =>
      lecteurMatchesDownloadLanguage(l.langue, selectedLang)
    );
    const activePool = langPool.filter(l => l.statut === 'actif' && l.url_iframe.trim());
    const pool = activePool.length > 0 ? activePool : langPool.filter(l => l.url_iframe.trim());
    const pref = preferredLecteurId ? pool.find(l => l.id === preferredLecteurId) : undefined;
    return pref || pool[0] || null;
  }, [episode, selectedLang, preferredLecteurId]);

  const [isDetecting, setIsDetecting] = useState<boolean>(Boolean(episode));
  const [detectedQualities, setDetectedQualities] = useState<DownloadQuality[]>(
    () => initialQualities || []
  );
  const [detectedServerName, setDetectedServerName] = useState<string | null>(
    () => targetLecteur?.nom_serveur || null
  );

  useEffect(() => {
    if (!episode) {
      setIsDetecting(false);
      return;
    }

    const controller = new AbortController();
    setIsDetecting(true);

    void (async () => {
      try {
        let ep = episode;
        if (!ep.lecteursLoaded && ep.lecteurs.length === 0 && onHydrateEpisodeLecteurs) {
          ep = await onHydrateEpisodeLecteurs(ep);
        }
        if (controller.signal.aborted) return;

        let orderedLecteurs = ep.lecteurs;
        if (preferredLecteurId) {
          const pref = ep.lecteurs.find(l => l.id === preferredLecteurId);
          if (pref) {
            orderedLecteurs = [pref, ...ep.lecteurs.filter(l => l.id !== preferredLecteurId)];
          }
        }

        const res = await detectStreamsFromLecteurs(ep.key, orderedLecteurs, {
          languageFilter: selectedLang,
          maxRobots: 8,
          signal: controller.signal,
          forceRefresh: probeNonce > 0
        });
        if (controller.signal.aborted) return;

        setDetectedQualities(res.qualities);
        setDetectedServerName(res.bestStream?.serverName || targetLecteur?.nom_serveur || null);

        if (!userPickedQuality && res.qualities.length > 0 && selected !== 'Auto') {
          if (!res.qualities.includes(selected)) {
            const targetH = QUALITY_HEIGHT[selected] || 480;
            const closest = [...res.qualities].sort(
              (a, b) => Math.abs((QUALITY_HEIGHT[a] || 0) - targetH) - Math.abs((QUALITY_HEIGHT[b] || 0) - targetH)
            )[0];
            if (closest) setSelected(closest);
          }
        }
      } catch (err) {
        if ((err as Error)?.name === 'AbortError') return;
      } finally {
        if (!controller.signal.aborted) {
          setIsDetecting(false);
        }
      }
    })();

    return () => controller.abort();
  }, [episode?.key, selectedLang, preferredLecteurId, probeNonce]);

  const detectedSet = useMemo(() => new Set(detectedQualities), [detectedQualities]);

  const visibleOptions = useMemo(() => {
    if (isDetecting || detectedQualities.length === 0) {
      return DOWNLOAD_QUALITY_OPTIONS;
    }
    const filtered = DOWNLOAD_QUALITY_OPTIONS.filter(
      opt =>
        opt.value === 'Auto' ||
        detectedSet.has(opt.value) ||
        (userPickedQuality && opt.value === selected)
    );
    return filtered.length > 1 ? filtered : DOWNLOAD_QUALITY_OPTIONS;
  }, [isDetecting, detectedQualities.length, detectedSet, userPickedQuality, selected]);

  const serverLabel = detectedServerName || targetLecteur?.nom_serveur || '1er lecteur';

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={title}
      className="fixed inset-0 z-[70] flex items-center justify-center p-4 bg-zinc-950/85 backdrop-blur-md"
    >
      <div className="w-full max-w-md bg-zinc-900 border border-zinc-800 rounded-3xl shadow-2xl overflow-hidden">
        <div className="flex items-start justify-between gap-3 px-6 py-4 bg-zinc-950 border-b border-zinc-800">
          <div>
            <h3 className="text-base font-bold text-white">{title}</h3>
            {subtitle && <p className="text-xs text-zinc-400 mt-0.5">{subtitle}</p>}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Fermer"
            className="w-8 h-8 rounded-full bg-zinc-900 border border-zinc-800 text-zinc-400 hover:text-white flex items-center justify-center cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="px-5 pt-4 pb-2 border-b border-zinc-800/80 bg-zinc-950/50">
          <span className="text-[11px] font-semibold text-zinc-400 uppercase tracking-wider block mb-2">
            Langue du téléchargement
          </span>
          <div className="grid grid-cols-2 gap-2">
            {DOWNLOAD_LANGUAGES.map(lang => {
              const isAvailable = allowedLangs.includes(lang);
              const isActive = selectedLang === lang;
              return (
                <button
                  key={lang}
                  type="button"
                  disabled={!isAvailable}
                  onClick={() => isAvailable && setSelectedLang(lang)}
                  title={isAvailable ? `Télécharger en ${lang}` : `${lang} indisponible pour cet épisode`}
                  className={`py-2 px-3 rounded-xl text-xs font-bold border transition-all ${
                    !isAvailable
                      ? 'bg-zinc-950/40 border-zinc-800/60 text-zinc-600 cursor-not-allowed'
                      : isActive
                      ? 'bg-rose-600 border-rose-500 text-white shadow cursor-pointer'
                      : 'bg-zinc-900 border-zinc-800 text-zinc-300 hover:text-white cursor-pointer'
                  }`}
                >
                  {lang}
                  {!isAvailable && <span className="ml-1 font-normal text-[10px]">(indispo)</span>}
                </button>
              );
            })}
          </div>
        </div>

        <div className="px-5 pt-3 pb-5 space-y-2 max-h-[52vh] overflow-y-auto">
          <div className="flex items-center justify-between gap-2 pb-1">
            <span className="text-[11px] font-semibold text-zinc-400 uppercase tracking-wider">
              Qualité vidéo
            </span>
            {episode && (
              <div className="flex items-center gap-1.5">
                {isDetecting ? (
                  <span className="inline-flex items-center gap-1.5 text-[11px] font-semibold text-amber-300">
                    <Loader2 className="w-3 h-3 animate-spin" />
                    <span>Détection sur {serverLabel}…</span>
                  </span>
                ) : (
                  <>
                    <span
                      className={`text-[11px] font-semibold ${
                        detectedQualities.length > 0 ? 'text-emerald-400' : 'text-zinc-400'
                      }`}
                    >
                      {detectedQualities.length > 0 ? `Détecté · ${serverLabel}` : serverLabel}
                    </span>
                    <button
                      type="button"
                      onClick={() => setProbeNonce(n => n + 1)}
                      aria-label="Relancer la détection des qualités"
                      title="Relancer la détection"
                      className="p-1 rounded-md text-zinc-400 hover:text-white hover:bg-zinc-800 cursor-pointer"
                    >
                      <RotateCcw className="w-3 h-3" />
                    </button>
                  </>
                )}
              </div>
            )}
          </div>

          {visibleOptions.map(opt => {
            const isSelected = selected === opt.value;
            const isDetected = opt.value !== 'Auto' && detectedSet.has(opt.value);
            return (
              <button
                key={opt.value}
                type="button"
                onClick={() => {
                  setUserPickedQuality(true);
                  setSelected(opt.value);
                }}
                className={`w-full text-left px-4 py-3 rounded-2xl border transition-all flex items-center justify-between gap-3 cursor-pointer ${
                  isSelected
                    ? 'bg-zinc-800 border-red-500'
                    : 'bg-zinc-950/80 border-zinc-800 hover:border-zinc-700'
                }`}
              >
                <div>
                  <div className="flex items-center gap-2">
                    <span className="text-sm font-bold text-white">{opt.value}</span>
                    {isDetected && (
                      <span className="px-1.5 py-0.5 rounded bg-emerald-500/15 border border-emerald-500/30 text-[10px] font-bold text-emerald-300">
                        Détectée
                      </span>
                    )}
                  </div>
                  <div className="text-xs text-zinc-400">{opt.hint}</div>
                </div>
                <span
                  className={`w-4 h-4 rounded-full border-2 flex items-center justify-center ${
                    isSelected ? 'border-red-500 bg-red-600' : 'border-zinc-700'
                  }`}
                >
                  {isSelected && <span className="w-1.5 h-1.5 rounded-full bg-white" />}
                </span>
              </button>
            );
          })}
        </div>

        <div className="px-6 py-4 bg-zinc-950 border-t border-zinc-800 flex items-center justify-end gap-2.5">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 rounded-xl text-xs font-semibold text-zinc-400 hover:text-white cursor-pointer"
          >
            Annuler
          </button>
          <button
            type="button"
            onClick={() => onConfirm(selected, selectedLang)}
            className="px-5 py-2.5 rounded-xl bg-red-600 hover:bg-red-500 text-white text-xs font-bold flex items-center gap-2 shadow-lg shadow-red-600/30 cursor-pointer"
          >
            <Download className="w-4 h-4" />
            <span>
              Télécharger ({selectedLang} · {selected})
            </span>
          </button>
        </div>
      </div>
    </div>
  );
};
