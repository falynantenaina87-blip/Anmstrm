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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val AdminBg = Color(0xFF2B192A)
private val AdminSurface = Color(0xFF3A2338)
private val AdminBorder = Color(0x26FFFFFF)
private val AdminCrimson = Color(0xFF5F222A)
private val AdminCrimsonBright = Color(0xFFEAB84B)
private val AdminMuted = Color(0xFFDCD9EA)
private val AdminSubtle = Color(0xFFB4B0C8)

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

    var activeSection by remember { mutableIntStateOf(0) } // 0 = Signalements, 1 = Commentaires, 2 = Affiches, 3 = Social
    var reportFilter by remember { mutableStateOf("open") } // open, resolved, all
    var commentFilter by remember { mutableStateOf("unanswered") } // unanswered, all

    var reports by remember { mutableStateOf<List<AnimeReport>>(emptyList()) }
    var comments by remember { mutableStateOf<List<AnimeComment>>(emptyList()) }
    var socialPosts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var animeRequests by remember { mutableStateOf<List<AnimeRequest>>(emptyList()) }
    var monetizationConfig by remember { mutableStateOf(MonetizationConfig()) }
    var appUpdateConfig by remember { mutableStateOf(AppUpdateConfig()) }
    var aboutContactConfig by remember { mutableStateOf(AboutContactConfig()) }
    var isLoadingData by remember { mutableStateOf(false) }
    var dataError by remember { mutableStateOf<String?>(null) }

    var catalogTotalCount by remember { mutableIntStateOf(0) }
    var roomPosterCount by remember { mutableIntStateOf(0) }
    var firestorePosterIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isSyncingPosters by remember { mutableStateOf(false) }
    var isImportingPosters by remember { mutableStateOf(false) }
    var importStopRequested by remember { mutableStateOf(false) }
    var importForceOverwrite by remember { mutableStateOf(false) }
    var importProcessed by remember { mutableIntStateOf(0) }
    var importTotal by remember { mutableIntStateOf(0) }
    var importSuccess by remember { mutableIntStateOf(0) }
    var importNotFound by remember { mutableIntStateOf(0) }
    var importCurrentTitle by remember { mutableStateOf("") }
    var importStatusMessage by remember { mutableStateOf<String?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    val noteDrafts = remember { mutableStateMapOf<String, String>() }
    val replyDrafts = remember { mutableStateMapOf<String, String>() }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteComment by remember { mutableStateOf<AnimeComment?>(null) }

    suspend fun syncPosterIndexFromFirestore(): Set<String> {
        val db = AppDatabase.getDatabase(context)
        catalogTotalCount = runCatching { db.cachedWorkDao().countAll() }.getOrDefault(0)
        roomPosterCount = runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(0)

        val entries = CommunityRepository.fetchAllPosterEntriesForAdmin(context)
        val worksBySanitizedId = runCatching {
            db.cachedWorkDao().getAllAtoZ().associateBy { CommunityRepository.sanitizeId(it.id) }
        }.getOrDefault(emptyMap())

        entries.forEach { entry ->
            if (entry.posterUrl.isNotBlank()) {
                val matchedRoom = worksBySanitizedId[entry.workId]
                if (matchedRoom != null && matchedRoom.posterUrl.isBlank()) {
                    runCatching {
                        db.cachedWorkDao().updateEnrichedMetadata(
                            id = matchedRoom.id,
                            posterUrl = entry.posterUrl,
                            backdropUrl = entry.backdropUrl.ifBlank { entry.posterUrl },
                            synopsis = entry.synopsis,
                            tmdbId = entry.tmdbId.takeIf { it > 0 },
                            rating = entry.rating,
                            releaseYear = entry.releaseYear
                        )
                    }
                }
            }
        }
        roomPosterCount = runCatching { db.cachedWorkDao().countWithPoster() }.getOrDefault(roomPosterCount)
        val ids = entries.filter { it.posterUrl.isNotBlank() }.map { it.workId }.toSet()
        firestorePosterIds = ids
        return ids
    }

    fun refreshAdminData() {
        if (currentUser == null) return
        scope.launch {
            isLoadingData = true
            dataError = null
            importError = null
            val purgedCount = runCatching {
                val cPurged = CommunityRepository.purgeExpiredDataAsAdmin(context)
                val sPurged = SocialRepository.purgeExpiredSocialDataAsAdmin(context)
                cPurged + sPurged
            }.getOrDefault(0)
            if (purgedCount > 0) {
                Toast.makeText(
                    context,
                    "$purgedCount élément(s) expiré(s) (>10j) supprimé(s) de la base.",
                    Toast.LENGTH_LONG
                ).show()
            }
            runCatching {
                val loadedReports = CommunityRepository.fetchAllReportsForAdmin(context)
                val loadedComments = CommunityRepository.fetchRecentCommentsForAdmin(context)
                loadedReports to loadedComments
            }.onSuccess { (r, c) ->
                reports = r
                comments = c
                c.forEach { comment ->
                    if (!replyDrafts.containsKey(comment.id) && comment.adminReply.isNotBlank()) {
                        replyDrafts[comment.id] = comment.adminReply
                    }
                }
            }.onFailure { err ->
                dataError = mapAdminError(err)
            }
            runCatching {
                val loadedPosts = SocialRepository.fetchSocialPosts(context)
                val loadedRequests = SocialRepository.fetchAnimeRequests(context)
                loadedPosts to loadedRequests
            }.onSuccess { (posts, reqs) ->
                socialPosts = posts
                animeRequests = reqs
            }.onFailure { err ->
                if (dataError.isNullOrBlank()) {
                    dataError = mapAdminError(err)
                }
            }
            runCatching { syncPosterIndexFromFirestore() }
                .onFailure { err -> importError = mapAdminError(err) }
            runCatching { MonetizationRepository.fetchConfig(context) }
                .onSuccess { monetizationConfig = it }
            runCatching { AppUpdateRepository.fetchUpdateConfig(context) }
                .onSuccess { appUpdateConfig = it }
            runCatching { AboutContactRepository.fetchConfig(context) }
                .onSuccess { aboutContactConfig = it }
            isLoadingData = false
        }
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
                                    val entry = if (work.posterUrl.startsWith("https://")) {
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
                                        runCatching { repo.fetchExternalPosterEntryForAdminImport(work) }.getOrNull()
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
            refreshAdminData()
        } else {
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
            containerColor = AdminSurface,
            titleContentColor = Color.White,
            textContentColor = Color(0xFFE4E4E7),
            title = { Text("Supprimer ce commentaire ?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "${target.visitorLabel} : « ${target.content.take(120)} »",
                    color = AdminMuted,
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
                    colors = ButtonDefaults.buttonColors(containerColor = AdminCrimson)
                ) {
                    Text("Supprimer", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteComment = null }) {
                    Text("Annuler", color = AdminMuted)
                }
            }
        )
    }

    Scaffold(
        containerColor = AdminBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AdminBg),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = Color.White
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
                                tint = AdminCrimsonBright,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Administration",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        val email = currentUser?.email
                        if (!email.isNullOrBlank()) {
                            Text(
                                text = email,
                                color = AdminMuted,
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
                                tint = AdminMuted
                            )
                        }
                        IconButton(onClick = {
                            CommunityRepository.signOutAdmin(context)
                            currentUser = null
                        }) {
                            Icon(
                                imageVector = CineFlowIcons.Logout,
                                contentDescription = "Déconnexion",
                                tint = AdminCrimsonBright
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
                        color = AdminSurface,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, AdminBorder, RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Shield,
                                contentDescription = null,
                                tint = AdminCrimsonBright,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "Connexion administrateur requise",
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Connectez-vous avec votre compte Google administrateur autorisé pour lire les signalements et répondre aux commentaires.",
                                color = AdminMuted,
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
                                colors = ButtonDefaults.buttonColors(containerColor = AdminCrimson),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isSigningIn) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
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
                        onClick = { activeSection = 0 },
                        color = if (activeSection == 0) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 0) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Signal. ($openCount)",
                            color = if (activeSection == 0) Color.White else AdminMuted,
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
                        color = if (activeSection == 1) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 1) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Avis ($unansweredCount)",
                            color = if (activeSection == 1) Color.White else AdminMuted,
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
                        color = if (activeSection == 2) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 2) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "Affiches (${firestorePosterIds.size})",
                            color = if (activeSection == 2) Color.White else AdminMuted,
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
                        color = if (activeSection == 3) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 3) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = if (pendingRequestsCount > 0) "Social (${socialPosts.size}+$pendingRequestsCount)" else "Social (${socialPosts.size})",
                            color = if (activeSection == 3) Color.White else AdminMuted,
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
                        color = if (activeSection == 4) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 4) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = if (monetizationConfig.hasDonateInfo) "Dons ✓" else "Dons",
                            color = if (activeSection == 4) Color.White else AdminMuted,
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
                        color = if (activeSection == 5) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 5) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = if (appUpdateConfig.isUpdateAvailable(com.cineflow.app.BuildConfig.VERSION_CODE)) "MàJ !" else "MàJ & Obsolescence",
                            color = if (activeSection == 5) Color.White else AdminMuted,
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
                        color = if (activeSection == 6) AdminCrimson else AdminSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .border(1.dp, if (activeSection == 6) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                    ) {
                        Text(
                            text = "À propos",
                            color = if (activeSection == 6) Color.White else AdminMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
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
                            selectedContainerColor = AdminCrimson,
                            selectedLabelColor = Color.White,
                            containerColor = AdminSurface,
                            labelColor = AdminMuted
                        )
                    )
                    FilterChip(
                        selected = reportFilter == "resolved",
                        onClick = { reportFilter = "resolved" },
                        label = { Text("Réglés") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AdminCrimson,
                            selectedLabelColor = Color.White,
                            containerColor = AdminSurface,
                            labelColor = AdminMuted
                        )
                    )
                    FilterChip(
                        selected = reportFilter == "all",
                        onClick = { reportFilter = "all" },
                        label = { Text("Tous (${reports.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AdminCrimson,
                            selectedLabelColor = Color.White,
                            containerColor = AdminSurface,
                            labelColor = AdminMuted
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
                            selectedContainerColor = AdminCrimson,
                            selectedLabelColor = Color.White,
                            containerColor = AdminSurface,
                            labelColor = AdminMuted
                        )
                    )
                    FilterChip(
                        selected = commentFilter == "all",
                        onClick = { commentFilter = "all" },
                        label = { Text("Tous (${comments.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AdminCrimson,
                            selectedLabelColor = Color.White,
                            containerColor = AdminSurface,
                            labelColor = AdminMuted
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
                    CircularProgressIndicator(color = AdminCrimson)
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
                            color = AdminSubtle,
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
                                color = AdminSurface,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, AdminBorder, RoundedCornerShape(14.dp))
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
                                            color = Color.White,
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
                                        color = AdminCrimsonBright,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )

                                    if (report.details.isNotBlank()) {
                                        Text(
                                            text = report.details,
                                            color = Color(0xFFE4E4E7),
                                            fontSize = 13.sp
                                        )
                                    }

                                    Text(
                                        text = "${report.visitorLabel} · ${formatCommunityDate(report.createdAt)}",
                                        color = AdminSubtle,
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
                                                focusedBorderColor = AdminCrimson,
                                                unfocusedBorderColor = AdminBorder,
                                                focusedTextColor = Color.White,
                                                unfocusedTextColor = Color.White,
                                                focusedLabelColor = AdminCrimsonBright,
                                                unfocusedLabelColor = AdminMuted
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
                            color = AdminSubtle,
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
                                color = AdminSurface,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, AdminBorder, RoundedCornerShape(14.dp))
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
                                                color = AdminCrimsonBright,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${comment.visitorLabel} · ${formatCommunityDate(comment.createdAt)}",
                                                color = AdminSubtle,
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
                                        color = Color.White,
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
                                            focusedBorderColor = AdminCrimson,
                                            unfocusedBorderColor = AdminBorder,
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White,
                                            focusedLabelColor = AdminCrimsonBright,
                                            unfocusedLabelColor = AdminMuted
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
                                        colors = ButtonDefaults.buttonColors(containerColor = AdminCrimson),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.align(Alignment.End)
                                    ) {
                                        if (isBusy) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = Color.White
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
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        Surface(
                            color = AdminSurface,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, AdminBorder, RoundedCornerShape(16.dp))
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
                                        tint = AdminCrimsonBright,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "Cache d'affiches TMDB -> Firestore",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Text(
                                    text = "Importe les URLs d'affiches TMDB/AniList dans Firestore (/anime_posters). Les utilisateurs chargent ensuite les images directement depuis Firestore puis Room sans rappeler l'API TMDB.",
                                    color = AdminMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = AdminBg,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .border(1.dp, AdminBorder, RoundedCornerShape(10.dp))
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Catalogue", color = AdminSubtle, fontSize = 10.sp)
                                            Text(
                                                text = "$catalogTotalCount",
                                                color = Color.White,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Surface(
                                        color = AdminBg,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .border(1.dp, AdminBorder, RoundedCornerShape(10.dp))
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Firestore", color = AdminSubtle, fontSize = 10.sp)
                                            Text(
                                                text = "${firestorePosterIds.size}",
                                                color = Color(0xFF34D399),
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Surface(
                                        color = AdminBg,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .border(1.dp, AdminBorder, RoundedCornerShape(10.dp))
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text("Cache local", color = AdminSubtle, fontSize = 10.sp)
                                            Text(
                                                text = "$roomPosterCount",
                                                color = AdminCrimsonBright,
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
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Laissez désactivé pour reprendre uniquement les manquants.",
                                            color = AdminSubtle,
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
                                                color = AdminCrimson,
                                                trackColor = AdminBorder,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                            )
                                        } else {
                                            LinearProgressIndicator(
                                                color = AdminCrimson,
                                                trackColor = AdminBorder,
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
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (importCurrentTitle.isNotBlank() && importTotal > 0) {
                                            Text(
                                                text = "En cours : $importCurrentTitle",
                                                color = AdminMuted,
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
                                            colors = ButtonDefaults.buttonColors(containerColor = AdminCrimson),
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
                                                color = AdminCrimsonBright
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = "Synchroniser",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(color = AdminBorder, thickness = 1.dp)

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
                                        color = Color.White,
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
