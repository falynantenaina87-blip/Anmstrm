-- =====================================================================
-- CINEFLOW SUPABASE SCHEMA, INDEXES & RLS POLICIES (Non-destructive)
-- Aligné 100% avec la structure PostgreSQL réelle (public.films & public.lecteurs)
-- =====================================================================

-- 1. Extension non destructive de public.films
ALTER TABLE IF EXISTS public.films
    ADD COLUMN IF NOT EXISTS media_type TEXT DEFAULT 'serie',
    ADD COLUMN IF NOT EXISTS titre TEXT,
    ADD COLUMN IF NOT EXISTS titre_serie TEXT,
    ADD COLUMN IF NOT EXISTS saison INTEGER,
    ADD COLUMN IF NOT EXISTS episode INTEGER,
    ADD COLUMN IF NOT EXISTS code_episode TEXT,
    ADD COLUMN IF NOT EXISTS annee INTEGER,
    ADD COLUMN IF NOT EXISTS slug TEXT,
    ADD COLUMN IF NOT EXISTS cle_tri TEXT,
    ADD COLUMN IF NOT EXISTS tmdb_id TEXT,
    ADD COLUMN IF NOT EXISTS url_source TEXT,
    ADD COLUMN IF NOT EXISTS lastmod TEXT,
    ADD COLUMN IF NOT EXISTS date_ajout TIMESTAMPTZ DEFAULT now();

-- 2. Extension non destructive de public.lecteurs
ALTER TABLE IF EXISTS public.lecteurs
    ADD COLUMN IF NOT EXISTS nom_serveur TEXT,
    ADD COLUMN IF NOT EXISTS fournisseur TEXT,
    ADD COLUMN IF NOT EXISTS langue TEXT,
    ADD COLUMN IF NOT EXISTS url_iframe TEXT,
    ADD COLUMN IF NOT EXISTS statut TEXT DEFAULT 'actif',
    ADD COLUMN IF NOT EXISTS date_verification TIMESTAMPTZ;

-- 3. Index de performance pour regroupement (media_type, titre_serie), tri cle_tri et lecture rapide des lecteurs
CREATE INDEX IF NOT EXISTS idx_films_media_type_cle_tri
    ON public.films (media_type, cle_tri ASC);

CREATE INDEX IF NOT EXISTS idx_films_media_serie_cle_tri
    ON public.films (media_type, titre_serie, cle_tri ASC);

CREATE INDEX IF NOT EXISTS idx_films_cle_tri
    ON public.films (cle_tri ASC);

CREATE INDEX IF NOT EXISTS idx_lecteurs_film_statut_langue
    ON public.lecteurs (film_id, statut, langue, nom_serveur);

-- 4. Activation RLS & Politiques lecture seule publique (Anon Key)
ALTER TABLE public.films ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.lecteurs ENABLE ROW LEVEL SECURITY;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_policies WHERE tablename = 'films' AND policyname = 'Allow public read access on films'
    ) THEN
        CREATE POLICY "Allow public read access on films"
            ON public.films FOR SELECT USING (true);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_policies WHERE tablename = 'lecteurs' AND policyname = 'Allow public read access on lecteurs'
    ) THEN
        CREATE POLICY "Allow public read access on lecteurs"
            ON public.lecteurs FOR SELECT USING (true);
    END IF;
END $$;

-- 5. Vue optimisée "catalogue_series" (1 ligne par série/animé/film au lieu de 454 000 lignes)
-- Permet au téléphone de charger directement la liste des œuvres distinctes avec instantanéité
CREATE OR REPLACE VIEW public.catalogue_series AS
SELECT DISTINCT ON (media_type, COALESCE(titre_serie, titre))
    id,
    media_type,
    COALESCE(titre_serie, titre) AS titre,
    titre_serie,
    saison,
    episode,
    code_episode,
    annee,
    slug,
    cle_tri,
    tmdb_id
FROM public.films
ORDER BY media_type, COALESCE(titre_serie, titre), cle_tri ASC;

-- Accès public pour la clé anon
GRANT SELECT ON public.catalogue_series TO anon, authenticated;

