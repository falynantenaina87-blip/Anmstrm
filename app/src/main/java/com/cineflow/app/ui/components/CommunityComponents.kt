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
import androidx.compose.material.icons.filled.Star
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
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val theme = LocalAnimstreamTheme.current
    val textSec = theme.textOnSurface.copy(alpha = 0.78f)
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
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
        containerColor = theme.surface,
        titleContentColor = theme.textOnSurface,
        textContentColor = theme.textOnSurface.copy(alpha = 0.88f),
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(theme.accent.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = CineFlowIcons.Lock,
                    contentDescription = null,
                    tint = theme.gold,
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
                    color = textSec,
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
                                tint = textSec
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface,
                        focusedLabelColor = theme.gold,
                        unfocusedLabelColor = textSec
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
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.textOnAccent
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Valider", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler", color = textSec)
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
    val theme = LocalAnimstreamTheme.current
    val textSec = theme.textOnSurface.copy(alpha = 0.78f)
    val textDim = theme.textOnSurface.copy(alpha = 0.64f)
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val identity = remember { VisitorIdentityManager.getOrCreateIdentity(context) }

    var selectedReason by remember { mutableStateOf(ReportReason.INDISPONIBLE) }
    var episodeLabel by remember(initialEpisodeLabel) { mutableStateOf(initialEpisodeLabel) }
    var details by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!isSubmitting) onDismiss() }) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, borderCol, RoundedCornerShape(20.dp))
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
                            tint = theme.gold,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Signaler un problème",
                            color = theme.textOnSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = { if (!isSubmitting) onDismiss() },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = textSec)
                    }
                }

                Text(
                    text = "$workTitle · ${identity.visitorLabel}",
                    color = textSec,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReportReason.entries.forEach { reason ->
                        val active = selectedReason == reason
                        Surface(
                            color = if (active) theme.pillHover else theme.surfaceMuted,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    if (active) theme.gold else borderCol,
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
                                    colors = RadioButtonDefaults.colors(selectedColor = theme.accent)
                                )
                                Text(
                                    text = reason.label,
                                    color = theme.textOnSurface,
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
                    placeholder = { Text("Ex. S1 Ép. 4 · Vidmoly", color = textDim) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface,
                        focusedLabelColor = theme.gold,
                        unfocusedLabelColor = textSec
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
                    placeholder = { Text("Décrivez brièvement l’erreur constatée…", color = textDim) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface,
                        focusedLabelColor = theme.gold,
                        unfocusedLabelColor = textSec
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
                    color = textDim,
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
                        Text("Annuler", color = textSec)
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
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = theme.textOnAccent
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
    val theme = LocalAnimstreamTheme.current
    val textSec = theme.textOnSurface.copy(alpha = 0.78f)
    val textDim = theme.textOnSurface.copy(alpha = 0.64f)
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val unreadCount = notifications.count { !it.read }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .border(1.dp, borderCol, RoundedCornerShape(22.dp))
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
                            color = theme.textOnSurface,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$visitorLabel · Suivi de vos signalements",
                            color = textSec,
                            fontSize = 11.sp
                        )
                    }
                    if (unreadCount > 0) {
                        TextButton(onClick = onMarkAllRead) {
                            Text("Tout lire", color = theme.gold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = textSec)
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
                                tint = textDim,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Aucune notification pour le moment.",
                                color = textSec,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "Vos signalements réglés apparaîtront ici.",
                                color = textDim,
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
                            val isAward = notif.workId == "monthly_award"
                            Surface(
                                color = when {
                                    isAward && !notif.read -> Color(0xFFFBBF24).copy(alpha = 0.16f)
                                    isAward -> Color(0xFFFBBF24).copy(alpha = 0.07f)
                                    !notif.read -> theme.pillHover
                                    else -> theme.surfaceMuted
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        1.dp,
                                        when {
                                            isAward -> Color(0xFFFBBF24).copy(alpha = if (!notif.read) 0.7f else 0.35f)
                                            !notif.read -> theme.gold.copy(alpha = 0.55f)
                                            else -> borderCol
                                        },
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
                                                imageVector = if (isAward) Icons.Filled.Star else CineFlowIcons.CheckCircle,
                                                contentDescription = null,
                                                tint = if (isAward) Color(0xFFFBBF24) else Color(0xFF34D399),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = if (isAward) {
                                                    val label = notif.workTitle.ifBlank { "Utilisateur du mois" }
                                                    if (notif.episodeLabel.isNotBlank()) "$label · ${notif.episodeLabel}" else label
                                                } else {
                                                    notif.workTitle.ifBlank { "Signalement réglé" }
                                                },
                                                color = if (isAward) Color(0xFFFDE68A) else theme.textOnSurface,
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
                                                        .background(theme.gold)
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
                                                tint = textDim,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    if (notif.episodeLabel.isNotBlank()) {
                                        Text(
                                            text = notif.episodeLabel,
                                            color = theme.gold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = notif.message,
                                        color = theme.textOnSurface.copy(alpha = 0.88f),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
                                    val dateStr = formatCommunityDate(notif.createdAt)
                                    if (dateStr.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = dateStr,
                                            color = textDim,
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
        val theme = LocalAnimstreamTheme.current
        val textDimOnBg = theme.textOnBg.copy(alpha = 0.68f)
        val textDimOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
        val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            HorizontalDivider(color = theme.textOnBg.copy(alpha = 0.16f))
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
                        tint = theme.gold,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Commentaires (${comments.size})",
                        color = theme.textOnBg,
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
                        tint = theme.gold,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Signaler",
                        color = theme.gold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = "Publier sans compte en tant que $visitorLabel",
                color = textDimOnBg,
                fontSize = 11.sp
            )

            Spacer(Modifier.height(10.dp))

            Surface(
                color = theme.surface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, borderCol, RoundedCornerShape(14.dp))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { if (it.length <= 1000) onDraftChange(it) },
                        enabled = !isPosting,
                        minLines = 2,
                        maxLines = 4,
                        placeholder = {
                            Text("Laisser un avis ou signaler une info…", color = textDimOnSurface, fontSize = 13.sp)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = theme.accent,
                            unfocusedBorderColor = borderCol,
                            focusedTextColor = theme.textOnSurface,
                            unfocusedTextColor = theme.textOnSurface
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
                            color = textDimOnSurface,
                            fontSize = 11.sp
                        )
                        Button(
                            onClick = onPostComment,
                            enabled = !isPosting && draftText.trim().isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.textOnAccent
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            if (isPosting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = theme.textOnAccent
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
                val theme = LocalAnimstreamTheme.current
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = theme.accent, modifier = Modifier.size(22.dp))
                }
            }
        }

        comments.isEmpty() -> {
            item(key = "comments_empty") {
                val theme = LocalAnimstreamTheme.current
                Text(
                    text = "Aucun commentaire pour cet animé pour l’instant.",
                    color = theme.textOnBg.copy(alpha = 0.68f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }

        else -> {
            items(comments, key = { "c_${it.id}" }) { comment ->
                val theme = LocalAnimstreamTheme.current
                val textDim = theme.textOnSurface.copy(alpha = 0.65f)
                val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
                Surface(
                    color = theme.surface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 5.dp)
                        .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = comment.visitorLabel,
                                color = theme.gold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val dateStr = formatCommunityDate(comment.createdAt)
                            val expStr = formatRemainingExpiryLabel(comment.createdAt, comment.expiresAt)
                            val metaLabel = listOf(dateStr, expStr).filter { it.isNotBlank() }.joinToString(" · ")
                            if (metaLabel.isNotBlank()) {
                                Text(
                                    text = metaLabel,
                                    color = textDim,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = comment.content,
                            color = theme.textOnSurface.copy(alpha = 0.90f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )

                        if (comment.adminReply.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                color = theme.surfaceMuted,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, theme.gold.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = CineFlowIcons.Shield,
                                            contentDescription = null,
                                            tint = theme.gold,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "Réponse Administrateur",
                                            color = theme.gold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = comment.adminReply,
                                        color = theme.textOnSurface,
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
