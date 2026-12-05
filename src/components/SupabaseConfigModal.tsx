import React, { useEffect, useState } from 'react';
import { X, ShieldCheck, Database, Key, Globe, Check, Film } from 'lucide-react';

interface SupabaseConfigModalProps {
  isOpen: boolean;
  onClose: () => void;
  supabaseUrl: string;
  setSupabaseUrl: (url: string) => void;
  supabaseKey: string;
  setSupabaseKey: (key: string) => void;
  tmdbApiKey: string;
  setTmdbApiKey: (key: string) => void;
  skipExternalMetadata: boolean;
  setSkipExternalMetadata: (skip: boolean) => void;
}

export const SupabaseConfigModal: React.FC<SupabaseConfigModalProps> = ({
  isOpen,
  onClose,
  supabaseUrl,
  setSupabaseUrl,
  supabaseKey,
  setSupabaseKey,
  tmdbApiKey,
  setTmdbApiKey,
  skipExternalMetadata,
  setSkipExternalMetadata
}) => {
  const [draftUrl, setDraftUrl] = useState(supabaseUrl);
  const [draftKey, setDraftKey] = useState(supabaseKey);
  const [draftTmdbKey, setDraftTmdbKey] = useState(tmdbApiKey);
  const [draftSkipMeta, setDraftSkipMeta] = useState(skipExternalMetadata);
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    if (isOpen) {
      setDraftUrl(supabaseUrl);
      setDraftKey(supabaseKey);
      setDraftTmdbKey(tmdbApiKey);
      setDraftSkipMeta(skipExternalMetadata);
      setSaved(false);
    }
  }, [isOpen, supabaseUrl, supabaseKey, tmdbApiKey, skipExternalMetadata]);

  if (!isOpen) return null;

  const handleSave = (e: React.FormEvent) => {
    e.preventDefault();
    setSupabaseUrl(draftUrl.trim());
    setSupabaseKey(draftKey.trim());
    setTmdbApiKey(draftTmdbKey.trim());
    setSkipExternalMetadata(draftSkipMeta);
    setSaved(true);
    setTimeout(() => {
      setSaved(false);
      onClose();
    }, 600);
  };

  return (
    <div role="dialog" aria-modal="true" aria-label="Configuration" className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-zinc-950/80 backdrop-blur-md">
      <div className="relative w-full max-w-lg bg-zinc-900 border border-zinc-800 rounded-3xl overflow-hidden shadow-2xl p-6 md:p-8 space-y-6">
        
        <button
          type="button"
          onClick={onClose}
          aria-label="Fermer la configuration"
          className="absolute top-4 right-4 w-9 h-9 rounded-full bg-zinc-950 border border-zinc-800 text-zinc-400 hover:text-white flex items-center justify-center transition-colors"
        >
          <X className="w-5 h-5" />
        </button>

        <div className="flex items-center gap-3">
          <div className="w-12 h-12 rounded-2xl bg-emerald-600/20 border border-emerald-500/30 flex items-center justify-center text-emerald-400">
            <Database className="w-6 h-6" />
          </div>
          <div>
            <h3 className="text-xl font-bold text-white">Connexion Supabase & Catalogue</h3>
            <p className="text-xs text-zinc-400">Configuration des tables `films` / `lecteurs` et métadonnées</p>
          </div>
        </div>

        <form onSubmit={handleSave} className="space-y-4">
          <div className="space-y-1.5">
            <label className="text-xs font-bold text-zinc-300 uppercase tracking-wider flex items-center gap-1.5">
              <Globe className="w-3.5 h-3.5 text-red-500" /> Supabase Project URL
            </label>
            <input
              type="url"
              value={draftUrl}
              onChange={(e) => setDraftUrl(e.target.value)}
              placeholder="URL de votre projet Supabase"
              className="w-full bg-zinc-950 border border-zinc-800 rounded-xl px-4 py-2.5 text-sm text-white placeholder-zinc-600 focus:outline-none focus:border-red-500"
            />
          </div>

          <div className="space-y-1.5">
            <label className="text-xs font-bold text-zinc-300 uppercase tracking-wider flex items-center gap-1.5">
              <Key className="w-3.5 h-3.5 text-amber-500" /> Supabase Anon Public Key
            </label>
            <input
              type="password"
              value={draftKey}
              onChange={(e) => setDraftKey(e.target.value)}
              placeholder="Clé publique anon Supabase"
              className="w-full bg-zinc-950 border border-zinc-800 rounded-xl px-4 py-2.5 text-sm text-white placeholder-zinc-600 focus:outline-none focus:border-red-500 font-mono"
            />
          </div>

          <label className="flex items-start gap-3 p-3.5 rounded-2xl bg-zinc-950 border border-zinc-800 cursor-pointer hover:border-zinc-700">
            <input
              type="checkbox"
              checked={draftSkipMeta}
              onChange={(e) => setDraftSkipMeta(e.target.checked)}
              className="mt-0.5 h-4 w-4 accent-red-600 rounded"
            />
            <div className="text-xs space-y-0.5">
              <div className="font-bold text-white">Mode léger sans TMDB / AniList</div>
              <p className="text-zinc-400">
                Désactive les appels externes et le chargement lourd d&apos;affiches TMDB/AniList. Recommandé pour parcourir de grandes listes d&apos;animés sans ralentissement.
              </p>
            </div>
          </label>

          {!draftSkipMeta && (
            <div className="space-y-1.5">
              <label className="text-xs font-bold text-zinc-300 uppercase tracking-wider flex items-center gap-1.5">
                <Film className="w-3.5 h-3.5 text-sky-400" /> Clé API TMDB (Optionnelle)
              </label>
              <input
                type="password"
                value={draftTmdbKey}
                onChange={(e) => setDraftTmdbKey(e.target.value)}
                placeholder="Clé API v3 ou Token v4 TMDB (affiches & synopsis)"
                className="w-full bg-zinc-950 border border-zinc-800 rounded-xl px-4 py-2.5 text-sm text-white placeholder-zinc-600 focus:outline-none focus:border-red-500 font-mono"
              />
            </div>
          )}

          <div className="bg-zinc-950/80 border border-zinc-800 rounded-2xl p-4 text-xs text-zinc-400 space-y-2">
            <div className="flex items-center gap-1.5 text-emerald-400 font-semibold">
              <ShieldCheck className="w-4 h-4" /> Sécurité RLS & Catalogue Direct
            </div>
            <p>
              Les fiches et lecteurs proviennent uniquement de vos tables Supabase (`films` et `lecteurs`). Aucune donnée fictive n&apos;est injectée.
            </p>
          </div>

          <div className="flex items-center justify-end gap-3 pt-2">
            <button
              type="button"
              onClick={onClose}
              className="px-5 py-2.5 rounded-xl bg-zinc-800 text-zinc-300 hover:text-white text-sm font-medium transition-colors"
            >
              Annuler
            </button>
            <button
              type="submit"
              className="px-6 py-2.5 rounded-xl bg-red-600 hover:bg-red-500 text-white text-sm font-bold shadow-lg shadow-red-600/30 transition-all flex items-center gap-2"
            >
              {saved ? <Check className="w-4 h-4" /> : null}
              <span>{saved ? 'Enregistré !' : 'Enregistrer la configuration'}</span>
            </button>
          </div>
        </form>

      </div>
    </div>
  );
};
