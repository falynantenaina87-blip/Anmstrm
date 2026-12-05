import test from 'node:test';
import assert from 'node:assert/strict';
import {
  groupSupabaseCatalog,
  sortLecteurs,
  sortEpisodes,
  smartSearchWorks,
  normalizeLanguage
} from './catalogLogic';
import { RawFilmRow, RawLecteurRow, MergedLecteur, GroupedEpisode } from '../types';

test('normalizeLanguage maps variants to canonical codes', () => {
  assert.equal(normalizeLanguage('vf'), 'VF');
  assert.equal(normalizeLanguage('FRENCH'), 'VF');
  assert.equal(normalizeLanguage('MULTI'), 'MULTI');
  assert.equal(normalizeLanguage('truefrench'), 'VFF');
  assert.equal(normalizeLanguage('VFQ'), 'VFQ');
  assert.equal(normalizeLanguage('vostfr'), 'VOSTFR');
  assert.equal(normalizeLanguage('subfrench'), 'VOSTFR');
  assert.equal(normalizeLanguage('vo'), 'VO');
  assert.equal(normalizeLanguage('ENG'), 'VO');
  assert.equal(normalizeLanguage(null), 'Inconnue');
  assert.equal(normalizeLanguage(undefined), 'Inconnue');
});

test('groupSupabaseCatalog handles numeric integer IDs from Supabase and merges readers', () => {
  // Simulates the exact Supabase scenario that previously broke: integer primary/foreign keys
  const rawFilms: RawFilmRow[] = [
    {
      id: 1, // numeric ID
      titre_serie: 'Arcane',
      titre: 'Le pont',
      type: 'serie',
      saison: 1,
      episode: 1,
      langue: 'VF',
      rating: 9.1,
      release_year: 2021
    },
    {
      id: 2, // numeric ID for VOSTFR entry of same episode
      titre_serie: 'Arcane',
      titre: 'The Bridge',
      type: 'serie',
      saison: 1,
      episode: 1,
      langue: 'VOSTFR',
      rating: 9.1,
      release_year: 2021
    }
  ];

  const rawLecteurs: RawLecteurRow[] = [
    {
      id: 101, // numeric ID
      film_id: 1, // matches film 1
      nom_serveur: 'Upstream',
      url_iframe: 'https://upstream.to/embed-xyz',
      statut: 'actif',
      langue: 'VF'
    },
    {
      id: 102,
      film_id: 2, // matches film 2
      nom_serveur: 'SuperVideo',
      url_iframe: 'https://supervideo.tv/e/abc',
      statut: 'actif',
      langue: 'VOSTFR'
    },
    {
      id: 103,
      film_id: 1,
      nom_serveur: 'Doodstream',
      url_iframe: 'https://dood.to/e/123',
      statut: 'mort',
      langue: 'VF'
    }
  ];

  const works = groupSupabaseCatalog(rawFilms, rawLecteurs);
  assert.equal(works.length, 1);

  const work = works[0];
  assert.equal(work.titre_serie, 'Arcane');
  assert.equal(work.episodes.length, 1);

  const ep = work.episodes[0];
  assert.equal(ep.saison, 1);
  assert.equal(ep.episode, 1);
  // Both VF and VOSTFR merged into the same episode
  assert.deepEqual(ep.languages, ['VF', 'VOSTFR']);
  assert.equal(ep.lecteurs.length, 3);

  // Active readers must come before dead readers
  assert.equal(ep.lecteurs[0].statut, 'actif');
  assert.equal(ep.lecteurs[1].statut, 'actif');
  assert.equal(ep.lecteurs[2].statut, 'mort');

  // Among active, VF comes before VOSTFR
  assert.equal(ep.lecteurs[0].langue, 'VF');
  assert.equal(ep.lecteurs[1].langue, 'VOSTFR');
});

test('sortLecteurs orders by actif first, language priority, then nom_serveur', () => {
  const lecteurs: MergedLecteur[] = [
    { id: '1', film_id: '1', nom_serveur: 'Zeta', url_iframe: 'url1', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' },
    { id: '2', film_id: '1', nom_serveur: 'Alpha', url_iframe: 'url2', langue: 'VF', statut: 'mort', qualite: 'HD' },
    { id: '3', film_id: '1', nom_serveur: 'Beta', url_iframe: 'url3', langue: 'VF', statut: 'actif', qualite: 'HD' },
    { id: '4', film_id: '1', nom_serveur: 'Alpha', url_iframe: 'url4', langue: 'VF', statut: 'actif', qualite: 'HD' }
  ];

  const sorted = sortLecteurs(lecteurs);
  // 1st: actif, VF, Alpha
  assert.equal(sorted[0].id, '4');
  // 2nd: actif, VF, Beta
  assert.equal(sorted[1].id, '3');
  // 3rd: actif, VOSTFR, Zeta
  assert.equal(sorted[2].id, '1');
  // 4th: mort, VF, Alpha
  assert.equal(sorted[3].id, '2');
});

test('smartSearchWorks ranks exact title matches first', () => {
  const rawFilms: RawFilmRow[] = [
    { id: '1', titre_serie: 'Inception', type: 'film', rating: 8.8 },
    { id: '2', titre_serie: 'The Incredibles', type: 'film', rating: 8.0 },
    { id: '3', titre_serie: 'Interstellar', type: 'film', rating: 8.7 }
  ];
  const works = groupSupabaseCatalog(rawFilms, []);

  const results = smartSearchWorks(works, 'Inception');
  assert.equal(results.length > 0, true);
  assert.equal(results[0].titre_serie, 'Inception');
});
