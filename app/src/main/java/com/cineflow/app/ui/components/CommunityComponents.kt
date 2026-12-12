package com.cineflow.app.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.AdminAccessVerifier
import com.cineflow.app.data.local.VisitorIdentityManager
import com.cineflow.app.data.repository.AnimeComment
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.data.repository.ReportReason
import com.cineflow.app.data.repository.VisitorNotification
import com.cineflow.app.ui.icons.CineFlowIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SurfaceBg = Color(0xFF11131B)
private val SurfaceMuted = Color(0xFF171A24)
private val BorderCol = Color(0xFF242938)
private val Crimson = Color(0xFFE11D48)
private val CrimsonLight = Color(0xFFF43F5E)
private val TextSec = Color(0xFF94A3B8)
private val TextDim = Color(0xFF64748B)

fun formatCommunityDate(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.FRENCH).format(Date(timestampMs))
    }.getOrDefault("")
}

fun formatRemainingExpiryLabel(createdAtMs: Long, expiresAtMs: Long = 0L): String {
    val effectiveExpiry = if (expiresAtMs > 0L) expiresAtMs
    else if (createdAtMs > 0L) createdAtMs + CommunityRepository.COMMUNITY_TTL_MS
    else return ""
    val remainingMs = (effectiveExpiry - System.currentTimeMillis()).coerceAtLeast(0L)
    val days = ((remainingMs + 86_399_999L) / 86_400_000L).toInt()
    return when {
        days <= 0 -> "Expire bientôt"
        days == 1 -> "Expire dans 1j"
        else -> "Expire dans ${days}j"
    }
}

@Composable
fun AdminAccessDialog(
    onDismiss: () -> Unit,
    onUnlockSuccess: () -> Unit
) {
    val context = LocalContext.current
    var code by remember { mutableStateOf("") }
    var showCode by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var lockSeconds by remember { mutableIntStateOf(AdminAccessVerifier.remainingLockSeconds(context)) }

    LaunchedEffect(lockSeconds) {
        if (lockSeconds > 0) {
            delay(1000L)
            lockSeconds = AdminAccessVerifier.remainingLockSeconds(context)
            if (lockSeconds == 0) {
                errorMsg = null
            }
        }
    }

    fun submit() {
        val result = AdminAccessVerifier.verifyCode(context, code)
        result.onSuccess {
            errorMsg = null
            onUnlockSuccess()
        }.onFailure { err ->
            errorMsg = err.message ?: "Code invalide."
            lockSeconds = AdminAccessVerifier.remainingLockSeconds(context)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceBg,
        titleContentColor = Color.White,
        textContentColor = Color(0xFFE4E4E7),
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0x26E11D48)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = CineFlowIcons.Lock,
                    contentDescription = null,
                    tint = CrimsonLight,
                    modifier = Modifier.size(22.dp)
                )
            }
        },
        title = {
            Text(
                text = "Accès administrateur",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (AdminAccessVerifier.isConfigured()) {
                        "Saisissez votre code d’accès pour ouvrir l’espace administrateur."
                    } else {
                        "Ce build APK ne contient pas encore le secret ADMIN_ACCESS_CODE configuré sur GitHub."
                    },
                    color = TextSec,
                    fontSize = 13.sp
                )

                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        errorMsg = null
                    },
                    enabled = AdminAccessVerifier.isConfigured() && lockSeconds == 0,
                    singleLine = true,
                    label = { Text("Code d’accès") },
                    visualTransformation = if (showCode) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        IconButton(onClick = { showCode = !showCode }) {
                            Icon(
                                imageVector = if (showCode) CineFlowIcons.VisibilityOff else CineFlowIcons.Visibility,
                                contentDescription = if (showCode) "Masquer" else "Afficher",
                                tint = TextSec
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Crimson,
                        unfocusedBorderColor = BorderCol,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedLabelColor = CrimsonLight,
                        unfocusedLabelColor = TextSec
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (!errorMsg.isNullOrBlank()) {
                    Text(
                        text = errorMsg.orEmpty(),
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                } else if (lockSeconds > 0) {
                    Text(
                        text = "Accès temporairement bloqué (${lockSeconds}s).",
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = AdminAccessVerifier.isConfigured() && lockSeconds == 0 && code.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Valider", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler", color = TextSec)
            }
        }
    )
}

