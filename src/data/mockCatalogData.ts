import { GroupedWork, GroupedEpisode, MergedLecteur } from '../types';

const SAMPLE_HLS_STREAM = 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8';
const SAMPLE_MP4_STREAM = 'https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.mp4';
const SAMPLE_MP4_ALT = 'https://interactive-examples.mdn.mozilla.net/media/cc0-videos/flower.webm';
const SAMPLE_EMBED_STREAM = 'https://supervideo.tv/e/sample-demo';

function makeLecteurs(
  filmId: string,
  prefix: string,
  epIndex: number
): MergedLecteur[] {
  const mp4Url = epIndex % 2 === 0 ? SAMPLE_MP4_ALT : SAMPLE_MP4_STREAM;
  return [
    {
      id: `${prefix}-lec-1`,
      film_id: filmId,
      nom_serveur: 'Serveur 1 · MyTV',
      fournisseur: 'MyTV',
      url_iframe: SAMPLE_HLS_STREAM,
      langue: 'VF',
      statut: 'actif',
      qualite: '1080p FHD'
    },
    {
      id: `${prefix}-lec-2`,
      film_id: filmId,
      nom_serveur: 'Serveur 2 · MOON',
      fournisseur: 'MOON',
      url_iframe: mp4Url,
      langue: 'VF',
      statut: 'actif',
      qualite: '720p HD'
    },
    {
      id: `${prefix}-lec-3`,
      film_id: filmId,
      nom_serveur: 'Serveur 3 · VOE',
      fournisseur: 'VOE',
      url_iframe: SAMPLE_HLS_STREAM,
      langue: 'VOSTFR',
      statut: 'actif',
      qualite: '1080p FHD'
    },
    {
      id: `${prefix}-lec-4`,
      film_id: filmId,
      nom_serveur: 'Serveur 4 · FHD1',
      fournisseur: 'FHD1',
      url_iframe: mp4Url,
      langue: 'VOSTFR',
      statut: 'actif',
      qualite: '480p SD'
    },
    {
      id: `${prefix}-lec-5`,
      film_id: filmId,
      nom_serveur: 'Serveur 5 · Stape',
      fournisseur: 'Stape',
      url_iframe: SAMPLE_EMBED_STREAM,
      langue: 'VOSTFR',
      statut: 'actif',
      qualite: '360p'
    }
  ];
}

function generateEpisodes(
  titreSerie: string,
  workId: string,
  saison: number,
  count: number,
  episodeTitles: string[]
): GroupedEpisode[] {
  const eps: GroupedEpisode[] = [];
  for (let i = 1; i <= count; i++) {
    const sStr = String(saison).padStart(2, '0');
    const eStr = String(i).padStart(2, '0');
    const code = `S${sStr}E${eStr}`;
    const filmId = `${workId}-s${saison}-e${i}`;
    const title = episodeTitles[i - 1] || `Épisode ${i}`;

    eps.push({
      key: `${titreSerie}::s${saison}e${i}`,
      titre_serie: titreSerie,
      saison,
      episode: i,
      code_episode: code,
      cle_tri: `3_anime|${titreSerie.toLowerCase()}|${sStr}|${String(i).padStart(4, '0')}|0000`,
      episode_title: `${titreSerie} — ${code}`,
      synopsis: `${title} — Les protagonistes affrontent de nouveaux défis décisifs dans cet épisode de la saison ${saison}.`,
      duration: '24 min',
      languages: ['VF', 'VOSTFR'],
      lecteurs: makeLecteurs(filmId, `${workId}-s${saison}-e${i}`, i),
      sourceFilmIds: [filmId],
      lecteursLoaded: true
    });
  }
  return eps;
}

