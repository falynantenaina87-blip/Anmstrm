package com.cineflow.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.model.toGroupedWork
import com.cineflow.app.data.repository.AboutContactConfig
import com.cineflow.app.data.repository.AboutContactRepository
import com.cineflow.app.data.repository.AdminAnalyticsSnapshot
import com.cineflow.app.data.repository.AdminDataCache
import com.cineflow.app.data.repository.AnalyticsRepository
import com.cineflow.app.data.repository.AnimeComment
import com.cineflow.app.data.repository.AnimePosterEntry
import com.cineflow.app.data.repository.AnimeReport
import com.cineflow.app.data.repository.AnimeRequest
import com.cineflow.app.data.repository.AnimeRequestStatus
import com.cineflow.app.data.repository.AppUpdateConfig
import com.cineflow.app.data.repository.AppUpdateRepository
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.data.repository.FirebaseCatalogCacheRepository
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.data.repository.MonetizationRepository
import com.cineflow.app.data.repository.SocialPost
import com.cineflow.app.data.repository.SocialRepository
import com.cineflow.app.data.repository.SupabaseCatalogRepository
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun mapAdminError(err: Throwable): String {
    if (err is FirebaseFirestoreException && err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
        val detail = err.localizedMessage?.take(120)?.takeIf { it.isNotBlank() }
        return if (detail != null) {
            "Accès refusé par Firestore. Connectez-vous avec le compte Google administrateur autorisé.\n($detail)"
        } else {
            "Accès refusé par Firestore. Connectez-vous avec le compte Google administrateur autorisé."
        }
    }
    return err.localizedMessage ?: "Une erreur est survenue."
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val firebaseConfigured = remember { FirebaseCommunityClient.isConfigured(context) }
    val auth = remember(firebaseConfigured) {
        if (firebaseConfigured) FirebaseCommunityClient.getAuth(context) else null
    }

    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
    DisposableEffect(auth) {
        if (auth == null) {
            onDispose { }
        } else {
            val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                currentUser = firebaseAuth.currentUser
            }
            auth.addAuthStateListener(listener)
            onDispose { auth.removeAuthStateListener(listener) }
        }
    }

    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    var activeSection by remember { mutableIntStateOf(7) } // 7 = Statistiques, 0 = Signalements, 1 = Commentaires, 2 = Affiches, 3 = Social
    var reportFilter by remember { mutableStateOf("open") } // open, resolved, all
    var commentFilter by remember { mutableStateOf("unanswered") } // unanswered, all

    val cachedAdmin by AdminDataCache.state.collectAsState()
    var reports by remember { mutableStateOf(cachedAdmin.reports) }
    var comments by remember { mutableStateOf(cachedAdmin.comments) }
    var socialPosts by remember { mutableStateOf(cachedAdmin.socialPosts) }
    var animeRequests by remember { mutableStateOf(cachedAdmin.animeRequests) }
    var monetizationConfig by remember { mutableStateOf(cachedAdmin.monetizationConfig) }
    var appUpdateConfig by remember { mutableStateOf(cachedAdmin.appUpdateConfig) }
    var aboutContactConfig by remember { mutableStateOf(cachedAdmin.aboutContactConfig) }
    var remoteControlConfig by remember { mutableStateOf(cachedAdmin.remoteControlConfig) }
    var broadcastConfig by remember { mutableStateOf(cachedAdmin.broadcastConfig) }
    var analyticsServers by remember { mutableStateOf(cachedAdmin.analyticsServers) }
    var analyticsSnapshot by remember { mutableStateOf(cachedAdmin.analyticsSnapshot) }
    var isLoadingStats by remember { mutableStateOf(cachedAdmin.isLoadingStats) }
    var isLoadingData by remember { mutableStateOf(cachedAdmin.isLoadingData) }
    var isTabSyncing by remember { mutableStateOf(false) }
    var lastSyncedAt by remember { mutableLongStateOf(cachedAdmin.lastLoadedAt) }
    var dataError by remember { mutableStateOf(cachedAdmin.dataError) }

    var catalogTotalCount by remember { mutableIntStateOf(cachedAdmin.catalogTotalCount) }
    var roomPosterCount by remember { mutableIntStateOf(cachedAdmin.roomPosterCount) }
    var firestorePosterIds by remember { mutableStateOf(cachedAdmin.firestorePosterIds) }
    var isSyncingPosters by remember { mutableStateOf(cachedAdmin.isSyncingPosters) }
    var isImportingPosters by remember { mutableStateOf(false) }
    var importStopRequested by remember { mutableStateOf(false) }
    var importForceOverwrite by remember { mutableStateOf(false) }
    var importProcessed by remember { mutableIntStateOf(0) }
    var importTotal by remember { mutableIntStateOf(0) }
    var importSuccess by remember { mutableIntStateOf(0) }
    var importNotFound by remember { mutableIntStateOf(0) }
    var importCurrentTitle by remember { mutableStateOf("") }
    var importStatusMessage by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf(cachedAdmin.importError) }

    val noteDrafts = remember { mutableStateMapOf<String, String>() }
    val replyDrafts = remember { mutableStateMapOf<String, String>() }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteComment by remember { mutableStateOf<AnimeComment?>(null) }

    LaunchedEffect(cachedAdmin) {
        reports = cachedAdmin.reports
        comments = cachedAdmin.comments
        cachedAdmin.comments.forEach { comment ->
            if (!replyDrafts.containsKey(comment.id) && comment.adminReply.isNotBlank()) {
                replyDrafts[comment.id] = comment.adminReply
            }
        }
        socialPosts = cachedAdmin.socialPosts
        animeRequests = cachedAdmin.animeRequests
        monetizationConfig = cachedAdmin.monetizationConfig
        appUpdateConfig = cachedAdmin.appUpdateConfig
        aboutContactConfig = cachedAdmin.aboutContactConfig
        remoteControlConfig = cachedAdmin.remoteControlConfig
        broadcastConfig = cachedAdmin.broadcastConfig
        analyticsServers = cachedAdmin.analyticsServers
        analyticsSnapshot = cachedAdmin.analyticsSnapshot
        isLoadingStats = cachedAdmin.isLoadingStats
        isLoadingData = cachedAdmin.isLoadingData
        isSyncingPosters = cachedAdmin.isSyncingPosters
        catalogTotalCount = cachedAdmin.catalogTotalCount
        roomPosterCount = cachedAdmin.roomPosterCount
        firestorePosterIds = cachedAdmin.firestorePosterIds
        if (cachedAdmin.lastLoadedAt > 0L) lastSyncedAt = cachedAdmin.lastLoadedAt
        if (cachedAdmin.dataError != null) dataError = cachedAdmin.dataError
        if (cachedAdmin.importError != null) importError = cachedAdmin.importError
    }

    LaunchedEffect(activeSection) {
        isTabSyncing = true
        kotlinx.coroutines.delay(260L)
        isTabSyncing = false
    }

    LaunchedEffect(cachedAdmin.lastPurgeSeq) {
        if (cachedAdmin.lastPurgeSeq > 0 && cachedAdmin.lastPurgedCount > 0) {
            Toast.makeText(
                context,
                "${cachedAdmin.lastPurgedCount} élément(s) expiré(s) (>10j) supprimé(s) de la base.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    suspend fun syncPosterIndexFromFirestore(): Set<String> {
        val ids = AdminDataCache.syncPosterIndexFromFirestore(context)
        firestorePosterIds = ids
        return ids
    }

    fun refreshAdminData(force: Boolean = true) {
        if (currentUser == null) return
        dataError = null
        importError = null
        AdminDataCache.ensureLoaded(
            context = context,
            forceRefresh = force,
            forcePosterSync = false,
            forcePurge = false,
            errorMapper = ::mapAdminError
        )
    }

    fun startPosterBatchImport() {
        if (isImportingPosters) return
        scope.launch {
            isImportingPosters = true
            importStopRequested = false
            importProcessed = 0
            importTotal = 0
            importSuccess = 0
            importNotFound = 0
            importCurrentTitle = ""
            importStatusMessage = null
            importError = null

            val repo = SupabaseCatalogRepository()
            val db = AppDatabase.getDatabase(context)

            try {
                var works = db.cachedWorkDao().getAllAtoZ().map { it.toGroupedWork() }
                if (works.isEmpty()) {
                    importCurrentTitle = "Synchronisation du catalogue A–Z…"
                    works = repo.syncAllTitlesAtoZ(context)
                }
                catalogTotalCount = works.size

                importCurrentTitle = "Vérification des affiches déjà sur Firestore…"
                val existingIds = syncPosterIndexFromFirestore().toMutableSet()

                val targets = if (importForceOverwrite) {
                    works
                } else {
                    works.filter { CommunityRepository.sanitizeId(it.id) !in existingIds }
                }

                if (targets.isEmpty()) {
                    importStatusMessage = "Toutes les affiches du catalogue (${works.size}) sont déjà importées sur Firestore !"
                    isImportingPosters = false
                    return@launch
                }

                importTotal = targets.size
                val pendingBatch = mutableListOf<AnimePosterEntry>()

                for (groupChunk in targets.chunked(20)) {
                    if (importStopRequested) break

                    for (subChunk in groupChunk.chunked(4)) {
                        if (importStopRequested) break
                        importCurrentTitle = subChunk.firstOrNull()?.titreSerie.orEmpty()

                        val resolvedList = coroutineScope {
                            subChunk.map { work ->
                                async {
                                    val entry = if (!importForceOverwrite && work.posterUrl.startsWith("https://")) {
                                        AnimePosterEntry(
                                            workId = CommunityRepository.sanitizeId(work.id),
                                            workTitle = work.titreSerie.trim().take(180).ifBlank { "Animé" },
                                            posterUrl = work.posterUrl,
                                            backdropUrl = work.backdropUrl.ifBlank { work.posterUrl },
                                            synopsis = work.synopsis,
                                            tmdbId = work.tmdbId ?: 0,
                                            rating = work.rating,
                                            releaseYear = work.releaseYear,
                                            source = "tmdb"
                                        )
                                    } else {
                                        val cleanTarget = if (importForceOverwrite) {
                                            work.copy(
                                                posterUrl = "",
                                                backdropUrl = "",
                                                tmdbId = null,
                                                hasExplicitYear = false
                                            )
                                        } else {
                                            work
                                        }
                                        runCatching { repo.fetchExternalPosterEntryForAdminImport(cleanTarget) }.getOrNull()
                                    }
                                    work to entry
                                }
                            }.map { it.await() }
                        }

                        resolvedList.forEach { (work, entry) ->
                            importProcessed++
                            if (entry != null && entry.posterUrl.isNotBlank()) {
                                pendingBatch.add(entry)
                                runCatching {
                                    db.cachedWorkDao().updateEnrichedMetadata(
                                        id = work.id,
                                        posterUrl = entry.posterUrl,
                                        backdropUrl = entry.backdropUrl,
                                        synopsis = entry.synopsis,
                                        tmdbId = entry.tmdbId.takeIf { it > 0 },
                                        rating = entry.rating,
                                        releaseYear = entry.releaseYear
                                    )
                                }
                            } else {
                                importNotFound++
                            }
                        }
                        delay(150L)
                    }

                    if (pendingBatch.isNotEmpty()) {
                        val toWrite = pendingBatch.toList()
                        CommunityRepository.upsertAnimePostersBatchAsAdmin(context, toWrite)
                        toWrite.forEach { existingIds.add(it.workId) }
                        firestorePosterIds = existingIds.toSet()
                        importSuccess += toWrite.size
                        pendingBatch.clear()
                        roomPosterCount = runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(roomPosterCount)
                    }
                }

                if (pendingBatch.isNotEmpty()) {
                    val toWrite = pendingBatch.toList()
                    CommunityRepository.upsertAnimePostersBatchAsAdmin(context, toWrite)
                    toWrite.forEach { existingIds.add(it.workId) }
                    firestorePosterIds = existingIds.toSet()
                    importSuccess += toWrite.size
                    pendingBatch.clear()
                    roomPosterCount = runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(roomPosterCount)
                }

                importStatusMessage = if (importStopRequested) {
                    "Import mis en pause : $importSuccess affiche(s) enregistrée(s) sur Firestore."
                } else {
                    "Import terminé : $importSuccess affiche(s) envoyée(s) vers Firestore ($importNotFound introuvable(s))."
                }
            } catch (err: Throwable) {
                importError = if (err is FirebaseFirestoreException &&
                    err.code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
                ) {
                    "Quota journalier Firestore atteint. Les $importSuccess affiches déjà envoyées sont sauvegardées ; reprenez demain."
                } else {
                    mapAdminError(err)
                }
            } finally {
                importCurrentTitle = ""
                isImportingPosters = false
            }
        }
    }

    LaunchedEffect(currentUser?.uid) {
        if (currentUser != null) {
            refreshAdminData(force = false)
        } else {
            AdminDataCache.clear()
            reports = emptyList()
            comments = emptyList()
            socialPosts = emptyList()
            animeRequests = emptyList()
            firestorePosterIds = emptySet()
            dataError = null
            importError = null
        }
    }

    pendingDeleteComment?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteComment = null },
            containerColor = theme.surface,
            titleContentColor = theme.textOnSurface,
            textContentColor = theme.textOnSurface.copy(alpha = 0.88f),
            title = { Text("Supprimer ce commentaire ?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "${target.visitorLabel} : « ${target.content.take(120)} »",
                    color = mutedOnSurface,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = target.id
                        pendingDeleteComment = null
                        scope.launch {
                            busyItemId = id
                            runCatching {
                                CommunityRepository.deleteCommentAsAdmin(context, id)
                            }.onSuccess {
                                comments = comments.filterNot { it.id == id }
                                Toast.makeText(context, "Commentaire supprimé.", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                dataError = mapAdminError(err)
                            }
                            busyItemId = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accent,
                        contentColor = theme.textOnAccent
                    )
                ) {
                    Text("Supprimer", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteComment = null }) {
                    Text("Annuler", color = mutedOnSurface)
                }
            }
        )
    }

    Scaffold(
        containerColor = theme.surfaceMuted,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = theme.surfaceMuted),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = theme.textOnSurface
                        )
                    }
                },
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Shield,
                                contentDescription = null,
                                tint = theme.gold,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Administration",
                                color = theme.textOnSurface,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        val email = currentUser?.email
                        if (!email.isNullOrBlank()) {
                            Text(
                                text = email,
                                color = mutedOnSurface,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    if (currentUser != null) {
                        IconButton(onClick = { refreshAdminData() }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Actualiser",
                                tint = mutedOnSurface
                            )
                        }
                        IconButton(onClick = {
                            CommunityRepository.signOutAdmin(context)
                            currentUser = null
                        }) {
                            Icon(
                                imageVector = CineFlowIcons.Logout,
                                contentDescription = "Déconnexion",
                                tint = theme.gold
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            if (!firebaseConfigured || auth == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Firebase n’est pas configuré dans cet APK.",
                        color = Color(0xFFFCA5A5),
                        fontSize = 14.sp
                    )
                }
                return@Column
            }

            val user = currentUser
            if (user == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Surface(
                        color = theme.surface,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Shield,
                                contentDescription = null,
                                tint = theme.gold,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "Connexion administrateur requise",
                                color = theme.textOnSurface,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Connectez-vous avec votre compte Google administrateur autorisé pour lire les signalements et répondre aux commentaires.",
                                color = mutedOnSurface,
                                fontSize = 13.sp
                            )
                            if (!authError.isNullOrBlank()) {
                                Text(
                                    text = authError.orEmpty(),
                                    color = Color(0xFFFCA5A5),
                                    fontSize = 12.sp
                                )
                            }
                            Button(
                                enabled = !isSigningIn,
                                onClick = {
                                    val activity = context.findActivity()
                                    if (activity == null) {
                                        authError = "Activité introuvable pour l’authentification."
                                        return@Button
                                    }
                                    scope.launch {
                                        isSigningIn = true
                                        authError = null
                                        runCatching {
                                            CommunityRepository.signInAdminWithGoogle(activity)
                                        }.onSuccess { signedUser ->
                                            currentUser = signedUser
                                        }.onFailure { err ->
                                            if (err !is GetCredentialCancellationException) {
                                                authError = err.localizedMessage ?: "Échec de connexion Google."
                                            }
                                        }
                                        isSigningIn = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.accent,
                                    contentColor = theme.textOnAccent
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isSigningIn) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = theme.textOnAccent
                                    )
                                    Spacer(Modifier.width(8.dp))
                                } else {
                                    Icon(
                                        imageVector = CineFlowIcons.Login,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text("Se connecter avec Google", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                return@Column
            }

            val openCount = reports.count { it.status == "open" }
            val unansweredCount = comments.count { it.adminReply.isBlank() }
            val pendingRequestsCount = animeRequests.count { it.status == AnimeRequestStatus.PENDING }

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    Surface(
                        onClick = { activeSection = 7 },
                        color = if (activeSection == 7) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 7) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Statistiques",
                            color = if (activeSection == 7) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 0 },
                        color = if (activeSection == 0) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 0) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Signal. ($openCount)",
                            color = if (activeSection == 0) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 1 },
                        color = if (activeSection == 1) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 1) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Avis ($unansweredCount)",
                            color = if (activeSection == 1) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 2 },
                        color = if (activeSection == 2) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 2) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Affiches (${if (firestorePosterIds.isNotEmpty()) firestorePosterIds.size else cachedAdmin.cachedPosterCount})",
                            color = if (activeSection == 2) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 3 },
                        color = if (activeSection == 3) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 3) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = if (pendingRequestsCount > 0) "Social (${socialPosts.size}+$pendingRequestsCount)" else "Social (${socialPosts.size})",
                            color = if (activeSection == 3) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 4 },
                        color = if (activeSection == 4) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 4) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = if (monetizationConfig.hasDonateInfo) "Dons ✓" else "Dons",
                            color = if (activeSection == 4) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 5 },
                        color = if (activeSection == 5) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 5) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = if (appUpdateConfig.isUpdateAvailable(com.cineflow.app.BuildConfig.VERSION_CODE)) "MàJ !" else "MàJ & Obsolescence",
                            color = if (activeSection == 5) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 6 },
                        color = if (activeSection == 6) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 6) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "À propos",
                            color = if (activeSection == 6) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
                item {
                    Surface(
                        onClick = { activeSection = 8 },
                        color = if (activeSection == 8) theme.accent else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 8) theme.accent else borderCol, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Pilotage & Notif",
                            color = if (activeSection == 8) theme.textOnAccent else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Indicateur clair cache vs synchronisation Firestore en direct
            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(10.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val syncingNow = isLoadingData || isLoadingStats || isSyncingPosters || isTabSyncing || busyItemId != null
                    if (syncingNow) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = theme.gold
                        )
                        Text(
                            text = "Synchronisation en cours depuis Firestore (affichage du cache)…",
                            color = theme.gold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF34D399))
                        )
                        Text(
                            text = if (lastSyncedAt > 0L) {
                                "Données synchronisées · ${formatCommunityDate(lastSyncedAt)}"
                            } else {
                                "Données en cache"
                            },
                            color = mutedOnSurface,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (activeSection == 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = reportFilter == "open",
                        onClick = { reportFilter = "open" },
                        label = { Text("À traiter ($openCount)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = theme.accent,
                            selectedLabelColor = theme.textOnAccent,
                            containerColor = theme.surface,
                            labelColor = mutedOnSurface
                        )
                    )
                    FilterChip(
                        selected = reportFilter == "resolved",
                        onClick = { reportFilter = "resolved" },
                        label = { Text("Réglés") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = theme.accent,
                            selectedLabelColor = theme.textOnAccent,
                            containerColor = theme.surface,
                            labelColor = mutedOnSurface
                        )
                    )
                    FilterChip(
                        selected = reportFilter == "all",
                        onClick = { reportFilter = "all" },
                        label = { Text("Tous (${reports.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = theme.accent,
                            selectedLabelColor = theme.textOnAccent,
                            containerColor = theme.surface,
                            labelColor = mutedOnSurface
                        )
                    )
                }
            } else if (activeSection == 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = commentFilter == "unanswered",
                        onClick = { commentFilter = "unanswered" },
                        label = { Text("Sans réponse ($unansweredCount)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = theme.accent,
                            selectedLabelColor = theme.textOnAccent,
                            containerColor = theme.surface,
                            labelColor = mutedOnSurface
                        )
                    )
                    FilterChip(
                        selected = commentFilter == "all",
                        onClick = { commentFilter = "all" },
                        label = { Text("Tous (${comments.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = theme.accent,
                            selectedLabelColor = theme.textOnAccent,
                            containerColor = theme.surface,
                            labelColor = mutedOnSurface
                        )
                    )
                }
            }

            if (!dataError.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = Color(0x33EF4444),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = dataError.orEmpty(),
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (isLoadingData && reports.isEmpty() && comments.isEmpty() && socialPosts.isEmpty() && animeRequests.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = theme.accent)
                }
            } else if (activeSection == 0) {
                val displayedReports = remember(reports, reportFilter) {
                    when (reportFilter) {
                        "open" -> reports.filter { it.status == "open" }
                        "resolved" -> reports.filter { it.status == "resolved" }
                        else -> reports
                    }
                }
                if (displayedReports.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Aucun signalement dans cette catégorie.",
                            color = subtleOnSurface,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(displayedReports, key = { it.id }) { report ->
                            val isResolved = report.status == "resolved"
                            val isBusy = busyItemId == report.id
                            val draftNote = noteDrafts[report.id] ?: ""

                            Surface(
                                color = theme.surface,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = report.workTitle,
                                            color = theme.textOnSurface,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            color = if (isResolved) Color(0xFF064E3B) else Color(0xFF3F1D1D),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = if (isResolved) "Réglé" else "À traiter",
                                                color = if (isResolved) Color(0xFF34D399) else Color(0xFFFCA5A5),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = buildString {
                                            append(report.reason.label)
                                            if (report.episodeLabel.isNotBlank()) append(" · ${report.episodeLabel}")
                                        },
                                        color = theme.gold,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )

                                    if (report.details.isNotBlank()) {
                                        Text(
                                            text = report.details,
                                            color = theme.textOnSurface.copy(alpha = 0.88f),
                                            fontSize = 13.sp
                                        )
                                    }

                                    Text(
                                        text = "${report.visitorLabel} · ${formatCommunityDate(report.createdAt)}",
                                        color = subtleOnSurface,
                                        fontSize = 11.sp
                                    )

                                    if (!isResolved) {
                                        Spacer(Modifier.height(4.dp))
                                        OutlinedTextField(
                                            value = draftNote,
                                            onValueChange = { if (it.length <= 500) noteDrafts[report.id] = it },
                                            enabled = !isBusy,
                                            singleLine = true,
                                            label = { Text("Note pour l’utilisateur (optionnel)") },
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = theme.accent,
                                                unfocusedBorderColor = borderCol,
                                                focusedTextColor = theme.textOnSurface,
                                                unfocusedTextColor = theme.textOnSurface,
                                                focusedLabelColor = theme.gold,
                                                unfocusedLabelColor = mutedOnSurface
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Button(
                                            enabled = !isBusy,
                                            onClick = {
                                                scope.launch {
                                                    busyItemId = report.id
                                                    dataError = null
                                                    runCatching {
                                                        CommunityRepository.resolveReportAndNotify(
                                                            context = context,
                                                            report = report,
                                                            adminNote = draftNote
                                                        )
                                                    }.onSuccess {
                                                        reports = reports.map { item ->
                                                            if (item.id == report.id) {
                                                                item.copy(
                                                                    status = "resolved",
                                                                    adminNote = draftNote.trim(),
                                                                    resolvedAt = System.currentTimeMillis()
                                                                )
                                                            } else item
                                                        }
                                                        Toast.makeText(
                                                            context,
                                                            "Signalement réglé et visiteur notifié.",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }.onFailure { err ->
                                                        dataError = mapAdminError(err)
                                                    }
                                                    busyItemId = null
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            if (isBusy) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color.White
                                                )
                                                Spacer(Modifier.width(8.dp))
                                            } else {
                                                Icon(
                                                    imageVector = CineFlowIcons.CheckCircle,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                            }
                                            Text("Marquer comme réglé + Notifier", fontWeight = FontWeight.Bold)
                                        }
                                    } else if (report.adminNote.isNotBlank()) {
                                        Text(
                                            text = "Note admin : ${report.adminNote}",
                                            color = Color(0xFF6EE7B7),
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (activeSection == 1) {
                val displayedComments = remember(comments, commentFilter) {
                    if (commentFilter == "unanswered") comments.filter { it.adminReply.isBlank() }
                    else comments
                }
                if (displayedComments.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Aucun commentaire à afficher.",
                            color = subtleOnSurface,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(displayedComments, key = { it.id }) { comment ->
                            val isBusy = busyItemId == comment.id
                            val replyText = replyDrafts[comment.id] ?: ""

                            Surface(
                                color = theme.surface,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = comment.workTitle,
                                                color = theme.gold,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${comment.visitorLabel} · ${formatCommunityDate(comment.createdAt)}",
                                                color = subtleOnSurface,
                                                fontSize = 11.sp
                                            )
                                        }
                                        IconButton(
                                            enabled = !isBusy,
                                            onClick = { pendingDeleteComment = comment },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                imageVector = CineFlowIcons.Delete,
                                                contentDescription = "Supprimer",
                                                tint = Color(0xFFF87171),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = comment.content,
                                        color = theme.textOnSurface,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp
                                    )

                                    OutlinedTextField(
                                        value = replyText,
                                        onValueChange = { if (it.length <= 1000) replyDrafts[comment.id] = it },
                                        enabled = !isBusy,
                                        minLines = 1,
                                        maxLines = 3,
                                        label = { Text("Réponse administrateur") },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = theme.accent,
                                            unfocusedBorderColor = borderCol,
                                            focusedTextColor = theme.textOnSurface,
                                            unfocusedTextColor = theme.textOnSurface,
                                            focusedLabelColor = theme.gold,
                                            unfocusedLabelColor = mutedOnSurface
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Button(
                                        enabled = !isBusy && replyText.trim().isNotEmpty(),
                                        onClick = {
                                            scope.launch {
                                                busyItemId = comment.id
                                                dataError = null
                                                runCatching {
                                                    CommunityRepository.replyToCommentAsAdmin(
                                                        context = context,
                                                        commentId = comment.id,
                                                        adminReply = replyText
                                                    )
                                                }.onSuccess {
                                                    val clean = replyText.trim()
                                                    comments = comments.map { item ->
                                                        if (item.id == comment.id) {
                                                            item.copy(
                                                                adminReply = clean,
                                                                adminRepliedAt = System.currentTimeMillis()
                                                            )
                                                        } else item
                                                    }
                                                    Toast.makeText(context, "Réponse publiée.", Toast.LENGTH_SHORT).show()
                                                }.onFailure { err ->
                                                    dataError = mapAdminError(err)
                                                }
                                                busyItemId = null
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = theme.accent,
                                            contentColor = theme.textOnAccent
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.align(Alignment.End)
                                    ) {
                                        if (isBusy) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = theme.textOnAccent
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = if (comment.adminReply.isBlank()) "Répondre" else "Mettre à jour",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (activeSection == 3) {
                AdminSocialPanel(
                    posts = socialPosts,
                    requests = animeRequests,
                    onPostsChanged = { socialPosts = it },
                    onRequestsChanged = { animeRequests = it },
                    onError = { err -> dataError = mapAdminError(err) }
                )
            } else if (activeSection == 4) {
                AdminMonetizationPanel(
                    initialConfig = monetizationConfig,
                    onConfigSaved = { monetizationConfig = it },
                    onError = { err -> dataError = mapAdminError(err) }
                )
            } else if (activeSection == 5) {
                AdminUpdatePanel(
                    initialConfig = appUpdateConfig,
                    onConfigSaved = { appUpdateConfig = it },
                    onError = { err -> dataError = mapAdminError(err) }
                )
            } else if (activeSection == 6) {
                AdminAboutPanel(
                    initialConfig = aboutContactConfig,
                    onConfigSaved = { aboutContactConfig = it },
                    onError = { err -> dataError = mapAdminError(err) }
                )
            } else if (activeSection == 8) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp)
                ) {
                    AdminRemoteControlTab(
                        initialRemote = remoteControlConfig,
                        initialBroadcast = broadcastConfig,
                        knownUsers = analyticsSnapshot?.users.orEmpty(),
                        onRemoteSaved = { saved ->
                            remoteControlConfig = saved
                            AdminDataCache.updateState { it.copy(remoteControlConfig = saved) }
                        },
                        onBroadcastSaved = { saved ->
                            broadcastConfig = saved
                            AdminDataCache.updateState { it.copy(broadcastConfig = saved) }
                        },
                        onMessage = { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            } else if (activeSection == 7) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(1f)) {
                        AdminStatsSection(
                            snapshot = analyticsSnapshot,
                            isLoading = isLoadingStats,
                            openReportsCount = reports.count { it.status == "open" },
                            resolvedReportsCount = reports.count { it.status == "resolved" },
                            totalCommentsCount = comments.size,
                            unrepliedCommentsCount = comments.count { it.adminReply.isBlank() },
                            onRefresh = {
                                scope.launch {
                                    isLoadingStats = true
                                    runCatching { AnalyticsRepository.fetchAdminSnapshot(context) }
                                        .onSuccess { analyticsSnapshot = it }
                                        .onFailure { err -> dataError = mapAdminError(err) }
                                    analyticsServers = com.cineflow.app.data.repository.RemoteControlRepository.fetchAnalyticsServersForAdmin(context)
                                    isLoadingStats = false
                                }
                            },
                            onPublishedUpdated = { updated ->
                                analyticsSnapshot = (analyticsSnapshot ?: AdminAnalyticsSnapshot()).copy(
                                    publishedRating = updated
                                )
                            },
                            onMonthlyAwardUpdated = { award ->
                                analyticsSnapshot = (analyticsSnapshot ?: AdminAnalyticsSnapshot()).copy(
                                    monthlyAward = award
                                )
                            },
                            onUserDeleted = { visitorId ->
                                val current = analyticsSnapshot
                                if (current != null) {
                                    val updated = current.copy(
                                        users = current.users.filterNot { it.visitorId == visitorId }
                                    )
                                    analyticsSnapshot = updated
                                    AdminDataCache.updateState { it.copy(analyticsSnapshot = updated) }
                                }
                            }
                        )
                    }

                    val snapUsers = analyticsSnapshot?.users.orEmpty()
                    if (snapUsers.isNotEmpty() || analyticsServers.isNotEmpty() || reports.isNotEmpty()) {
                        val versionGroups = snapUsers.groupBy { it.appVersion.ifBlank { "?" } }
                            .entries.sortedByDescending { it.value.size }.take(3)
                            .joinToString(" · ") { "v${it.key}: ${it.value.size}" }
                        val returning = snapUsers.count { it.activeDaysCount >= 2 }
                        val activated = snapUsers.count { it.watchedCount > 0 || it.downloadedCount > 0 }
                        val topSrv = analyticsServers.firstOrNull()
                        val topRep = reports.groupBy { it.workTitle }.entries
                            .maxByOrNull { it.value.size }
                        Surface(
                            color = theme.surface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                                .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "Versions : ${versionGroups.ifBlank { "—" }}",
                                    color = theme.textOnSurface,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = "Fidèles (≥2j) : $returning · Activés : $activated/${snapUsers.size}" +
                                        (topRep?.let { " · +Signalé : ${it.key} (${it.value.size})" } ?: "") +
                                        (topSrv?.let { " · Erreurs ${it.serverName} : ${it.failCount}" } ?: ""),
                                    color = mutedOnSurface,
                                    fontSize = 10.sp,
                                    maxLines = 2
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        Surface(
                            color = theme.surface,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = CineFlowIcons.CloudDownload,
                                        contentDescription = null,
                                        tint = theme.gold,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "Cache d'affiches TMDB -> Firestore",
                                        color = theme.textOnSurface,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Text(
                                    text = "Importe les URLs d'affiches TMDB/AniList dans Firestore (/anime_posters). Les utilisateurs chargent ensuite les images directement depuis Firestore puis Room sans rappeler l'API TMDB.",
                                    color = mutedOnSurface,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = theme.surfaceMuted,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Catalogue", color = subtleOnSurface, fontSize = 10.sp)
                                            Text(
                                                text = "$catalogTotalCount",
                                                color = theme.textOnSurface,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Surface(
                                        color = theme.surfaceMuted,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Firestore", color = subtleOnSurface, fontSize = 10.sp)
                                            Text(
                                                text = "${firestorePosterIds.size}",
                                                color = Color(0xFF34D399),
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Surface(
                                        color = theme.surfaceMuted,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Cache local", color = subtleOnSurface, fontSize = 10.sp)
                                            Text(
                                                text = "$roomPosterCount",
                                                color = theme.gold,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Ré-importer les animés déjà présents",
                                            color = theme.textOnSurface,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Laissez désactivé pour reprendre uniquement les manquants.",
                                            color = subtleOnSurface,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Switch(
                                        checked = importForceOverwrite,
                                        onCheckedChange = { if (!isImportingPosters) importForceOverwrite = it },
                                        enabled = !isImportingPosters
                                    )
                                }

                                if (isImportingPosters) {
                                    val progress = if (importTotal > 0) {
                                        (importProcessed.toFloat() / importTotal.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (importTotal > 0) {
                                            LinearProgressIndicator(
                                                progress = { progress },
                                                color = theme.accent,
                                                trackColor = borderCol,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                            )
                                        } else {
                                            LinearProgressIndicator(
                                                color = theme.accent,
                                                trackColor = borderCol,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                            )
                                        }
                                        Text(
                                            text = if (importTotal > 0) {
                                                "$importProcessed / $importTotal traités · $importSuccess importés · $importNotFound absents"
                                            } else {
                                                importCurrentTitle.ifBlank { "Préparation de l'import…" }
                                            },
                                            color = theme.textOnSurface,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (importCurrentTitle.isNotBlank() && importTotal > 0) {
                                            Text(
                                                text = "En cours : $importCurrentTitle",
                                                color = mutedOnSurface,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                if (!importStatusMessage.isNullOrBlank()) {
                                    Surface(
                                        color = Color(0xFF064E3B),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = importStatusMessage.orEmpty(),
                                            color = Color(0xFF6EE7B7),
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                if (!importError.isNullOrBlank()) {
                                    Surface(
                                        color = Color(0x33EF4444),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = importError.orEmpty(),
                                            color = Color(0xFFFCA5A5),
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (!isImportingPosters) {
                                        Button(
                                            onClick = { startPosterBatchImport() },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = theme.accent,
                                                contentColor = theme.textOnAccent
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "Importer vers Firestore",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    } else {
                                        Button(
                                            onClick = { importStopRequested = true },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF991B1B)),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = if (importStopRequested) "Arrêt en cours…" else "Mettre en pause",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    OutlinedButton(
                                        enabled = !isImportingPosters && !isSyncingPosters,
                                        onClick = {
                                            scope.launch {
                                                isSyncingPosters = true
                                                importError = null
                                                runCatching { syncPosterIndexFromFirestore() }
                                                    .onSuccess { ids ->
                                                        importStatusMessage = "${ids.size} affiche(s) synchronisée(s) depuis Firestore."
                                                    }
                                                    .onFailure { err ->
                                                        importError = mapAdminError(err)
                                                    }
                                                isSyncingPosters = false
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        if (isSyncingPosters) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = theme.gold
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = "Synchroniser",
                                                tint = theme.textOnSurface,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(color = borderCol, thickness = 1.dp)

                                OutlinedButton(
                                    enabled = !isImportingPosters && !isSyncingPosters,
                                    onClick = {
                                        scope.launch {
                                            isSyncingPosters = true
                                            importError = null
                                            runCatching {
                                                val repo = SupabaseCatalogRepository()
                                                val db = AppDatabase.getDatabase(context)
                                                val works = db.cachedWorkDao().getAllAtoZ().map { it.toGroupedWork() }
                                                val fresh = repo.fetchDiscoverySpotlight(context, works)
                                                FirebaseCatalogCacheRepository.saveHomeSpotlightToFirebase(
                                                    context = context,
                                                    spotlight = fresh,
                                                    forceOverwrite = true
                                                )
                                                fresh
                                            }.onSuccess { fresh ->
                                                importStatusMessage = "Accueil Firestore mis à jour (${fresh.popular.size} populaires, ${fresh.newest.size} nouveautés)."
                                            }.onFailure { err ->
                                                importError = mapAdminError(err)
                                            }
                                            isSyncingPosters = false
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Publier cache accueil Firestore (Populaires & Nouveautés)",
                                        color = theme.textOnSurface,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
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
