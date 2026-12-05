import React, { useState } from 'react';
import { DownloadQuality } from '../types';
import { Download, X } from 'lucide-react';

interface DownloadQualityOption {
  value: DownloadQuality;
  hint: string;
}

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
  initialQuality?: DownloadQuality;
  onClose: () => void;
  onConfirm: (quality: DownloadQuality) => void;
}

export const DownloadQualityModal: React.FC<DownloadQualityModalProps> = ({
  title,
  subtitle,
  initialQuality = '480p',
  onClose,
  onConfirm
}) => {
  const [selected, setSelected] = useState<DownloadQuality>(initialQuality);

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
            className="w-8 h-8 rounded-full bg-zinc-900 border border-zinc-800 text-zinc-400 hover:text-white flex items-center justify-center"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-2 max-h-[60vh] overflow-y-auto">
          {DOWNLOAD_QUALITY_OPTIONS.map(opt => {
            const isSelected = selected === opt.value;
            return (
              <button
                key={opt.value}
                type="button"
                onClick={() => setSelected(opt.value)}
                className={`w-full text-left px-4 py-3 rounded-2xl border transition-all flex items-center justify-between gap-3 ${
                  isSelected
                    ? 'bg-zinc-800 border-red-500'
                    : 'bg-zinc-950/80 border-zinc-800 hover:border-zinc-700'
                }`}
              >
                <div>
                  <div className="text-sm font-bold text-white">{opt.value}</div>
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
            className="px-4 py-2 rounded-xl text-xs font-semibold text-zinc-400 hover:text-white"
          >
            Annuler
          </button>
          <button
            type="button"
            onClick={() => onConfirm(selected)}
            className="px-5 py-2.5 rounded-xl bg-red-600 hover:bg-red-500 text-white text-xs font-bold flex items-center gap-2 shadow-lg shadow-red-600/30"
          >
            <Download className="w-4 h-4" />
            <span>Télécharger ({selected})</span>
          </button>
        </div>
      </div>
    </div>
  );
};
