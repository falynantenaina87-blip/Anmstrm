package com.cineflow.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.repository.AnimeComment
import com.cineflow.app.data.repository.AnimeReport
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.icons.CineFlowIcons
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.launch

private val AdminBg = Color(0xFF08090C)
private val AdminSurface = Color(0xFF11131B)
private val AdminBorder = Color(0xFF242938)
private val AdminCrimson = Color(0xFFE11D48)
private val AdminCrimsonBright = Color(0xFFF43F5E)
private val AdminMuted = Color(0xFF94A3B8)
private val AdminSubtle = Color(0xFF64748B)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun mapAdminError(err: Throwable): String {
    if (err is FirebaseFirestoreException && err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
        return "Accès refusé par Firestore. Connectez-vous avec le compte Google administrateur autorisé."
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

    var activeSection by remember { mutableIntStateOf(0) } // 0 = Signalements, 1 = Commentaires
    var reportFilter by remember { mutableStateOf("open") } // open, resolved, all
    var commentFilter by remember { mutableStateOf("unanswered") } // unanswered, all

    var reports by remember { mutableStateOf<List<AnimeReport>>(emptyList()) }
    var comments by remember { mutableStateOf<List<AnimeComment>>(emptyList()) }
    var isLoadingData by remember { mutableStateOf(false) }
    var dataError by remember { mutableStateOf<String?>(null) }

    val noteDrafts = remember { mutableStateMapOf<String, String>() }
    val replyDrafts = remember { mutableStateMapOf<String, String>() }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteComment by remember { mutableStateOf<AnimeComment?>(null) }

    fun refreshAdminData() {
        if (currentUser == null) return
        scope.launch {
            isLoadingData = true
            dataError = null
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
            isLoadingData = false
        }
    }

    LaunchedEffect(currentUser?.uid) {
        if (currentUser != null) {
            refreshAdminData()
        } else {
            reports = emptyList()
            comments = emptyList()
            dataError = null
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = { activeSection = 0 },
                    color = if (activeSection == 0) AdminCrimson else AdminSurface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, if (activeSection == 0) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                ) {
                    Text(
                        text = "Signalements ($openCount)",
                        color = if (activeSection == 0) Color.White else AdminMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                    )
                }
                Surface(
                    onClick = { activeSection = 1 },
                    color = if (activeSection == 1) AdminCrimson else AdminSurface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, if (activeSection == 1) AdminCrimson else AdminBorder, RoundedCornerShape(10.dp))
                ) {
                    Text(
                        text = "Commentaires ($unansweredCount)",
                        color = if (activeSection == 1) Color.White else AdminMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                    )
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
            } else {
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

            if (isLoadingData && reports.isEmpty() && comments.isEmpty()) {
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
            } else {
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
            }
        }
    }
}
