import React, { useState } from 'react';
import { ANDROID_SOURCE_FILES } from '../data/androidSourceFiles';
import { AndroidFile } from '../types';
import { Code2, Copy, Check, FileCode, ShieldCheck } from 'lucide-react';

export const AndroidCodeExplorer: React.FC = () => {
  const [selectedFile, setSelectedFile] = useState<AndroidFile>(
    ANDROID_SOURCE_FILES.find(f => f.name === 'SupabaseCatalogRepository.kt') || ANDROID_SOURCE_FILES[0]
  );
  const [selectedCategory, setSelectedCategory] = useState<string>('All');
  const [copied, setCopied] = useState(false);

  const categories = ['All', 'Config', 'Data', 'UI', 'SQL', 'Extractor', 'Player', 'Gradle', 'CI/CD'];

  const filteredFiles = selectedCategory === 'All'
    ? ANDROID_SOURCE_FILES
    : ANDROID_SOURCE_FILES.filter(f => f.category === selectedCategory);

  const handleCopy = () => {
    navigator.clipboard.writeText(selectedFile.content);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  const handleDownloadFile = () => {
    const blob = new Blob([selectedFile.content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = selectedFile.name;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-6 pb-16">
      
      {/* Header Info Card */}
      <div className="bg-gradient-to-r from-zinc-900 to-zinc-950 border border-zinc-800 rounded-3xl p-6 md:p-8 shadow-xl flex flex-col md:flex-row items-start md:items-center justify-between gap-6">
        <div className="space-y-2">
          <div className="flex items-center gap-2">
            <span className="bg-red-600 text-white text-xs font-bold px-2.5 py-1 rounded-full uppercase flex items-center gap-1 shadow">
              <Code2 className="w-3.5 h-3.5" /> Code Source Natif Android
            </span>
            <span className="bg-zinc-800 text-zinc-300 text-xs font-semibold px-2.5 py-1 rounded-full border border-zinc-700">
              Kotlin • Jetpack Compose • Supabase • Media3
            </span>
          </div>
          <h2 className="text-2xl md:text-3xl font-black text-white">
            Repository Supabase, Tri Strict & Écrans Compose
          </h2>
          <p className="text-zinc-400 text-sm max-w-2xl">
            Consultez et copiez les fichiers Kotlin pour le regroupement d'épisodes (`titre_serie + saison + episode`), le tri des lecteurs (`actif &gt; mort`, priorité de langue, `nom_serveur`), la recherche intelligente et les écrans Jetpack Compose.
          </p>
        </div>

        <div className="flex items-center gap-2 bg-zinc-950 border border-zinc-800 rounded-2xl p-4 text-xs text-emerald-400">
          <ShieldCheck className="w-5 h-5 shrink-0" />
          <span>Prêt pour `./gradlew assembleDebug`</span>
        </div>
      </div>

      {/* Main IDE Layout */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        
        {/* Sidebar File Tree */}
        <div className="lg:col-span-4 bg-zinc-900 border border-zinc-800 rounded-3xl p-4 space-y-4 shadow-xl">
          <div className="flex items-center justify-between">
            <h3 className="text-sm font-bold text-white uppercase tracking-wider flex items-center gap-2">
              <FileCode className="w-4 h-4 text-red-500" /> Fichiers Kotlin & SQL
            </h3>
            <span className="text-xs bg-zinc-800 text-zinc-400 px-2 py-0.5 rounded-lg">
              {filteredFiles.length} fichiers
            </span>
          </div>

          {/* Category Filter Pills */}
          <div className="flex flex-wrap gap-1.5 pb-2 border-b border-zinc-800">
            {categories.map(cat => (
              <button
                type="button"
                key={cat}
                onClick={() => setSelectedCategory(cat)}
                className={`px-2.5 py-1 rounded-lg text-xs font-medium transition-all ${
                  selectedCategory === cat
                    ? 'bg-red-600 text-white'
                    : 'bg-zinc-950 text-zinc-400 hover:text-white border border-zinc-800'
                }`}
              >
                {cat}
              </button>
            ))}
          </div>

          {/* File list */}
          <div className="space-y-1.5 max-h-[520px] overflow-y-auto pr-1">
            {filteredFiles.map(file => (
              <button
                type="button"
                key={file.path}
                onClick={() => setSelectedFile(file)}
                className={`w-full text-left px-3.5 py-2.5 rounded-xl text-xs font-mono transition-all cursor-pointer flex items-center justify-between ${
                  selectedFile.path === file.path
                    ? 'bg-red-600/20 border border-red-500/50 text-white font-bold'
                    : 'bg-zinc-950/60 border border-zinc-800/80 text-zinc-400 hover:text-white hover:bg-zinc-800/60'
                }`}
              >
                <span className="truncate pr-2">{file.name}</span>
                <span className="text-[10px] bg-zinc-800 text-zinc-400 px-1.5 py-0.5 rounded shrink-0">
                  {file.category}
                </span>
              </button>
            ))}
          </div>
        </div>

        {/* Code Viewer Panel */}
        <div className="lg:col-span-8 bg-zinc-950 border border-zinc-800 rounded-3xl overflow-hidden shadow-2xl flex flex-col">
          
          {/* File Header Bar */}
          <div className="flex flex-wrap items-center justify-between gap-2 px-5 py-3.5 bg-zinc-900 border-b border-zinc-800">
            <div className="flex items-center gap-2 font-mono text-xs text-white truncate max-w-full">
              <span className="w-2.5 h-2.5 rounded-full bg-red-500 inline-block shrink-0" />
              <span className="truncate">{selectedFile.path}</span>
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={handleCopy}
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-white text-xs font-medium transition-all"
              >
                {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
                <span>{copied ? 'Copié !' : 'Copier'}</span>
              </button>

              <button
                type="button"
                onClick={handleDownloadFile}
                className="px-3 py-1.5 rounded-xl bg-red-600 hover:bg-red-500 text-white text-xs font-bold transition-all shadow"
              >
                Télécharger
              </button>
            </div>
          </div>

          {/* Code Content */}
          <div className="p-6 overflow-x-auto max-h-[600px] bg-zinc-950">
            <pre className="text-xs font-mono text-zinc-300 leading-relaxed">
              <code>{selectedFile.content}</code>
            </pre>
          </div>

        </div>

      </div>

    </div>
  );
};