export const MOCK_CATALOG_WORKS: GroupedWork[] = [
  {
    id: '100-man-no-inochi',
    titre_serie: '100-man no Inochi no Ue ni Ore wa Tatteiru',
    original_title: "I'm Standing on a Million Lives",
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1578632767115-351597cf2477?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1578632767115-351597cf2477?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Yotsuya Yuusuke ainsi que ses camarades de classe Shindou Iu et Hakozaki Kusue ont été transportés dans un monde étrange et inconnu habité par des créatures mythologiques. Dès leur arrivée, ils rencontrent quelqu'un se faisant appeler le maître du jeu qui leur accorde une quête à durée limitée.",
    release_year: 2020,
    has_explicit_year: true,
    rating: 7.2,
    genres: ['Action', 'Aventure', 'Drame', 'Fantasy', 'Isekai'],
    duration: '24 min',
    tmdb_id: 100147,
    seasons: [1, 2],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 1,
    episodes: [
      ...generateEpisodes('100-man no Inochi no Ue ni Ore wa Tatteiru', '100man', 1, 12, [
        'Des héros peu ordinaires',
        'Cette ville que je déteste tant',
        'Aide-moi',
        'Kahabell de Cortone',
        'Ce que vaut une vie',
        'L’ancien héros et le nouveau labyrinthe',
        'Guerriers des sables',
        'Le corps du dragon',
        'L’éveil du mal',
        'Le temps des choix',
        'La mort avant l’aube',
        "L'été d'un tueur"
      ]),
      ...generateEpisodes('100-man no Inochi no Ue ni Ore wa Tatteiru', '100man', 2, 12, [
        "J'ai failli mourir...",
        'La tribu Zagros',
        'La rébellion de Deak',
        'Le flux de la vie',
        'L’attaque des monstres',
        'Déluge de feu',
        'Le chant des orques',
        'Au-delà de la mort',
        'Le souffle de la bête',
        'L’armée du Nord',
        'Le pacte de sang',
        'Sur un million de vies'
      ])
    ]
  },
  {
    id: 'solo-leveling',
    titre_serie: 'Solo Leveling',
    original_title: 'Ore dake Level Up na Ken',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1607604276583-eef5d076aa5f?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1607604276583-eef5d076aa5f?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Dans un monde où de mystérieux portails relient notre réalité à des donjons remplis de monstres, certains humains ont développé des pouvoirs surnaturels : les Chasseurs. Sung Jinwoo, considéré comme le plus faible de tous les Chasseurs de rang E, découvre un secret qui changera son destin.",
    release_year: 2024,
    has_explicit_year: true,
    rating: 8.8,
    genres: ['Action', 'Aventure', 'Fantasy', 'Surnaturel'],
    duration: '24 min',
    tmdb_id: 127532,
    seasons: [1, 2],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 2,
    episodes: [
      ...generateEpisodes('Solo Leveling', 'sololev', 1, 12, [
        "J'y suis habitué",
        'Si seulement j’avais une seconde chance',
        'C’est comme un jeu vidéo',
        'Il faut que je devienne plus fort',
        'Une bonne affaire',
        'Le vrai début de la chasse',
        'Affrontement meurtrier',
        'C’est frustrant',
        'Vous cachiez vos talents',
        'Ce que j’ai fait de mal',
        'Un chevalier protecteur du trône vide',
        'Arise'
      ]),
      ...generateEpisodes('Solo Leveling', 'sololev', 2, 8, [
        'Tu n’es pas de rang E',
        'L’éveil d’une ombre',
        'Portail rouge',
        'Le froid polaire',
        'Le maître de la meute',
        'L’île de Jeju en alerte',
        'Les ombres du roi',
        'Le retour du monarque'
      ])
    ]
  },
  {
    id: 'demon-slayer',
    titre_serie: 'Demon Slayer: Kimetsu no Yaiba',
    original_title: 'Kimetsu no Yaiba',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1534447677768-be436bb09401?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1534447677768-be436bb09401?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Le Japon, au début du XXe siècle. Tanjiro, un jeune marchand de charbon, mène une vie paisible jusqu'au jour tragique où sa famille est massacrée par un démon. Sa jeune sœur Nezuko, seule survivante, est transformée elle-même en démon.",
    release_year: 2019,
    has_explicit_year: true,
    rating: 8.9,
    genres: ['Action', 'Fantasy', 'Historique', 'Animation'],
    duration: '24 min',
    tmdb_id: 85937,
    seasons: [1, 2, 3, 4],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 3,
    episodes: [
      ...generateEpisodes('Demon Slayer: Kimetsu no Yaiba', 'ds', 1, 12, [
        'Cruauté',
        'Le maître instructeur Sakonji Urokodaki',
        'Épée du pourfendeur',
        'Sélection finale',
        'Mon propre acier',
        'Le pourfendeur accompagné d’un démon',
        'Muzan Kibutsuji',
        'L’odeur du sang envoûtant',
        'Les démons aux balles et aux flèches',
        'Toujours ensemble',
        'La maison aux tambours',
        'Le sanglier montre les crocs'
      ]),
      ...generateEpisodes('Demon Slayer: Kimetsu no Yaiba', 'ds', 2, 11, [
        'Le Pilier de la Flamme Kyojuro Rengoku',
        'Sommeil profond',
        'Si c’était un rêve',
        'Insulte',
        'En avant !',
        'Akaza',
        'Embrase ton cœur',
        'Le Pilier du Son Tengen Uzui',
        'Infiltration au Quartier des Plaisirs',
        'Qu’es-tu donc ?',
        'Ce soir'
      ]),
      ...generateEpisodes('Demon Slayer: Kimetsu no Yaiba', 'ds', 3, 11, [
        'Le rêve de quelqu’un',
        'Le village des forgerons',
        'L’épée de plus de trois cents ans',
        'Merci, Tokito',
        'Épée rouge vif',
        'Tu ne voulais pas devenir un Pilier ?',
        'Les vrais méchants',
        'Le Mu de Muichiro',
        'Le Pilier de la Brume Muichiro Tokito',
        'Le Pilier de l’Amour Mitsuri Kanroji',
        'Les liens qui nous unissent'
      ]),
      ...generateEpisodes('Demon Slayer: Kimetsu no Yaiba', 'ds', 4, 8, [
        'Pour vaincre Muzan Kibutsuji',
        'La douleur du Pilier de l’Eau Giyu Tomioka',
        'L’entraînement de Tanjiro guéri',
        'Rapprochement',
        'Manger des démons',
        'Le plus puissant des pourfendeurs',
        'Gyomei Himejima, le Pilier du Roc',
        'Rassemblement au Château Infini'
      ])
    ]
  },
  {
    id: 'jujutsu-kaisen',
    titre_serie: 'Jujutsu Kaisen',
    original_title: 'Jujutsu Kaisen',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1563089145-599997674d42?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1563089145-599997674d42?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Souffrance, regrets, humiliations... les sentiments négatifs que ressentent les humains deviennent des Fléaux qui menacent le quotidien. Yuji Itadori, un lycéen doté d'une force physique extraordinaire, avale un doigt d'un puissant démon millénaire pour sauver un ami.",
    release_year: 2020,
    has_explicit_year: true,
    rating: 8.8,
    genres: ['Action', 'Fantasy', 'Surnaturel'],
    duration: '24 min',
    tmdb_id: 95479,
    seasons: [1, 2],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 4,
    episodes: [
      ...generateEpisodes('Jujutsu Kaisen', 'jjk', 1, 12, [
        'Ryomen Sukuna',
        'Pour moi-même',
        'La fille d’acier',
        'Naissance de la matrice',
        'Après la pluie',
        'Détermination',
        'Attaque surprise',
        'L’ennui',
        'Petits poissons et retour de bâton',
        'Mutation passive',
        'Étroitesse d’esprit',
        'Pour toi, un jour'
      ]),
      ...generateEpisodes('Jujutsu Kaisen', 'jjk', 2, 12, [
        'Trésor caché',
        'Trésor caché, 2e partie',
        'Trésor caché, 3e partie',
        'Trésor caché, 4e partie',
        'Mort prématurée',
        'C’est ainsi',
        'Festival d’Événements - Éveil',
        'Le drame de Shibuya',
        'Porte close',
        'Pandémonium',
        'Invocation néfaste',
        'Le coup de grâce'
      ])
    ]
  },
  {
    id: 'attack-on-titan',
    titre_serie: 'Attack on Titan',
    original_title: 'Shingeki no Kyojin',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1518709268805-4e9042af9f23?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1518709268805-4e9042af9f23?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Il y a plus d'un siècle, l'humanité a failli être exterminée par des Titans. Les rares survivants ont bâti des cités fortifiées derrière trois immenses murs. Après un siècle de paix, un Titan colossal défonce le mur extérieur.",
    release_year: 2013,
    has_explicit_year: true,
    rating: 9.1,
    genres: ['Action', 'Aventure', 'Animation', 'Drame'],
    duration: '24 min',
    tmdb_id: 1429,
    seasons: [1, 2, 3, 4],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 5,
    episodes: [
      ...generateEpisodes('Attack on Titan', 'aot', 1, 12, [
        'À toi qui vis 2000 ans plus tard',
        'Ce jour-là',
        'Une faible lueur dans le désespoir',
        'La nuit de la cérémonie d’adieu',
        'Première bataille',
        'Le monde qu’elle a vu',
        'Une petite lame',
        'J’entends un battement de cœur',
        'Où se trouve le bras gauche',
        'La réponse',
        'Idole',
        'Blessure'
      ]),
      ...generateEpisodes('Attack on Titan', 'aot', 2, 6, [
        'Le Titan bestial',
        'Je suis rentré',
        'Vers le sud-ouest',
        'La tour d’Utgard',
        'Soldat',
        'Guerrier'
      ])
    ]
  },
  {
    id: 'arcane',
    titre_serie: 'Arcane',
    original_title: 'Arcane: League of Legends',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1618005182384-a83a8bd57fbe?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Au milieu du conflit entre les cités jumelles de Piltover et Zaun, deux sœurs se battent dans les camps opposés d'une guerre entre technologies magiques et croyances incompatibles.",
    release_year: 2021,
    has_explicit_year: true,
    rating: 9.0,
    genres: ['Animation', 'Action', 'Sci-Fi', 'Drame'],
    duration: '42 min',
    tmdb_id: 94605,
    seasons: [1, 2],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 6,
    episodes: [
      ...generateEpisodes('Arcane', 'arcane', 1, 9, [
        'Le pont',
        'Certains mystères ne devraient pas être résolus',
        'La violence pure est nécessaire au changement',
        'Bonne fête du progrès !',
        'Tout le monde veut être mon ennemi',
        'Quand ces murs s’effondreront',
        'Le garçon sauveur',
        'L’huile et l’eau',
        'Le monstre que tu as créé'
      ]),
      ...generateEpisodes('Arcane', 'arcane', 2, 9, [
        'Poids lourd',
        'Regarder le monde brûler',
        'Enfin toi',
        'Peindre la ville en bleu',
        'Fissures',
        'Le message caché',
        'Prétendre que tout va bien',
        'Tuer le maître',
        'La fin d’une ère'
      ])
    ]
  },
  {
    id: 'frieren',
    titre_serie: 'Frieren: Beyond Journey’s End',
    original_title: 'Sousou no Frieren',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1579783900882-c0d3dad7b119?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1579783900882-c0d3dad7b119?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Après une quête de dix ans, le groupe de héros mené par Himmel le Brave a vaincu le Roi Démon. Frieren, magicienne elfe dont l'espérance de vie dépasse le millénaire, prend conscience du caractère éphémère de la vie de ses compagnons.",
    release_year: 2023,
    has_explicit_year: true,
    rating: 9.2,
    genres: ['Aventure', 'Drame', 'Fantasy'],
    duration: '24 min',
    tmdb_id: 209867,
    seasons: [1],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    isNew: true,
    popularRank: 7,
    episodes: generateEpisodes('Frieren: Beyond Journey’s End', 'frieren', 1, 12, [
      'La fin de l’aventure',
      'Ce n’était pas nécessaire',
      'Le sort de meurtre',
      'Le territoire des âmes',
      'Des spectres du passé',
      'Le héros du village',
      'Comme un conte de fées',
      'Frieren la fossoyeuse',
      'Aura la guillotine',
      'Une puissante magicienne',
      'L’hiver des terres du Nord',
      'Une véritable héroïne'
    ])
  },
  {
    id: 'one-piece',
    titre_serie: 'One Piece',
    original_title: 'One Piece',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1509198397868-475647b2a1e5?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1509198397868-475647b2a1e5?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Monkey D. Luffy, un jeune homme dont le corps a acquis les propriétés du caoutchouc après avoir mangé un Fruit du Démon, part en mer à la recherche du légendaire trésor One Piece pour devenir le prochain Roi des Pirates.",
    release_year: 1999,
    has_explicit_year: true,
    rating: 8.9,
    genres: ['Action', 'Aventure', 'Comédie'],
    duration: '24 min',
    tmdb_id: 37854,
    seasons: [1],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 8,
    episodes: generateEpisodes('One Piece', 'op', 1, 10, [
      'Je suis Luffy ! Celui qui deviendra le Roi des Pirates !',
      'Le grand manieur de sabre ! Le chasseur de pirates Roronoa Zoro !',
      'Morgan vs Luffy ! Qui est cette jolie fille mystérieuse ?',
      'Le passé de Luffy ! L’apparition de Shanks le Roux !',
      'La terrifiante puissance mystique ! Le capitaine pirate Baggy le Clown !',
      'Situation désespérée ! Mohji le dresseur de fauves vs Luffy !',
      'Combat acharné ! Zoro le manieur de sabre vs Cabaji l’acrobate !',
      'Qui sortira vainqueur ? L’épreuve de force entre les pouvoirs des Fruits du Démon !',
      'Le menteur vertueux ? Capitaine Usopp !',
      'L’homme le plus étrange du monde ! Jango l’hypnotiseur !'
    ])
  },
  {
    id: '100-meters',
    titre_serie: '100 Meters',
    original_title: '100-Meters',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1461896836934-ffe607ba8211?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1461896836934-ffe607ba8211?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Togashi est né pour courir le 100 mètres. En compétition, tout ce qui compte se résume à une ligne droite de dix secondes où le moindre souffle sépare la victoire de l'oubli.",
    release_year: 2024,
    has_explicit_year: true,
    rating: 7.8,
    genres: ['Sport', 'Drame', 'Tranche de vie'],
    duration: '24 min',
    tmdb_id: 112233,
    seasons: [1],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isNew: true,
    episodes: generateEpisodes('100 Meters', '100m', 1, 8, [
      'Ligne de départ',
      'Dix secondes d’éternité',
      'Faux départ',
      'Le couloir numéro quatre',
      'Vent contraire',
      'Le sprint final',
      'Photo finish',
      'Le record de piste'
    ])
  },
  {
    id: 'chainsaw-man',
    titre_serie: 'Chainsaw Man',
    original_title: 'Chainsaw Man',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1579783902614-a3fb3927b675?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1579783902614-a3fb3927b675?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Denji est un adolescent qui vit dans la misère la plus totale avec son démon-tronçonneuse de compagnie, Pochita. Trahi et laissé pour mort, Denji fusionne avec Pochita et renaît sous les traits de Chainsaw Man.",
    release_year: 2022,
    has_explicit_year: true,
    rating: 8.5,
    genres: ['Action', 'Surnaturel', 'Drame'],
    duration: '24 min',
    tmdb_id: 114410,
    seasons: [1],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isPopular: true,
    popularRank: 9,
    episodes: generateEpisodes('Chainsaw Man', 'csm', 1, 12, [
      'Le chien et la tronçonneuse',
      'Arrivée à Tokyo',
      'Le sauvetage de Miaouss',
      'Sauvetage',
      'Le démon-flingue',
      'Tuez Denji !',
      'Le goût d’un baiser',
      'Fusillade',
      'De Kyoto',
      'Meurtri',
      'Début de la mission',
      'Katana vs Tronçonneuse'
    ])
  },
  {
    id: 'spy-x-family',
    titre_serie: 'Spy x Family',
    original_title: 'Spy x Family',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1534447677768-be436bb09401?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1534447677768-be436bb09401?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Pour mener à bien sa mission d'infiltration, le brillant espion Twilight doit fonder une famille de toutes pièces. Sans le savoir, il adopte une petite fille télépathe et épouse une redoutable tueuse à gages.",
    release_year: 2022,
    has_explicit_year: true,
    rating: 8.6,
    genres: ['Comédie', 'Action', 'Animation'],
    duration: '24 min',
    tmdb_id: 120089,
    seasons: [1, 2],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isNew: true,
    episodes: [
      ...generateEpisodes('Spy x Family', 'sxf', 1, 12, [
        'L’opération Strix',
        'Trouver une femme',
        'Visite chez le tailleur',
        'L’entretien d’admission',
        'Le résultat des admissions',
        'Mission amitié',
        'Le cadet de la cible',
        'Opération de camouflage',
        'Montrez-nous votre amour',
        'Opération esquive',
        'L’étoile Stella',
        'Le parc aux manchots'
      ]),
      ...generateEpisodes('Spy x Family', 'sxf', 2, 8, [
        'Suivre papa et maman',
        'La mission de Bond',
        'Croisière de luxe',
        'Affrontement en haute mer',
        'Les secrets de Yor',
        'Retour au port',
        'Une journée ordinaire',
        'Le grand bal'
      ])
    ]
  },
  {
    id: 'kaiju-no-8',
    titre_serie: 'Kaiju No. 8',
    original_title: 'Kaiju No. 8',
    type: 'anime',
    poster_url: 'https://images.unsplash.com/photo-1579783900882-c0d3dad7b119?w=600&auto=format&fit=crop&q=80',
    backdrop_url: 'https://images.unsplash.com/photo-1579783900882-c0d3dad7b119?w=1280&auto=format&fit=crop&q=80',
    synopsis: "Dans un Japon assailli quotidiennement par des monstres géants appelés Kaiju, Kafka Hibino travaille pour une société de nettoyage spécialisée. Après l'ingestion accidentelle d'une créature parasite, Kafka acquiert le pouvoir de se transformer lui-même en Kaiju.",
    release_year: 2024,
    has_explicit_year: true,
    rating: 8.4,
    genres: ['Action', 'Sci-Fi', 'Animation'],
    duration: '24 min',
    tmdb_id: 157202,
    seasons: [1],
    episodesCached: true,
    availableLanguages: ['VF', 'VOSTFR'],
    isNew: true,
    episodes: generateEpisodes('Kaiju No. 8', 'k8', 1, 12, [
      'L’homme qui est devenu un monstre',
      'Le Kaiju qui a vaincu un Kaiju',
      'Revanche',
      'Test de sélection des Forces de Défense',
      'Infiltration au camp de Tachikawa',
      'Attaque nocturne',
      'Kaiju No. 9',
      'Défense de Sagamihara',
      'L’arme spéciale de Shinomiya',
      'Le secret révélé',
      'La capture de Kafka Hibino',
      'Le devoir d’un soldat'
    ])
  }
];
