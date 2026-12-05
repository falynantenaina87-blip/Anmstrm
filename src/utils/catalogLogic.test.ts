import test from 'node:test';
import assert from 'node:assert/strict';
import {
  groupSupabaseCatalog,
  sortLecteurs,
  smartSearchWorks,
  normalizeLanguage,
  normalizeImageUrl
} from './catalogLogic';
import { RawFilmRow, RawLecteurRow, MergedLecteur } from '../types';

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

test('normalizeImageUrl handles relative TMDB paths and protocol-relative URLs', () => {
  assert.equal(normalizeImageUrl('/poster123.jpg', false), 'https://image.tmdb.org/t/p/w500/poster123.jpg');
  assert.equal(normalizeImageUrl('/backdrop456.jpg', true), 'https://image.tmdb.org/t/p/w1280/backdrop456.jpg');
  assert.equal(normalizeImageUrl('//cdn.example.com/a.jpg', false), 'https://cdn.example.com/a.jpg');
  assert.equal(normalizeImageUrl('null', false), '');
});

test('groupSupabaseCatalog merges metadata across rows and normalizes stream URLs and null statuses', () => {
  const rawFilms: RawFilmRow[] = [
    {
      id: 1,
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
      id: 2,
      titre_serie: 'Arcane',
      titre: 'The Bridge',
      type: 'serie',
      saison: 1,
      episode: 1,
      langue: 'VOSTFR',
      poster_url: '/arcane.jpg',
      tmdb_id: 94605,
      rating: 8.5,
      release_year: 2021
    }
  ];

  const rawLecteurs: RawLecteurRow[] = [
    {
      id: 101,
      film_id: 1,
      nom_serveur: 'Sibnet',
      url_iframe: '//video.sibnet.ru/shell.php?videoid=123',
      statut: null, // null should default to actif
      langue: 'VF'
    },
    {
      id: 102,
      film_id: 2,
      nom_serveur: 'SuperVideo',
      url_iframe: 'https://supervideo.tv/e/abc',
      statut: 'OK',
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
  // Poster and tmdb_id merged from second row even though first row had higher rating
  assert.equal(work.poster_url, 'https://image.tmdb.org/t/p/w500/arcane.jpg');
  assert.equal(work.tmdb_id, 94605);
  assert.equal(work.episodes.length, 1);

  const ep = work.episodes[0];
  assert.deepEqual(ep.languages, ['VF', 'VOSTFR']);
  assert.equal(ep.lecteurs.length, 3);

  // Active readers (including null and OK) come before mort
  assert.equal(ep.lecteurs[0].statut, 'actif');
  assert.equal(ep.lecteurs[0].url_iframe, 'https://video.sibnet.ru/shell.php?videoid=123');
  assert.equal(ep.lecteurs[1].statut, 'actif');
  assert.equal(ep.lecteurs[2].statut, 'mort');
});

test('sortLecteurs orders by actif first, language priority, then nom_serveur', () => {
  const lecteurs: MergedLecteur[] = [
    { id: '1', film_id: '1', nom_serveur: 'Zeta', url_iframe: 'url1', langue: 'VOSTFR', statut: 'actif', qualite: 'HD' },
    { id: '2', film_id: '1', nom_serveur: 'Alpha', url_iframe: 'url2', langue: 'VF', statut: 'mort', qualite: 'HD' },
    { id: '3', film_id: '1', nom_serveur: 'Beta', url_iframe: 'url3', langue: 'VF', statut: 'actif', qualite: 'HD' },
    { id: '4', film_id: '1', nom_serveur: 'Alpha', url_iframe: 'url4', langue: 'VF', statut: 'actif', qualite: 'HD' }
  ];

  const sorted = sortLecteurs(lecteurs);
  assert.equal(sorted[0].id, '4');
  assert.equal(sorted[1].id, '3');
  assert.equal(sorted[2].id, '1');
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
