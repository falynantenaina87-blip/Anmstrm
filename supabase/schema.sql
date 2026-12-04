-- =====================================================================
-- CINEFLOW SUPABASE SCHEMA, INDEXES & RLS POLICIES (Non-destructive)
-- =====================================================================

-- 1. Extension non destructive de public.films
ALTER TABLE IF EXISTS public.films
    ADD COLUMN IF NOT EXISTS titre_serie TEXT,
    ADD COLUMN IF NOT EXISTS titre TEXT,
    ADD COLUMN IF NOT EXISTS original_title TEXT,
    ADD COLUMN IF NOT EXISTS type TEXT DEFAULT 'serie',
    ADD COLUMN IF NOT EXISTS saison INTEGER DEFAULT 1,
    ADD COLUMN IF NOT EXISTS episode INTEGER DEFAULT 1,
    ADD COLUMN IF NOT EXISTS cle_tri INTEGER,
    ADD COLUMN IF NOT EXISTS langue TEXT DEFAULT 'VF',
    ADD COLUMN IF NOT EXISTS poster_url TEXT,
    ADD COLUMN IF NOT EXISTS backdrop_url TEXT,
    ADD COLUMN IF NOT EXISTS synopsis TEXT,
    ADD COLUMN IF NOT EXISTS release_year INTEGER,
    ADD COLUMN IF NOT EXISTS rating DOUBLE PRECISION DEFAULT 0.0,
    ADD COLUMN IF NOT EXISTS genres TEXT[],
    ADD COLUMN IF NOT EXISTS duration TEXT,
    ADD COLUMN IF NOT EXISTS tmdb_id INTEGER;

-- 2. Extension non destructive de public.lecteurs
ALTER TABLE IF EXISTS public.lecteurs
    ADD COLUMN IF NOT EXISTS nom_serveur TEXT,
    ADD COLUMN IF NOT EXISTS url_iframe TEXT,
    ADD COLUMN IF NOT EXISTS langue TEXT,
    ADD COLUMN IF NOT EXISTS statut TEXT DEFAULT 'actif',
    ADD COLUMN IF NOT EXISTS qualite TEXT DEFAULT 'HD';

-- 3. Index de performance pour regroupement, tri et recherche
CREATE INDEX IF NOT EXISTS idx_films_serie_saison_ep
    ON public.films (titre_serie, saison ASC, episode ASC);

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