@Composable
fun ReportDialog(
    workId: String,
    workTitle: String,
    initialEpisodeLabel: String = "",
    onDismiss: () -> Unit,
    onSubmitted: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val identity = remember { VisitorIdentityManager.getOrCreateIdentity(context) }

    var selectedReason by remember { mutableStateOf(ReportReason.INDISPONIBLE) }
    var episodeLabel by remember(initialEpisodeLabel) { mutableStateOf(initialEpisodeLabel) }
    var details by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!isSubmitting) onDismiss() }) {
        Surface(
            color = SurfaceBg,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, BorderCol, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Flag,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Signaler un problème",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = { if (!isSubmitting) onDismiss() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = TextSec)
                    }
                }

                Text(
                    text = "$workTitle · ${identity.visitorLabel}",
                    color = TextSec,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReportReason.entries.forEach { reason ->
                        val active = selectedReason == reason
                        Surface(
                            color = if (active) Color(0xFF1F1420) else Color(0xFF08090C),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (active) Crimson else BorderCol,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable(enabled = !isSubmitting) { selectedReason = reason }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = active,
                                    onClick = { if (!isSubmitting) selectedReason = reason },
                                    colors = RadioButtonDefaults.colors(selectedColor = Crimson)
                                )
                                Text(
                                    text = reason.label,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = episodeLabel,
                    onValueChange = { if (it.length <= 120) episodeLabel = it },
                    enabled = !isSubmitting,
                    singleLine = true,
                    label = { Text("Épisode / serveur concerné (optionnel)") },
                    placeholder = { Text("Ex. S1 Ép. 4 · Vidmoly", color = TextDim) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Crimson,
                        unfocusedBorderColor = BorderCol,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedLabelColor = CrimsonLight,
                        unfocusedLabelColor = TextSec
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = details,
                    onValueChange = { if (it.length <= 1000) details = it },
                    enabled = !isSubmitting,
                    minLines = 2,
                    maxLines = 4,
                    label = { Text("Précisions (optionnel)") },
                    placeholder = { Text("Décrivez brièvement l’erreur constatée…", color = TextDim) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Crimson,
                        unfocusedBorderColor = BorderCol,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedLabelColor = CrimsonLight,
                        unfocusedLabelColor = TextSec
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage.orEmpty(),
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp
                    )
                }

                Text(
                    text = "Vous recevrez une notification dès que l’administrateur aura réglé ce signalement.",
                    color = TextDim,
                    fontSize = 11.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        enabled = !isSubmitting,
                        onClick = onDismiss
                    ) {
                        Text("Annuler", color = TextSec)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !isSubmitting,
                        onClick = {
                            if (!FirebaseCommunityClient.isConfigured(context)) {
                                errorMessage = "Service de signalement non configuré dans ce build."
                                return@Button
                            }
                            scope.launch {
                                isSubmitting = true
                                errorMessage = null
                                runCatching {
                                    CommunityRepository.createReport(
                                        context = context,
                                        workId = workId,
                                        workTitle = workTitle,
                                        episodeLabel = episodeLabel,
                                        reason = selectedReason,
                                        details = details
                                    )
                                }.onSuccess {
                                    isSubmitting = false
                                    Toast.makeText(
                                        context,
                                        "Signalement envoyé. Vous serez notifié une fois réglé.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    onSubmitted()
                                    onDismiss()
                                }.onFailure { err ->
                                    isSubmitting = false
                                    errorMessage = err.localizedMessage ?: "Échec de l’envoi du signalement."
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Envoyer", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationsDialog(
    notifications: List<VisitorNotification>,
    visitorLabel: String,
    onDismiss: () -> Unit,
    onMarkRead: (VisitorNotification) -> Unit,
    onMarkAllRead: () -> Unit,
    onDelete: (VisitorNotification) -> Unit
) {
    val unreadCount = notifications.count { !it.read }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = SurfaceBg,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .border(1.dp, BorderCol, RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Notifications",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$visitorLabel · Suivi de vos signalements",
                            color = TextSec,
                            fontSize = 11.sp
                        )
                    }
                    if (unreadCount > 0) {
                        TextButton(onClick = onMarkAllRead) {
                            Text("Tout lire", color = CrimsonLight, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = TextSec)
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (notifications.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = CineFlowIcons.Notifications,
                                contentDescription = null,
                                tint = TextDim,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Aucune notification pour le moment.",
                                color = TextSec,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "Vos signalements réglés apparaîtront ici.",
                                color = TextDim,
                                fontSize = 11.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(notifications, key = { it.id }) { notif ->
                            Surface(
                                color = if (!notif.read) Color(0xFF1F1420) else Color(0xFF0B0D13),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        if (!notif.read) Color(0x66E11D48) else BorderCol,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable {
                                        if (!notif.read) onMarkRead(notif)
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = CineFlowIcons.CheckCircle,
                                                contentDescription = null,
                                                tint = Color(0xFF34D399),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = notif.workTitle.ifBlank { "Signalement réglé" },
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!notif.read) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(CrimsonLight)
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { onDelete(notif) },
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Icon(
                                                imageVector = CineFlowIcons.Delete,
                                                contentDescription = "Supprimer",
                                                tint = TextDim,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    if (notif.episodeLabel.isNotBlank()) {
                                        Text(
                                            text = notif.episodeLabel,
                                            color = CrimsonLight,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = notif.message,
                                        color = Color(0xFFE4E4E7),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
                                    val dateStr = formatCommunityDate(notif.createdAt)
                                    if (dateStr.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = dateStr,
                                            color = TextDim,
                                            fontSize = 10.sp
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

fun LazyListScope.workCommentsSectionItems(
    comments: List<AnimeComment>,
    isLoading: Boolean,
    error: String?,
    visitorLabel: String,
    draftText: String,
    isPosting: Boolean,
    onDraftChange: (String) -> Unit,
    onPostComment: () -> Unit,
    onOpenReport: () -> Unit
) {
    item(key = "community_header") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            HorizontalDivider(color = BorderCol)
            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Comment,
                        contentDescription = null,
                        tint = CrimsonLight,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Commentaires (${comments.size})",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = onOpenReport,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Flag,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Signaler",
                        color = Color(0xFFFDE68A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = "Publier sans compte en tant que $visitorLabel",
                color = TextDim,
                fontSize = 11.sp
            )

            Spacer(Modifier.height(10.dp))

            Surface(
                color = SurfaceBg,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, BorderCol, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { if (it.length <= 1000) onDraftChange(it) },
                        enabled = !isPosting,
                        minLines = 2,
                        maxLines = 4,
                        placeholder = {
                            Text("Laisser un avis ou signaler une info…", color = TextDim, fontSize = 13.sp)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Crimson,
                            unfocusedBorderColor = BorderCol,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${draftText.length}/1000",
                            color = TextDim,
                            fontSize = 11.sp
                        )
                        Button(
                            onClick = onPostComment,
                            enabled = !isPosting && draftText.trim().isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            if (isPosting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                            } else {
                                Icon(
                                    imageVector = CineFlowIcons.Send,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Publier", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = error,
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.sp
                )
            }
        }
    }

    when {
        isLoading && comments.isEmpty() -> {
            item(key = "comments_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Crimson, modifier = Modifier.size(22.dp))
                }
            }
        }

        comments.isEmpty() -> {
            item(key = "comments_empty") {
                Text(
                    text = "Aucun commentaire pour cet animé pour l’instant.",
                    color = TextDim,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }

        else -> {
            items(comments, key = { "c_${it.id}" }) { comment ->
                Surface(
                    color = SurfaceBg,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 5.dp)
                        .border(1.dp, BorderCol, RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = comment.visitorLabel,
                                color = CrimsonLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val dateStr = formatCommunityDate(comment.createdAt)
                            val expStr = formatRemainingExpiryLabel(comment.createdAt, comment.expiresAt)
                            val metaLabel = listOf(dateStr, expStr).filter { it.isNotBlank() }.joinToString(" · ")
                            if (metaLabel.isNotBlank()) {
                                Text(
                                    text = metaLabel,
                                    color = TextDim,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = comment.content,
                            color = Color(0xFFE4E4E7),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )

                        if (comment.adminReply.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                color = Color(0xFF1A1220),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, Color(0x55E11D48), RoundedCornerShape(10.dp))
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = CineFlowIcons.Shield,
                                            contentDescription = null,
                                            tint = CrimsonLight,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "Réponse Administrateur",
                                            color = CrimsonLight,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = comment.adminReply,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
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
