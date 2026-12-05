package com.cineflow.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cineflow.app.data.SupabaseManager
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.model.ConnectionHealth
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.ServiceCheckResult
import com.cineflow.app.data.model.ServiceStatus
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.data.repository.SupabaseCatalogRepository
import com.cineflow.app.extractor.WebViewStreamExtractor
import com.cineflow.app.player.ExoPlayerActivity
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.screens.DownloadsScreen
import com.cineflow.app.ui.screens.SeriesDetailScreen
import com.cineflow.app.ui.screens.ServerSelectionScreen
import com.cineflow.app.worker.CineFlowDownloadService
import com.cineflow.app.worker.DownloadQueueManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CineFlowDownloadService.ensureNotificationChannel(this)
        enableEdgeToEdge()
        setContent {
            CineFlowApp()
        }
    }
}

@Composable
private fun CineFlowApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { SupabaseCatalogRepository() }
    val extractor = remember { WebViewStreamExtractor(context) }
    val downloadQueueManager = remember { DownloadQueueManager(context) }
    val downloadDao = remember { AppDatabase.getDatabase(context).downloadDao() }

    val downloads by downloadDao.getAllDownloads().collectAsState(initial = emptyList())
    val downloadedKeys = remember(downloads) {
        downloads.filter { it.status == DownloadStatus.COMPLETED.name }.map { it.id }.toSet()
    }

    val prefs = remember { context.getSharedPreferences("cineflow_prefs", Context.MODE_PRIVATE) }
    var isListView by remember { mutableStateOf(prefs.getBoolean("list_view", false)) }
    var disableTmdb by remember { mutableStateOf(prefs.getBoolean("disable_tmdb", false)) }

    LaunchedEffect(disableTmdb) {
        repository.enableExternalMetadata = !disableTmdb
        prefs.edit().putBoolean("disable_tmdb", disableTmdb).apply()
    }
    LaunchedEffect(isListView) {
        prefs.edit().putBoolean("list_view", isListView).apply()
    }

    var activeTab by remember { mutableStateOf("catalog") }
    var catalog by remember { mutableStateOf<List<GroupedWork>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var offsetsByType by remember { mutableStateOf(mapOf("film" to 0, "serie" to 0, "anime" to 0)) }
    var hasMoreByType by remember { mutableStateOf(mapOf("film" to false, "serie" to false, "anime" to false)) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var connectionHealth by remember { mutableStateOf(ConnectionHealth()) }

    var searchQuery by remember { mutableStateOf("") }
    var selectedTypeFilter by remember { mutableStateOf("tout") }
    var searchResults by remember { mutableStateOf<List<GroupedWork>?>(null) }
    var isSearchingRemote by remember { mutableStateOf(false) }

    var selectedWork by remember { mutableStateOf<GroupedWork?>(null) }
    var selectedEpisode by remember { mutableStateOf<GroupedEpisode?>(null) }
    var isLoadingLecteurs by remember { mutableStateOf(false) }

    var isExtracting by remember { mutableStateOf(false) }
    var extractionJob by remember { mutableStateOf<Job?>(null) }
    var pendingWebContext by remember { mutableStateOf<Triple<GroupedWork, GroupedEpisode, ResolvedLecteur>?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    var currentPlayingWork by remember { mutableStateOf<GroupedWork?>(null) }
    var currentPlayingEpisode by remember { mutableStateOf<GroupedEpisode?>(null) }

    lateinit var launchEpisodePlayback: (GroupedWork, GroupedEpisode, ResolvedLecteur) -> Unit

    val playerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val work = currentPlayingWork ?: return@rememberLauncherForActivityResult
            val currentEp = currentPlayingEpisode ?: return@rememberLauncherForActivityResult
            val idx = work.episodes.indexOfFirst { it.key == currentEp.key }
            val nextEp = work.episodes.getOrNull(idx + 1) ?: return@rememberLauncherForActivityResult
            scope.launch {
                val hydratedEp = if (nextEp.lecteursLoaded) nextEp else repository.fetchLecteursForEpisode(nextEp)
                val nextLecteur = hydratedEp.lecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF }
                    ?: hydratedEp.lecteurs.firstOrNull()
                if (nextLecteur != null) {
                    selectedEpisode = hydratedEp
                    launchEpisodePlayback(work, hydratedEp, nextLecteur)
                }
            }
        }
    }

    fun openPlayerIntent(
        work: GroupedWork,
        episode: GroupedEpisode,
        streamUrl: String,
        iframeUrl: String,
        referer: String,
        userAgent: String,
        origin: String,
        cookie: String,
        useWebPlayer: Boolean,
        activeServerId: String = ""
    ) {
        currentPlayingWork = work
        currentPlayingEpisode = episode
        val hasNext = work.episodes.indexOfFirst { it.key == episode.key }
            .let { idx -> idx >= 0 && idx + 1 < work.episodes.size }

        val activeServers = episode.lecteurs
            .filter { it.statut == StatutLecteur.ACTIF && it.urlIframe.isNotBlank() }
            .take(20)
        val serversJson = runCatching { Json.encodeToString(activeServers) }.getOrDefault("")

        val intent = Intent(context, ExoPlayerActivity::class.java).apply {
            putExtra("EXTRA_EPISODE_KEY", episode.key)
            putExtra("EXTRA_TITLE", "${work.titreSerie} • S${episode.saison} Ép.${episode.episode}")
            putExtra("EXTRA_VIDEO_URL", streamUrl)
            putExtra("EXTRA_IFRAME_URL", iframeUrl)
            putExtra("EXTRA_REFERER", referer)
            putExtra("EXTRA_USER_AGENT", userAgent)
            putExtra("EXTRA_ORIGIN", origin)
            putExtra("EXTRA_COOKIE", cookie)
            putExtra("EXTRA_HAS_NEXT", hasNext)
            putExtra("EXTRA_IS_OFFLINE", false)
            putExtra("EXTRA_USE_WEB_PLAYER", useWebPlayer)
            putExtra("EXTRA_ACTIVE_SERVER_ID", activeServerId)
            putExtra("EXTRA_SERVERS_JSON", serversJson)
        }
        runCatching {
            playerLauncher.launch(intent)
        }.onFailure { err ->
            runCatching {
                context.startActivity(intent)
            }.onFailure { fallbackErr ->
                val msg = fallbackErr.localizedMessage ?: err.localizedMessage ?: "Erreur d'ouverture du lecteur."
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    launchEpisodePlayback = { work, episode, lecteur ->
        extractionJob?.cancel()
        isExtracting = false
        pendingWebContext = null
        val cleanUrl = extractor.normalizeUrl(lecteur.urlIframe)
        if (cleanUrl.isBlank()) {
            Toast.makeText(
                context,
                "Aucune source vidéo disponible pour cet épisode.",
                Toast.LENGTH_SHORT
            ).show()
        } else if (extractor.isDirectMediaUrl(cleanUrl)) {
            openPlayerIntent(
                work = work,
                episode = episode,
                streamUrl = cleanUrl,
                iframeUrl = cleanUrl,
                referer = cleanUrl,
                userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                origin = "",
                cookie = "",
                useWebPlayer = false,
                activeServerId = lecteur.id
            )
        } else {
            // Exécuter directement l'iframe dans le lecteur WebView verrouillé (zéro extraction en arrière-plan)
            openPlayerIntent(
                work = work,
                episode = episode,
                streamUrl = "",
                iframeUrl = cleanUrl,
                referer = cleanUrl,
                userAgent = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                origin = "",
                cookie = "",
                useWebPlayer = true,
                activeServerId = lecteur.id
            )
        }
    }

    fun loadCatalog() {
        scope.launch {
            isLoading = true
            catalogError = null
            connectionHealth = ConnectionHealth()
            val healthDeferred = async { repository.checkConnections() }

            // 1. Chargement instantané depuis le cache local Room SQLite (0 ms, 0 Mo de RAM supplémentaire)
            val cached = repository.loadFromRoom(context, selectedTypeFilter, limit = 50, offset = 0)
            if (cached.isNotEmpty()) {
                catalog = cached.distinctBy { it.id }
                isLoading = false
            }

            if (!SupabaseManager.isConfigured) {
                connectionHealth = healthDeferred.await()
                if (cached.isEmpty()) {
                    catalogError = "Connexion Supabase non configurée (SUPABASE_URL / SUPABASE_ANON_KEY)."
                }
                isLoading = false
                return@launch
            }

            // 2. Synchronisation en tâche de fond avec Supabase et écriture dans Room
            runCatching {
                repository.fetchInitialBalancedCatalog(perTypeLimit = 300)
            }.onSuccess { balanced ->
                repository.syncBatchToRoom(context, balanced.works)
                val fresh = repository.loadFromRoom(context, selectedTypeFilter, limit = 50, offset = 0)
                catalog = (if (fresh.isNotEmpty()) fresh else balanced.works).distinctBy { it.id }
                offsetsByType = balanced.offsetsByType
                hasMoreByType = balanced.hasMoreByType
            }.onFailure { err ->
                if (catalog.isEmpty()) {
                    catalogError = err.localizedMessage ?: "Impossible de charger le catalogue."
                }
            }
            connectionHealth = healthDeferred.await()
            isLoading = false
        }
    }

    fun loadMoreCatalog() {
        if (isLoadingMore) return
        scope.launch {
            isLoadingMore = true
            val existingIds = catalog.map { it.id }.toSet()
            val currentCount = catalog.size

            // 1. Lire d'abord la tranche suivante dans la base locale Room en filtrant les doublons
            val localNext = repository.loadFromRoom(
                context = context,
                mediaType = selectedTypeFilter,
                limit = 50,
                offset = currentCount
            ).filter { !existingIds.contains(it.id) }

            if (localNext.isNotEmpty()) {
                catalog = (catalog + localNext).distinctBy { it.id }
                isLoadingMore = false
                return@launch
            }

            // 2. Sinon, interroger la page suivante sur Supabase
            if (!SupabaseManager.isConfigured) {
                isLoadingMore = false
                return@launch
            }

            val targetTypes = if (selectedTypeFilter == "tout") {
                listOf("film", "serie", "anime").filter { hasMoreByType[it] == true }
            } else {
                listOf(selectedTypeFilter).filter { hasMoreByType[it] == true }
            }
            if (targetTypes.isNotEmpty()) {
                runCatching {
                    val fetched = targetTypes.map { t ->
                        t to async {
                            repository.fetchCatalogPageForType(
                                mediaType = t,
                                offset = offsetsByType[t] ?: 0,
                                pageSize = 300
                            )
                        }
                    }.map { (t, def) -> t to def.await() }

                    val incomingWorks = fetched.flatMap { it.second.works }
                    repository.syncBatchToRoom(context, incomingWorks)
                    val freshFromRoom = repository.loadFromRoom(
                        context = context,
                        mediaType = selectedTypeFilter,
                        limit = 50,
                        offset = currentCount
                    ).filter { !existingIds.contains(it.id) }
                    val nextAdditions = freshFromRoom.ifEmpty { incomingWorks }
                    catalog = (catalog + nextAdditions).distinctBy { it.id }
                    offsetsByType = offsetsByType + fetched.associate { (t, p) -> t to p.nextOffset }
                    hasMoreByType = hasMoreByType + fetched.associate { (t, p) -> t to p.hasMore }
                }
            }
            isLoadingMore = false
        }
    }

    fun updateWorkInCatalog(updated: GroupedWork) {
        if (selectedWork?.id == updated.id) {
            selectedWork = updated
        }
    }

    fun refreshEpisodeLecteurs(workId: String, ep: GroupedEpisode) {
        scope.launch {
            isLoadingLecteurs = true
            runCatching {
                repository.fetchLecteursForEpisode(ep)
            }.onSuccess { hydratedEp ->
                selectedWork = selectedWork?.let { w ->
                    if (w.id != workId) w
                    else w.copy(episodes = w.episodes.map { if (it.key == hydratedEp.key) hydratedEp else it })
                }
                if (selectedEpisode?.key == hydratedEp.key) {
                    selectedEpisode = hydratedEp
                }
            }
            isLoadingLecteurs = false
        }
    }

    LaunchedEffect(Unit) {
        loadCatalog()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Recherche instantanée dans SQLite local + enrichissement distant avec Supabase
    LaunchedEffect(searchQuery, selectedTypeFilter) {
        val q = searchQuery.trim()
        if (q.isBlank()) {
            searchResults = null
            isSearchingRemote = false
            return@LaunchedEffect
        }

        // 1. Recherche instantanée dans SQLite local (Room) -> 0 ms, trouve les animés en N immédiatement
        val localMatch = repository.searchRoom(context, q, selectedTypeFilter)
        searchResults = localMatch

        // 2. Recherche distante en tâche de fond sur Supabase pour enrichir avec les résultats distants
        if (SupabaseManager.isConfigured) {
            delay(300)
            isSearchingRemote = true
            runCatching {
                repository.searchCatalogRemote(q)
            }.onSuccess { remoteWorks ->
                if (remoteWorks.isNotEmpty()) {
                    repository.syncBatchToRoom(context, remoteWorks)
                    val updatedLocal = repository.searchRoom(context, q, selectedTypeFilter)
                    searchResults = if (updatedLocal.isNotEmpty()) updatedLocal else remoteWorks
                }
            }
            isSearchingRemote = false
        }
    }

    BackHandler(enabled = isExtracting || selectedEpisode != null || selectedWork != null) {
        when {
            isExtracting -> {
                extractionJob?.cancel()
                isExtracting = false
                pendingWebContext = null
            }
            selectedEpisode != null -> selectedEpisode = null
            selectedWork != null -> selectedWork = null
        }
    }

    val darkColors = darkColorScheme(
        primary = Color(0xFFDC2626),
        background = Color(0xFF09090B),
        surface = Color(0xFF18181B),
        onPrimary = Color.White,
        onBackground = Color.White,
        onSurface = Color.White
    )

    MaterialTheme(colorScheme = darkColors) {
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF09090B))) {
            val activeWork = selectedWork
            val activeEpisode = selectedEpisode

            when {
                activeWork != null && activeEpisode != null -> {
                    val seasonEpisodes = activeWork.episodes.filter { it.saison == activeEpisode.saison }
                    ServerSelectionScreen(
                        episode = activeEpisode,
                        seasonEpisodes = seasonEpisodes,
                        isLoadingLecteurs = isLoadingLecteurs,
                        onRefreshLecteurs = { refreshEpisodeLecteurs(activeWork.id, activeEpisode) },
                        onBack = { selectedEpisode = null },
                        onPlayStream = { lecteur ->
                            launchEpisodePlayback(activeWork, activeEpisode, lecteur)
                        },
                        onDownloadEpisode = { lecteur, quality ->
                            downloadQueueManager.enqueueEpisode(activeWork, activeEpisode, lecteur, quality)
                            Toast.makeText(context, "Téléchargement ajouté (${quality.label})", Toast.LENGTH_SHORT).show()
                        },
                        onBatchDownloadSeason = { episodes, lang, quality ->
                            downloadQueueManager.enqueueSeasonBatch(activeWork, episodes, lang, quality)
                            Toast.makeText(context, "${episodes.size} épisodes ajoutés (${quality.label})", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                activeWork != null -> {
                    SeriesDetailScreen(
                        work = activeWork,
                        downloadedEpisodeKeys = downloadedKeys,
                        onBack = { selectedWork = null },
                        onSelectEpisode = { episode ->
                            selectedEpisode = episode
                            if (!episode.lecteursLoaded) {
                                refreshEpisodeLecteurs(activeWork.id, episode)
                            }
                        },
                        onSeasonSelected = { season ->
                            scope.launch {
                                val updated = repository.hydrateSeasonLecteurs(activeWork, season)
                                if (updated != activeWork) {
                                    updateWorkInCatalog(updated)
                                }
                            }
                        },
                        onDownloadSeasonBatch = { _, episodes, quality ->
                            downloadQueueManager.enqueueSeasonBatch(activeWork, episodes, null, quality)
                            Toast.makeText(context, "${episodes.size} épisodes ajoutés (${quality.label})", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                else -> {
                    Scaffold(
                        containerColor = Color(0xFF09090B),
                        bottomBar = {
                            NavigationBar(containerColor = Color(0xFF121215)) {
                                NavigationBarItem(
                                    selected = activeTab == "catalog",
                                    onClick = { activeTab = "catalog" },
                                    icon = { Icon(CineFlowIcons.Movie, contentDescription = null) },
                                    label = { Text("Catalogue") },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color(0xFFEF4444),
                                        selectedTextColor = Color.White,
                                        indicatorColor = Color(0xFF27272A)
                                    )
                                )
                                NavigationBarItem(
                                    selected = activeTab == "downloads",
                                    onClick = { activeTab = "downloads" },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                val activeDl = downloads.count {
                                                    it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.QUEUED.name
                                                }
                                                if (activeDl > 0) {
                                                    Badge { Text("$activeDl") }
                                                }
                                            }
                                        ) {
                                            Icon(CineFlowIcons.Download, contentDescription = null)
                                        }
                                    },
                                    label = { Text("Téléchargements") },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color(0xFFEF4444),
                                        selectedTextColor = Color.White,
                                        indicatorColor = Color(0xFF27272A)
                                    )
                                )
                            }
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                            if (activeTab == "downloads") {
                                DownloadsScreen(
                                    downloads = downloads,
                                    onPlayOffline = { item ->
                                        val intent = Intent(context, ExoPlayerActivity::class.java).apply {
                                            putExtra("EXTRA_EPISODE_KEY", item.id)
                                            putExtra("EXTRA_TITLE", "${item.title} • S${item.seasonNumber} Ép.${item.episodeNumber}")
                                            putExtra("EXTRA_VIDEO_URL", item.streamUrl.ifBlank { item.localFilePath })
                                            putExtra("EXTRA_IFRAME_URL", item.iframeUrl)
                                            putExtra("EXTRA_REFERER", item.referer)
                                            putExtra("EXTRA_USER_AGENT", item.userAgent.ifBlank { "CineFlow-Android/1.0" })
                                            putExtra("EXTRA_ORIGIN", item.origin)
                                            putExtra("EXTRA_COOKIE", item.cookie)
                                            putExtra("EXTRA_HAS_NEXT", false)
                                            putExtra("EXTRA_IS_OFFLINE", true)
                                        }
                                        runCatching {
                                            context.startActivity(intent)
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "Impossible d'ouvrir le lecteur hors-ligne.",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    },
                                    onPause = { downloadQueueManager.pauseDownload(it) },
                                    onResume = { downloadQueueManager.resumeDownload(it) },
                                    onDelete = { downloadQueueManager.deleteDownload(it) }
                                )
                            } else {
                                val displayedWorks = remember(catalog, searchResults, searchQuery, selectedTypeFilter) {
                                    if (searchQuery.isNotBlank()) {
                                        searchResults ?: emptyList()
                                    } else {
                                        if (selectedTypeFilter == "tout") catalog
                                        else catalog.filter { it.type.equals(selectedTypeFilter, ignoreCase = true) }
                                    }
                                }

                                val hasMoreForFilter = if (selectedTypeFilter == "tout") {
                                    hasMoreByType.values.any { it }
                                } else {
                                    hasMoreByType[selectedTypeFilter] == true
                                }

                                CatalogHomeContent(
                                    works = displayedWorks,
                                    repository = repository,
                                    isListView = isListView,
                                    onToggleListView = { isListView = !isListView },
                                    disableTmdb = disableTmdb,
                                    onToggleDisableTmdb = { disableTmdb = !disableTmdb },
                                    isLoading = isLoading,
                                    isLoadingMore = isLoadingMore,
                                    isSearchingRemote = isSearchingRemote,
                                    hasMore = hasMoreForFilter && searchQuery.isBlank(),
                                    onLoadMore = { loadMoreCatalog() },
                                    connectionHealth = connectionHealth,
                                    error = catalogError,
                                    searchQuery = searchQuery,
                                    onSearchChange = { searchQuery = it },
                                    selectedType = selectedTypeFilter,
                                    onTypeSelect = { newType ->
                                        selectedTypeFilter = newType
                                        scope.launch {
                                            val fromRoom = repository.loadFromRoom(context, newType, limit = 50, offset = 0)
                                            if (fromRoom.isNotEmpty()) {
                                                catalog = fromRoom.distinctBy { it.id }
                                            } else if (SupabaseManager.isConfigured) {
                                                loadCatalog()
                                            }
                                        }
                                    },
                                    onRetry = { loadCatalog() },
                                    onWorkClick = { work ->
                                        selectedWork = work
                                        scope.launch {
                                            val hydrated = repository.hydrateWorkEpisodes(work)
                                            if (selectedWork?.id == hydrated.id) {
                                                selectedWork = hydrated
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (isExtracting) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xAA000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = Color(0xFF18181B),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .padding(24.dp)
                            .border(1.dp, Color(0xFF27272A), RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = Color(0xFFDC2626))
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "Préparation de la lecture…",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pendingWebContext?.let { (w, ep, lec) ->
                                    val directIframe = extractor.normalizeUrl(lec.urlIframe)
                                    if (directIframe.isNotBlank()) {
                                        Button(
                                            onClick = {
                                                extractionJob?.cancel()
                                                isExtracting = false
                                                pendingWebContext = null
                                                openPlayerIntent(
                                                    work = w,
                                                    episode = ep,
                                                    streamUrl = "",
                                                    iframeUrl = directIframe,
                                                    referer = directIframe,
                                                    userAgent = "CineFlow-Android/1.0",
                                                    origin = "",
                                                    cookie = "",
                                                    useWebPlayer = true
                                                )
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                                        ) {
                                            Text("Lecteur Web", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        extractionJob?.cancel()
                                        isExtracting = false
                                        pendingWebContext = null
                                    }
                                ) {
                                    Text("Annuler", color = Color.White, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusStrip(
    health: ConnectionHealth,
    onRefresh: () -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item {
            ConnectionChip(label = "Supabase", check = health.supabase, onClick = onRefresh)
        }
        item {
            ConnectionChip(label = "TMDB", check = health.tmdb, onClick = onRefresh)
        }
    }
}

@Composable
private fun ConnectionChip(
    label: String,
    check: ServiceCheckResult,
    onClick: () -> Unit
) {
    val dotColor = when (check.status) {
        ServiceStatus.CONNECTED -> Color(0xFF10B981)
        ServiceStatus.CHECKING -> Color(0xFFF59E0B)
        ServiceStatus.NOT_CONFIGURED -> Color(0xFFF59E0B)
        ServiceStatus.ERROR -> Color(0xFFEF4444)
    }
    val borderColor = when (check.status) {
        ServiceStatus.CONNECTED -> Color(0x4D10B981)
        ServiceStatus.ERROR -> Color(0x66EF4444)
        else -> Color(0xFF27272A)
    }

    Surface(
        onClick = onClick,
        color = Color(0xFF18181B),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.border(1.dp, borderColor, RoundedCornerShape(10.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = "$label : ${check.detail}",
                color = Color(0xFFE4E4E7),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CatalogHomeContent(
    works: List<GroupedWork>,
    repository: SupabaseCatalogRepository,
    isListView: Boolean,
    onToggleListView: () -> Unit,
    disableTmdb: Boolean,
    onToggleDisableTmdb: () -> Unit,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    isSearchingRemote: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    connectionHealth: ConnectionHealth,
    error: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedType: String,
    onTypeSelect: (String) -> Unit,
    onRetry: () -> Unit,
    onWorkClick: (GroupedWork) -> Unit
) {
    val uniqueWorks = remember(works) { works.distinctBy { it.id } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CineFlow",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = disableTmdb,
                    onClick = onToggleDisableTmdb,
                    label = {
                        Text(
                            text = if (disableTmdb) "Sans TMDB" else "TMDB",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF065F46),
                        selectedLabelColor = Color.White,
                        containerColor = Color(0xFF18181B),
                        labelColor = Color(0xFFA1A1AA)
                    )
                )
                FilterChip(
                    selected = isListView,
                    onClick = onToggleListView,
                    label = {
                        Text(
                            text = if (isListView) "Liste" else "Grille",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFDC2626),
                        selectedLabelColor = Color.White,
                        containerColor = Color(0xFF18181B),
                        labelColor = Color(0xFFA1A1AA)
                    )
                )
                IconButton(onClick = onRetry) {
                    Icon(Icons.Default.Refresh, contentDescription = "Actualiser", tint = Color(0xFFA1A1AA))
                }
            }
        }

        if (!disableTmdb) {
            ConnectionStatusStrip(health = connectionHealth, onRefresh = onRetry)
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    ConnectionChip(label = "Supabase", check = connectionHealth.supabase, onClick = onRetry)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Rechercher un film, une série, un animé…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (isSearchingRemote) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFFDC2626)
                    )
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFFDC2626),
                unfocusedBorderColor = Color(0xFF27272A),
                focusedContainerColor = Color(0xFF18181B),
                unfocusedContainerColor = Color(0xFF18181B)
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        val filters = listOf("tout" to "Tout", "film" to "Films", "serie" to "Séries", "anime" to "Animés")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filters) { (key, label) ->
                FilterChip(
                    selected = selectedType == key,
                    onClick = { onTypeSelect(key) },
                    label = { Text(label, fontWeight = FontWeight.SemiBold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFFDC2626),
                        selectedLabelColor = Color.White,
                        containerColor = Color(0xFF18181B),
                        labelColor = Color(0xFFA1A1AA)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when {
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFFDC2626))
                }
            }

            error != null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text(
                            text = error,
                            color = Color(0xFFFCA5A5),
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Text("Réessayer")
                        }
                    }
                }
            }

            uniqueWorks.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isSearchingRemote) "Recherche dans le catalogue…" else "Aucun titre trouvé.",
                        color = Color(0xFFA1A1AA),
                        fontSize = 14.sp
                    )
                }
            }

            isListView -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(uniqueWorks, key = { it.id }) { work ->
                        WorkCompactRow(
                            work = work,
                            onClick = { onWorkClick(work) }
                        )
                    }

                    if (hasMore) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                OutlinedButton(
                                    onClick = onLoadMore,
                                    enabled = !isLoadingMore,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (isLoadingMore) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Color(0xFFDC2626)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = if (isLoadingMore) "Chargement…" else "Charger plus de titres",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(uniqueWorks, key = { it.id }) { work ->
                        WorkPosterCard(
                            work = work,
                            repository = repository,
                            enableEnrichment = !disableTmdb,
                            onClick = { onWorkClick(work) }
                        )
                    }

                    if (hasMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                OutlinedButton(
                                    onClick = onLoadMore,
                                    enabled = !isLoadingMore,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (isLoadingMore) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Color(0xFFDC2626)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = if (isLoadingMore) "Chargement…" else "Charger plus de titres",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkCompactRow(
    work: GroupedWork,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = Color(0xFF18181B),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF27272A), RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = Color(0xFFDC2626),
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            text = when (work.type) {
                                "anime" -> "ANIMÉ"
                                "serie" -> "SÉRIE"
                                else -> "FILM"
                            },
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = work.titreSerie,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${work.releaseYear} • ${work.seasons.size} saison(s)",
                    color = Color(0xFF71717A),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun WorkPosterCard(
    work: GroupedWork,
    repository: SupabaseCatalogRepository,
    enableEnrichment: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var posterUrl by remember(work.id, work.posterUrl) { mutableStateOf(work.posterUrl) }

    LaunchedEffect(work.id, enableEnrichment) {
        if (enableEnrichment && posterUrl.isBlank()) {
            val enriched = repository.enrichWorkLazy(work, context)
            if (enriched.posterUrl.isNotBlank()) {
                posterUrl = enriched.posterUrl
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF18181B))
                .border(1.dp, Color(0xFF27272A), RoundedCornerShape(14.dp))
        ) {
            if (posterUrl.isNotBlank()) {
                val imageRequest = remember(posterUrl) {
                    ImageRequest.Builder(context)
                        .data(posterUrl)
                        .size(360, 540)
                        .setHeader(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                        )
                        .crossfade(true)
                        .build()
                }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = work.titreSerie,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = work.titreSerie.take(2).uppercase(),
                        color = Color(0xFF71717A),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            if (work.rating > 0.0) {
                Surface(
                    color = Color(0xCC09090B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "${work.rating}",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = work.titreSerie,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${work.releaseYear} • ${work.episodes.size} ép.",
            color = Color(0xFF71717A),
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}
