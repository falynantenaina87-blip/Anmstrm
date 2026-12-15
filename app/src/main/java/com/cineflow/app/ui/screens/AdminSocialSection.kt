package com.cineflow.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.window.Dialog
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.toGroupedWork
import com.cineflow.app.data.repository.AnimeRequest
import com.cineflow.app.data.repository.AnimeRequestStatus
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.data.repository.SocialComment
import com.cineflow.app.data.repository.SocialPost
import com.cineflow.app.data.repository.SocialPostDraft
import com.cineflow.app.data.repository.SocialPostType
import com.cineflow.app.data.repository.SocialRepository
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

@Composable
fun AdminSocialPanel(
    posts: List<SocialPost>,
    requests: List<AnimeRequest>,
    onPostsChanged: (List<SocialPost>) -> Unit,
    onRequestsChanged: (List<AnimeRequest>) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val skyAccent = if (theme.textOnSurface == Color.White) Color(0xFF38BDF8) else Color(0xFF0369A1)

    var subMode by remember { mutableIntStateOf(0) } // 0 = Publications, 1 = Demandes
    var composerDraft by remember { mutableStateOf<SocialPostDraft?>(null) }
    var moderatingPost by remember { mutableStateOf<SocialPost?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    val requestNoteDrafts = remember { mutableStateMapOf<String, String>() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val pendingReqCount = requests.count { it.status == AnimeRequestStatus.PENDING }
            FilterChip(
                selected = subMode == 0,
                onClick = { subMode = 0 },
                label = { Text("Publications (${posts.size})") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = theme.accent,
                    selectedLabelColor = theme.textOnAccent,
                    containerColor = theme.surface,
                    labelColor = mutedOnSurface
                )
            )
            FilterChip(
                selected = subMode == 1,
                onClick = { subMode = 1 },
                label = { Text("Demandes ($pendingReqCount)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = theme.accent,
                    selectedLabelColor = theme.textOnAccent,
                    containerColor = theme.surface,
                    labelColor = mutedOnSurface
                )
            )
        }

        Spacer(Modifier.height(8.dp))

        if (subMode == 0) {
            Button(
                onClick = { composerDraft = SocialPostDraft() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.textOnAccent
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = CineFlowIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Publier dans Social (Annonce, Sondage, Quiz, Vidéo)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(10.dp))

            if (posts.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Aucune publication Social pour l'instant.",
                        color = subtleOnSurface,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(posts, key = { it.id }) { post ->
                        val isBusy = busyId == post.id
                        Surface(
                            color = theme.surface,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = buildString {
                                            append(post.postType.label.uppercase())
                                            if (post.pinned) append(" · 📌 ÉPINGLÉ")
                                        },
                                        color = theme.gold,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                    Text(
                                        text = formatCommunityDate(post.createdAt),
                                        color = subtleOnSurface,
                                        fontSize = 10.sp
                                    )
                                }

                                Text(
                                    text = post.title,
                                    color = theme.textOnSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                if (post.content.isNotBlank()) {
                                    Text(
                                        text = post.content,
                                        color = mutedOnSurface,
                                        fontSize = 12.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Text(
                                    text = buildString {
                                        append("❤️ ${post.likeCount} · 💬 ${post.commentCount}")
                                        if (post.pollOptions.isNotEmpty()) append(" · 🗳 ${post.totalVotes} votes")
                                        if (post.linkedWorkTitle.isNotBlank()) append(" · 🎬 ${post.linkedWorkTitle}")
                                        if (post.videoUrl.isNotBlank()) append(" · 🎥 Vidéo")
                                    },
                                    color = skyAccent,
                                    fontSize = 11.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                busyId = post.id
                                                runCatching {
                                                    SocialRepository.togglePinSocialPostAsAdmin(
                                                        context,
                                                        post.id,
                                                        !post.pinned
                                                    )
                                                }.onSuccess {
                                                    val updated = posts.map { item ->
                                                        if (item.id == post.id) item.copy(pinned = !post.pinned) else item
                                                    }.sortedWith(
                                                        compareByDescending<SocialPost> { it.pinned }
                                                            .thenByDescending { it.createdAt }
                                                    )
                                                    onPostsChanged(updated)
                                                }.onFailure(onError)
                                                busyId = null
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = if (post.pinned) "Désépingler" else "Épingler",
                                            color = theme.textOnSurface,
                                            fontSize = 11.sp
                                        )
                                    }

                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            composerDraft = SocialPostDraft(
                                                id = post.id,
                                                postType = post.postType,
                                                title = post.title,
                                                content = post.content,
                                                imageUrl = post.imageUrl,
                                                videoUrl = post.videoUrl,
                                                linkedWorkId = post.linkedWorkId,
                                                linkedWorkTitle = post.linkedWorkTitle,
                                                allowDownloadButton = post.allowDownloadButton,
                                                actionLabel = post.actionLabel,
                                                actionUrl = post.actionUrl,
                                                pinned = post.pinned,
                                                pollOptions = if (post.pollOptions.size >= 2) post.pollOptions else listOf("", ""),
                                                quizCorrectIndex = post.quizCorrectIndex.coerceAtLeast(0),
                                                quizExplanation = post.quizExplanation
                                            )
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Modifier", color = theme.textOnSurface, fontSize = 11.sp)
                                    }

                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = { moderatingPost = post },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Débat (${post.commentCount})", color = skyAccent, fontSize = 11.sp)
                                    }

                                    IconButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                busyId = post.id
                                                runCatching {
                                                    SocialRepository.deleteSocialPostAsAdmin(context, post.id)
                                                }.onSuccess {
                                                    onPostsChanged(posts.filterNot { it.id == post.id })
                                                    Toast.makeText(context, "Publication supprimée.", Toast.LENGTH_SHORT).show()
                                                }.onFailure(onError)
                                                busyId = null
                                            }
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = CineFlowIcons.Delete,
                                            contentDescription = "Supprimer",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (requests.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Aucune suggestion visiteur pour le moment.",
                        color = subtleOnSurface,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(requests, key = { it.id }) { req ->
                        val isBusy = busyId == req.id
                        val noteDraft = requestNoteDrafts[req.id] ?: req.adminNote
                        Surface(
                            color = theme.surface,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${req.category.label} · 👍 ${req.upvoteCount} · ${req.visitorLabel}",
                                        color = skyAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    IconButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                busyId = req.id
                                                runCatching {
                                                    SocialRepository.deleteAnimeRequestAsAdmin(context, req.id)
                                                }.onSuccess {
                                                    onRequestsChanged(requests.filterNot { it.id == req.id })
                                                }.onFailure(onError)
                                                busyId = null
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = CineFlowIcons.Delete,
                                            contentDescription = "Supprimer",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = req.title,
                                    color = theme.textOnSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                if (req.details.isNotBlank()) {
                                    Text(
                                        text = req.details,
                                        color = mutedOnSurface,
                                        fontSize = 12.sp
                                    )
                                }

                                OutlinedTextField(
                                    value = noteDraft,
                                    onValueChange = { if (it.length <= 400) requestNoteDrafts[req.id] = it },
                                    enabled = !isBusy,
                                    singleLine = true,
                                    label = { Text("Note admin (visible par les visiteurs)") },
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

                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(AnimeRequestStatus.entries) { status ->
                                        val active = req.status == status
                                        Surface(
                                            onClick = {
                                                if (!isBusy) {
                                                    scope.launch {
                                                        busyId = req.id
                                                        runCatching {
                                                            SocialRepository.updateAnimeRequestStatusAsAdmin(
                                                                context,
                                                                req.id,
                                                                status,
                                                                noteDraft
                                                            )
                                                        }.onSuccess {
                                                            onRequestsChanged(
                                                                requests.map { item ->
                                                                    if (item.id == req.id) {
                                                                        item.copy(status = status, adminNote = noteDraft.trim())
                                                                    } else item
                                                                }
                                                            )
                                                            Toast.makeText(context, "Statut mis à jour : ${status.label}", Toast.LENGTH_SHORT).show()
                                                        }.onFailure(onError)
                                                        busyId = null
                                                    }
                                                }
                                            },
                                            color = if (active) theme.accent else theme.surfaceMuted,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.border(
                                                1.dp,
                                                if (active) theme.accent else borderCol,
                                                RoundedCornerShape(8.dp)
                                            )
                                        ) {
                                            Text(
                                                text = status.label,
                                                color = if (active) theme.textOnAccent else theme.textOnSurface,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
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

    composerDraft?.let { draft ->
        AdminSocialComposerDialog(
            initialDraft = draft,
            onDismiss = { composerDraft = null },
            onSaved = { saved ->
                val updated = if (posts.any { it.id == saved.id }) {
                    posts.map { if (it.id == saved.id) saved else it }
                } else {
                    listOf(saved) + posts
                }.sortedWith(
                    compareByDescending<SocialPost> { it.pinned }
                        .thenByDescending { it.createdAt }
                )
                onPostsChanged(updated)
                composerDraft = null
                Toast.makeText(context, "Publication enregistrée dans Social !", Toast.LENGTH_SHORT).show()
            },
            onError = onError
        )
    }

    moderatingPost?.let { post ->
        AdminSocialCommentsDialog(
            post = post,
            onDismiss = { moderatingPost = null },
            onCommentDeleted = {
                val updated = posts.map { item ->
                    if (item.id == post.id) {
                        item.copy(commentCount = (item.commentCount - 1).coerceAtLeast(0))
                    } else item
                }
                onPostsChanged(updated)
                moderatingPost = updated.firstOrNull { it.id == post.id }
            },
            onError = onError
        )
    }
}

@Composable
private fun AdminSocialComposerDialog(
    initialDraft: SocialPostDraft,
    onDismiss: () -> Unit,
    onSaved: (SocialPost) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val skyAccent = if (theme.textOnSurface == Color.White) Color(0xFF38BDF8) else Color(0xFF0369A1)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = theme.accent,
        unfocusedBorderColor = borderCol,
        focusedTextColor = theme.textOnSurface,
        unfocusedTextColor = theme.textOnSurface,
        focusedLabelColor = theme.gold,
        unfocusedLabelColor = mutedOnSurface
    )

    var postType by remember(initialDraft) { mutableStateOf(initialDraft.postType) }
    var title by remember(initialDraft) { mutableStateOf(initialDraft.title) }
    var content by remember(initialDraft) { mutableStateOf(initialDraft.content) }
    var imageUrl by remember(initialDraft) { mutableStateOf(initialDraft.imageUrl) }
    var videoUrl by remember(initialDraft) { mutableStateOf(initialDraft.videoUrl) }
    var linkedWorkId by remember(initialDraft) { mutableStateOf(initialDraft.linkedWorkId) }
    var linkedWorkTitle by remember(initialDraft) { mutableStateOf(initialDraft.linkedWorkTitle) }
    var allowDownloadButton by remember(initialDraft) { mutableStateOf(initialDraft.allowDownloadButton) }
    var actionLabel by remember(initialDraft) { mutableStateOf(initialDraft.actionLabel) }
    var actionUrl by remember(initialDraft) { mutableStateOf(initialDraft.actionUrl) }
    var pinned by remember(initialDraft) { mutableStateOf(initialDraft.pinned) }
    var pollOptions by remember(initialDraft) {
        mutableStateOf(
            if (initialDraft.pollOptions.size >= 2) initialDraft.pollOptions else listOf("", "")
        )
    }
    var quizCorrectIndex by remember(initialDraft) { mutableIntStateOf(initialDraft.quizCorrectIndex) }
    var quizExplanation by remember(initialDraft) { mutableStateOf(initialDraft.quizExplanation) }
    var showVideoHelp by remember { mutableStateOf(false) }
    var showAnimePicker by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!isSaving) onDismiss() }) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .border(1.dp, borderCol, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (initialDraft.id == null) "Nouvelle publication Social" else "Modifier la publication",
                        color = theme.textOnSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = { if (!isSaving) onDismiss() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = mutedOnSurface)
                    }
                }

                Spacer(Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Type de publication", color = mutedOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(SocialPostType.entries) { type ->
                            val selected = postType == type
                            Surface(
                                onClick = { if (!isSaving) postType = type },
                                color = if (selected) theme.accent else theme.surfaceMuted,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (selected) theme.accent else borderCol,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = type.label,
                                    color = if (selected) theme.textOnAccent else theme.textOnSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Épingler en haut du fil", color = theme.textOnSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Switch(checked = pinned, onCheckedChange = { pinned = it }, enabled = !isSaving)
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = { if (it.length <= 180) title = it },
                        enabled = !isSaving,
                        singleLine = true,
                        label = { Text("Titre") },
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = content,
                        onValueChange = { if (it.length <= 3000) content = it },
                        enabled = !isSaving,
                        minLines = 2,
                        maxLines = 5,
                        label = { Text("Texte / Description") },
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Sélecteur animé du catalogue
                    Surface(
                        color = theme.surfaceMuted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (linkedWorkTitle.isNotBlank()) {
                                        "Animé lié : $linkedWorkTitle"
                                    } else {
                                        "Lier un animé (boutons Regarder / Télécharger)"
                                    },
                                    color = if (linkedWorkTitle.isNotBlank()) skyAccent else mutedOnSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (linkedWorkId.isNotBlank()) {
                                    TextButton(onClick = {
                                        linkedWorkId = ""
                                        linkedWorkTitle = ""
                                    }) {
                                        Text("Retirer", color = Color(0xFFFCA5A5), fontSize = 11.sp)
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = { showAnimePicker = true },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Choisir un animé du catalogue", color = theme.textOnSurface, fontSize = 11.sp)
                            }
                            if (linkedWorkId.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Afficher bouton Télécharger", color = theme.textOnSurface, fontSize = 11.sp)
                                    Switch(
                                        checked = allowDownloadButton,
                                        onCheckedChange = { allowDownloadButton = it },
                                        enabled = !isSaving
                                    )
                                }
                            }
                        }
                    }

                    if (postType == SocialPostType.POLL || postType == SocialPostType.QUIZ) {
                        Surface(
                            color = theme.surfaceMuted,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (postType == SocialPostType.QUIZ) {
                                        "Choix du Quiz (touchez le rond pour marquer la bonne réponse)"
                                    } else {
                                        "Choix du Sondage (2 à 5 options)"
                                    },
                                    color = theme.gold,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                pollOptions.forEachIndexed { idx, opt ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (postType == SocialPostType.QUIZ) {
                                            RadioButton(
                                                selected = quizCorrectIndex == idx,
                                                onClick = { quizCorrectIndex = idx },
                                                colors = RadioButtonDefaults.colors(selectedColor = Color(0xFF10B981))
                                            )
                                        }
                                        OutlinedTextField(
                                            value = opt,
                                            onValueChange = { nextVal ->
                                                if (nextVal.length <= 100) {
                                                    pollOptions = pollOptions.toMutableList().also { it[idx] = nextVal }
                                                }
                                            },
                                            singleLine = true,
                                            label = { Text("Option ${idx + 1}") },
                                            colors = fieldColors,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (pollOptions.size > 2) {
                                            IconButton(
                                                onClick = {
                                                    pollOptions = pollOptions.toMutableList().also { it.removeAt(idx) }
                                                    if (quizCorrectIndex >= pollOptions.size) {
                                                        quizCorrectIndex = 0
                                                    }
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Default.Close, contentDescription = "Retirer", tint = mutedOnSurface)
                                            }
                                        }
                                    }
                                }

                                if (pollOptions.size < 5) {
                                    TextButton(onClick = { pollOptions = pollOptions + "" }) {
                                        Text("+ Ajouter une option", color = skyAccent, fontSize = 11.sp)
                                    }
                                }

                                if (postType == SocialPostType.QUIZ) {
                                    OutlinedTextField(
                                        value = quizExplanation,
                                        onValueChange = { if (it.length <= 600) quizExplanation = it },
                                        minLines = 2,
                                        maxLines = 3,
                                        label = { Text("Explication révélée après réponse (optionnel)") },
                                        colors = fieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    // Lien Vidéo externe auto-play + Guide intégré
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Lien Vidéo externe (auto-play)", color = mutedOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = if (showVideoHelp) "Masquer l'aide" else "Où héberger ?",
                                color = skyAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { showVideoHelp = !showVideoHelp }
                            )
                        }
                        if (showVideoHelp) {
                            Surface(
                                color = Color(0xFF0E1726),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, Color(0x4438BDF8), RoundedCornerShape(10.dp))
                            ) {
                                Text(
                                    text = "• Catbox.moe (Recommandé, 200 Mo MP4 direct, 0 pub)\n• Streamable.com (lien streamable.com/xxx converti automatiquement)\n• Archive.org (illimité, permanent, MP4)\n• YouTube / Shorts / Dropbox / Google Drive",
                                    color = Color(0xFFBAE6FD),
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        OutlinedTextField(
                            value = videoUrl,
                            onValueChange = { if (it.length <= 500) videoUrl = it },
                            enabled = !isSaving,
                            singleLine = true,
                            placeholder = { Text("https://files.catbox.moe/....mp4", color = subtleOnSurface, fontSize = 12.sp) },
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = imageUrl,
                        onValueChange = { if (it.length <= 500) imageUrl = it },
                        enabled = !isSaving,
                        singleLine = true,
                        label = { Text("Image / Affiche HTTPS (optionnel)") },
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = actionLabel,
                            onValueChange = { if (it.length <= 60) actionLabel = it },
                            enabled = !isSaving,
                            singleLine = true,
                            label = { Text("Bouton lien (ex. MAJ)") },
                            colors = fieldColors,
                            modifier = Modifier.weight(0.9f)
                        )
                        OutlinedTextField(
                            value = actionUrl,
                            onValueChange = { if (it.length <= 500) actionUrl = it },
                            enabled = !isSaving,
                            singleLine = true,
                            label = { Text("URL HTTPS du bouton") },
                            colors = fieldColors,
                            modifier = Modifier.weight(1.3f)
                        )
                    }
                }

                if (!localError.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(localError.orEmpty(), color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(enabled = !isSaving, onClick = onDismiss) {
                        Text("Annuler", color = mutedOnSurface)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !isSaving && title.trim().isNotEmpty(),
                        onClick = {
                            scope.launch {
                                isSaving = true
                                localError = null
                                runCatching {
                                    SocialRepository.saveSocialPostAsAdmin(
                                        context = context,
                                        draft = SocialPostDraft(
                                            id = initialDraft.id,
                                            postType = postType,
                                            title = title,
                                            content = content,
                                            imageUrl = imageUrl,
                                            videoUrl = videoUrl,
                                            linkedWorkId = linkedWorkId,
                                            linkedWorkTitle = linkedWorkTitle,
                                            allowDownloadButton = allowDownloadButton,
                                            actionLabel = actionLabel,
                                            actionUrl = actionUrl,
                                            pinned = pinned,
                                            pollOptions = pollOptions,
                                            quizCorrectIndex = quizCorrectIndex,
                                            quizExplanation = quizExplanation
                                        )
                                    )
                                }.onSuccess { saved ->
                                    isSaving = false
                                    onSaved(saved)
                                }.onFailure { err ->
                                    isSaving = false
                                    localError = err.localizedMessage ?: "Échec de publication."
                                    onError(err)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        )
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = theme.textOnAccent
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("Publier", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showAnimePicker) {
        CatalogAnimePickerDialog(
            onDismiss = { showAnimePicker = false },
            onSelected = { work ->
                linkedWorkId = CommunityRepository.sanitizeId(work.id)
                linkedWorkTitle = work.titreSerie
                if (imageUrl.isBlank() && work.posterUrl.startsWith("https://")) {
                    imageUrl = work.posterUrl
                }
                showAnimePicker = false
            }
        )
    }
}

@Composable
private fun CatalogAnimePickerDialog(
    onDismiss: () -> Unit,
    onSelected: (GroupedWork) -> Unit
) {
    val context = LocalContext.current
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    var query by remember { mutableStateOf("") }
    var allWorks by remember { mutableStateOf<List<GroupedWork>>(emptyList()) }

    LaunchedEffect(Unit) {
        val entities = runCatching {
            AppDatabase.getDatabase(context).cachedWorkDao().getAllAtoZ()
        }.getOrDefault(emptyList())
        allWorks = entities.map { it.toGroupedWork() }
    }

    val filtered = remember(allWorks, query) {
        val q = query.trim()
        if (q.isBlank()) allWorks.take(40)
        else allWorks.filter { it.titreSerie.contains(q, ignoreCase = true) }.take(40)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .border(1.dp, borderCol, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Choisir un animé", color = theme.textOnSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Rechercher dans le catalogue…", color = subtleOnSurface, fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = theme.gold) },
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
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.id }) { work ->
                        Surface(
                            onClick = { onSelected(work) },
                            color = theme.surfaceMuted,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                        ) {
                            Text(
                                text = work.titreSerie,
                                color = theme.textOnSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminSocialCommentsDialog(
    post: SocialPost,
    onDismiss: () -> Unit,
    onCommentDeleted: () -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)

    var comments by remember(post.id) { mutableStateOf<List<SocialComment>>(emptyList()) }
    var isLoading by remember(post.id) { mutableStateOf(true) }
    var busyId by remember { mutableStateOf<String?>(null) }
    val replyDrafts = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(post.id) {
        isLoading = true
        runCatching { SocialRepository.fetchPostComments(context, post.id) }
            .onSuccess { list ->
                comments = list
                list.forEach { c ->
                    if (c.adminReply.isNotBlank()) replyDrafts[c.id] = c.adminReply
                }
            }
            .onFailure(onError)
        isLoading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .border(1.dp, borderCol, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Modération · ${post.title}",
                        color = theme.textOnSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = mutedOnSurface)
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = theme.accent)
                    }
                } else if (comments.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Aucun commentaire.", color = subtleOnSurface, fontSize = 12.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(comments, key = { it.id }) { comment ->
                            val isBusy = busyId == comment.id
                            val draft = replyDrafts[comment.id] ?: ""
                            Surface(
                                color = theme.surfaceMuted,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = comment.visitorLabel,
                                            color = theme.gold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        IconButton(
                                            enabled = !isBusy,
                                            onClick = {
                                                scope.launch {
                                                    busyId = comment.id
                                                    runCatching {
                                                        SocialRepository.deleteSocialCommentAsAdmin(
                                                            context,
                                                            post.id,
                                                            comment.id
                                                        )
                                                    }.onSuccess {
                                                        comments = comments.filterNot { it.id == comment.id }
                                                        onCommentDeleted()
                                                    }.onFailure(onError)
                                                    busyId = null
                                                }
                                            },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(
                                                imageVector = CineFlowIcons.Delete,
                                                contentDescription = "Supprimer",
                                                tint = Color(0xFFF87171),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }

                                    Text(comment.content, color = theme.textOnSurface, fontSize = 12.sp)

                                    OutlinedTextField(
                                        value = draft,
                                        onValueChange = { if (it.length <= 1000) replyDrafts[comment.id] = it },
                                        enabled = !isBusy,
                                        singleLine = true,
                                        label = { Text("Réponse admin") },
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
                                        enabled = !isBusy && draft.trim().isNotEmpty(),
                                        onClick = {
                                            scope.launch {
                                                busyId = comment.id
                                                runCatching {
                                                    SocialRepository.replyToSocialCommentAsAdmin(
                                                        context,
                                                        post.id,
                                                        comment.id,
                                                        draft
                                                    )
                                                }.onSuccess {
                                                    comments = comments.map { item ->
                                                        if (item.id == comment.id) {
                                                            item.copy(adminReply = draft.trim())
                                                        } else item
                                                    }
                                                    Toast.makeText(context, "Réponse publiée.", Toast.LENGTH_SHORT).show()
                                                }.onFailure(onError)
                                                busyId = null
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = theme.accent,
                                            contentColor = theme.textOnAccent
                                        ),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.align(Alignment.End)
                                    ) {
                                        Text("Répondre", fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
