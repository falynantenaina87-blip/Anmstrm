import { GroupedWork } from '../types';

export const MOCK_CATALOG: GroupedWork[] = [
  {
    id: 'mock-sintel',
    titre_serie: 'Sintel',
    original_title: 'Sintel: The Durian Open Movie Project',
    type: 'film',
    poster_url: 'https://images.unsplash.com/photo-1578632767115-351597cf2477?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1534447677768-be436bb09401?w=1280&auto=format&fit=crop&q=80',
    synopsis:
      'Une jeune femme solitaire nommée Sintel sauve et apprivoise un petit dragon blessé qu’elle nomme Scales. Lorsqu’un dragon adulte enlève son compagnon, elle entreprend une quête périlleuse et solitaire à travers des terres hostiles.',
    release_year: 2024,
    has_explicit_year: true,
    rating: 4.8,
    genres: ['Animation', 'Fantastique', 'Aventure'],
    duration: '15 min',
    tmdb_id: 45745,
    seasons: [1],
    availableLanguages: ['VF', 'VOSTFR', 'VO'],
    episodes: [
      {
        key: 'sintel-film',
        titre_serie: 'Sintel',
        saison: 1,
        episode: 1,
        code_episode: 'Film',
        cle_tri: '1_film|sintel|000|0000|2024',
        episode_title: 'Sintel — Film Complet',
        synopsis: 'La quête initiatique de Sintel à la recherche de Scales.',
        duration: '15 min',
        languages: ['VF', 'VOSTFR', 'VO'],
        sourceFilmIds: ['mock-sintel-1'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-sintel-1',
            film_id: 'mock-sintel-1',
            nom_serveur: 'Serveur 1 · MediaFlux (HLS)',
            fournisseur: 'MediaFlux',
            url_iframe: 'https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8',
            langue: 'VF',
            statut: 'actif',
            qualite: '1080p'
          },
          {
            id: 'lec-sintel-2',
            film_id: 'mock-sintel-1',
            nom_serveur: 'Serveur 2 · FastCDN (MP4)',
            fournisseur: 'FastCDN',
            url_iframe: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',
            langue: 'VOSTFR',
            statut: 'actif',
            qualite: '720p'
          },
          {
            id: 'lec-sintel-3',
            film_id: 'mock-sintel-1',
            nom_serveur: 'Serveur 3 · Backup (Hors-service)',
            fournisseur: 'Backup',
            url_iframe: 'https://invalid-domain.example/sintel-broken.m3u8',
            langue: 'VF',
            statut: 'mort',
            qualite: 'HD'
          },
          {
            id: 'lec-sintel-4',
            film_id: 'mock-sintel-1',
            nom_serveur: 'Serveur 4 · Original (VO)',
            fournisseur: 'Original',
            url_iframe: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4',
            langue: 'VO',
            statut: 'actif',
            qualite: '1080p'
          }
        ]
      }
    ]
  },
  {
    id: 'mock-tears-of-steel',
    titre_serie: 'Tears of Steel',
    original_title: 'Tears of Steel: VFX Sci-Fi Odyssey',
    type: 'serie',
    poster_url: 'https://images.unsplash.com/photo-1518709268805-4e9042af9f23?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1509198397868-475647b2a1e5?w=1280&auto=format&fit=crop&q=80',
    synopsis:
      'Dans un futur dystopique à Amsterdam, un groupe de scientifiques et de soldats tente de reprogrammer un robot géant pour empêcher la destruction de la civilisation.',
    release_year: 2023,
    has_explicit_year: true,
    rating: 4.6,
    genres: ['Science-Fiction', 'Action', 'Drame'],
    duration: '2 Saisons',
    tmdb_id: 131174,
    seasons: [1, 2],
    availableLanguages: ['VF', 'VOSTFR'],
    episodes: [
      {
        key: 'tos-s01e01',
        titre_serie: 'Tears of Steel',
        saison: 1,
        episode: 1,
        code_episode: 'S01E01',
        cle_tri: '2_serie|tears-of-steel|001|0001|2023',
        episode_title: 'Épisode 1 : Le Réveil de Celia',
        synopsis: 'L’équipe se réunit sur le pont d’Amsterdam pour calibrer le transmetteur neuronal.',
        duration: '12 min',
        languages: ['VF', 'VOSTFR'],
        sourceFilmIds: ['mock-tos-101'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-tos-1',
            film_id: 'mock-tos-101',
            nom_serveur: 'Serveur 1 · Unified Stream (HLS)',
            fournisseur: 'Unified',
            url_iframe: 'https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8',
            langue: 'VF',
            statut: 'actif',
            qualite: '1080p'
          },
          {
            id: 'lec-tos-2',
            film_id: 'mock-tos-101',
            nom_serveur: 'Serveur 2 · Direct (MP4)',
            fournisseur: 'Direct',
            url_iframe: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/TearsOfSteel.mp4',
            langue: 'VOSTFR',
            statut: 'actif',
            qualite: '720p'
          }
        ]
      },
      {
        key: 'tos-s01e02',
        titre_serie: 'Tears of Steel',
        saison: 1,
        episode: 2,
        code_episode: 'S01E02',
        cle_tri: '2_serie|tears-of-steel|001|0002|2023',
        episode_title: 'Épisode 2 : La Fracture Temporelle',
        synopsis: 'La confrontation entre Thom et Celia atteint un point de non-retour.',
        duration: '14 min',
        languages: ['VF', 'VOSTFR'],
        sourceFilmIds: ['mock-tos-102'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-tos-3',
            film_id: 'mock-tos-102',
            nom_serveur: 'Serveur 1 · Unified Stream (HLS)',
            fournisseur: 'Unified',
            url_iframe: 'https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8',
            langue: 'VF',
            statut: 'actif',
            qualite: '1080p'
          }
        ]
      },
      {
        key: 'tos-s02e01',
        titre_serie: 'Tears of Steel',
        saison: 2,
        episode: 1,
        code_episode: 'S02E01',
        cle_tri: '2_serie|tears-of-steel|002|0001|2024',
        episode_title: 'Épisode 1 : Les Cendres d’Amsterdam',
        synopsis: 'Les conséquences de l’activation du faisceau sur l’arche urbaine.',
        duration: '16 min',
        languages: ['VF'],
        sourceFilmIds: ['mock-tos-201'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-tos-4',
            film_id: 'mock-tos-201',
            nom_serveur: 'Serveur 1 · Direct (MP4)',
            fournisseur: 'Direct',
            url_iframe: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/TearsOfSteel.mp4',
            langue: 'VF',
            statut: 'actif',
            qualite: '1080p'
          }
        ]
      }
    ]
  },
  {
    id: 'mock-cyber-chronicles',
    titre_serie: 'Cyber Chronicles: Neo Tokyo',
    original_title: 'Cyber Chronicles: Shinjuku 2088',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1579783902614-a3fb3927b675?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1563089145-599997674d42?w=1280&auto=format&fit=crop&q=80',
    synopsis:
      'Dans les bas-fonds cyberpunk de Neo Tokyo, de jeunes hackers luttent contre une méga-corporation d’IA ayant pris le contrôle des réseaux cérébraux.',
    release_year: 2024,
    has_explicit_year: true,
    rating: 4.9,
    genres: ['Animation', 'Cyberpunk', 'Action', 'Thriller'],
    duration: 'Saison 1',
    tmdb_id: 85937,
    seasons: [1],
    availableLanguages: ['VOSTFR', 'VF'],
    episodes: [
      {
        key: 'cyber-s01e01',
        titre_serie: 'Cyber Chronicles: Neo Tokyo',
        saison: 1,
        episode: 1,
        code_episode: 'S01E01',
        cle_tri: '3_anime|cyber-chronicles|001|0001|2024',
        episode_title: 'Épisode 1 : Protocole Fantôme',
        synopsis: 'Ren rencontre une mystérieuse coursière de données porteuse d’une clé de chiffrement quantique.',
        duration: '10 min',
        languages: ['VOSTFR', 'VF'],
        sourceFilmIds: ['mock-cyber-101'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-cyber-1',
            film_id: 'mock-cyber-101',
            nom_serveur: 'Serveur 1 · Mux HLS (Adaptatif)',
            fournisseur: 'Mux',
            url_iframe: 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8',
            langue: 'VOSTFR',
            statut: 'actif',
            qualite: '1080p'
          },
          {
            id: 'lec-cyber-2',
            film_id: 'mock-cyber-101',
            nom_serveur: 'Serveur 2 · Direct (MP4)',
            fournisseur: 'Direct',
            url_iframe: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',
            langue: 'VF',
            statut: 'actif',
            qualite: '720p'
          }
        ]
      },
      {
        key: 'cyber-s01e02',
        titre_serie: 'Cyber Chronicles: Neo Tokyo',
        saison: 1,
        episode: 2,
        code_episode: 'S01E02',
        cle_tri: '3_anime|cyber-chronicles|001|0002|2024',
        episode_title: 'Épisode 2 : Ligne de Faille',
        synopsis: 'La traque s’intensifie dans le secteur souterrain de Shibuya.',
        duration: '10 min',
        languages: ['VOSTFR', 'VF'],
        sourceFilmIds: ['mock-cyber-102'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-cyber-3',
            film_id: 'mock-cyber-102',
            nom_serveur: 'Serveur 1 · Mux HLS',
            fournisseur: 'Mux',
            url_iframe: 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8',
            langue: 'VOSTFR',
            statut: 'actif',
            qualite: '1080p'
          }
        ]
      }
    ]
  },
  {
    id: 'mock-big-buck-bunny',
    titre_serie: 'Big Buck Bunny',
    original_title: 'Big Buck Bunny: Peach Project',
    type: 'film',
    poster_url: 'https://images.unsplash.com/photo-1535268647677-300dbf3d78d1?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1470240731273-7821a6eeb6bd?w=1280&auto=format&fit=crop&q=80',
    synopsis:
      'Un grand lapin au grand cœur décide de donner une leçon à trois rongeurs farceurs de la forêt qui tyrannisent les papillons et les petits animaux.',
    release_year: 2022,
    has_explicit_year: true,
    rating: 4.7,
    genres: ['Animation', 'Comédie', 'Famille'],
    duration: '10 min',
    tmdb_id: 10378,
    seasons: [1],
    availableLanguages: ['VF', 'VO'],
    episodes: [
      {
        key: 'bunny-film',
        titre_serie: 'Big Buck Bunny',
        saison: 1,
        episode: 1,
        code_episode: 'Film',
        cle_tri: '1_film|big-buck-bunny|000|0000|2022',
        episode_title: 'Big Buck Bunny — Court-Métrage',
        synopsis: 'La vengeance amusante et ingénieuse de Big Buck Bunny contre les garnements de la forêt.',
        duration: '10 min',
        languages: ['VF', 'VO'],
        sourceFilmIds: ['mock-bunny-1'],
        lecteursLoaded: true,
        lecteurs: [
          {
            id: 'lec-bunny-1',
            film_id: 'mock-bunny-1',
            nom_serveur: 'Serveur 1 · Mux HLS (Flux direct)',
            fournisseur: 'Mux',
            url_iframe: 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8',
            langue: 'VF',
            statut: 'actif',
            qualite: '1080p'
          },
          {
            id: 'lec-bunny-2',
            film_id: 'mock-bunny-1',
            nom_serveur: 'Serveur 2 · Google Storage (MP4 direct)',
            fournisseur: 'Storage',
            url_iframe: 'https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4',
            langue: 'VO',
            statut: 'actif',
            qualite: '720p'
          }
        ]
      }
    ]
  }
];
