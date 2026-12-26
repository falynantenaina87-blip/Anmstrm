package com.cineflow.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.repository.AnalyticsUserItem
import com.cineflow.app.data.repository.BroadcastNotificationConfig
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.data.repository.RemoteControlConfig
import com.cineflow.app.data.repository.RemoteControlRepository
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

@Composable
fun AdminRemoteControlTab(
    initialRemote: RemoteControlConfig,
    initialBroadcast: BroadcastNotificationConfig,
    knownUsers: List<AnalyticsUserItem> = emptyList(),
    onRemoteSaved: (RemoteControlConfig) -> Unit,
    onBroadcastSaved: (BroadcastNotificationConfig) -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = LocalAnimstreamTheme.current

    var draft by remember { mutableStateOf(initialRemote) }
    var disabledServersText by remember { mutableStateOf(initialRemote.disabledServers.joinToString("\n")) }
    var priorityServersText by remember { mutableStateOf(initialRemote.serverPriorityOrder.joinToString("\n")) }
    var pinnedWorksText by remember { mutableStateOf(initialRemote.pinnedWorkIds.joinToString("\n")) }
    var hiddenWorksText by remember { mutableStateOf(initialRemote.hiddenWorkIds.joinToString("\n")) }
    var blockedVisitorsText by remember { mutableStateOf(initialRemote.blockedVisitorIds.joinToString("\n")) }

    var bcDraft by remember { mutableStateOf(initialBroadcast) }
    var savingRemote by remember { mutableStateOf(false) }
    var savingBroadcast by remember { mutableStateOf(false) }

    var dmVisitorId by remember { mutableStateOf("") }
    var dmTitle by remember { mutableStateOf("Message de l'équipe") }
    var dmMessage by remember { mutableStateOf("") }
    var sendingDm by remember { mutableStateOf(false) }
    var togglingBlockId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(initialRemote) {
        draft = initialRemote
        disabledServersText = initialRemote.disabledServers.joinToString("\n")
        priorityServersText = initialRemote.serverPriorityOrder.joinToString("\n")
        pinnedWorksText = initialRemote.pinnedWorkIds.joinToString("\n")
        hiddenWorksText = initialRemote.hiddenWorkIds.joinToString("\n")
        blockedVisitorsText = initialRemote.blockedVisitorIds.joinToString("\n")
    }

    LaunchedEffect(initialBroadcast) {
        bcDraft = initialBroadcast
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Bannière & Maintenance
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = theme.gold)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Bannière & Maintenance",
                        color = theme.textOnSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Bannière globale en haut de l'accueil", color = theme.textOnSurface, fontSize = 13.sp)
                    Switch(
                        checked = draft.bannerEnabled,
                        onCheckedChange = { draft = draft.copy(bannerEnabled = it) }
                    )
                }

                OutlinedTextField(
                    value = draft.bannerText,
                    onValueChange = { draft = draft.copy(bannerText = it.take(240)) },
                    label = { Text("Texte de la bannière") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("info" to "Info", "promo" to "Promo", "alert" to "Alerte").forEach { (key, label) ->
                        FilterChip(
                            selected = draft.bannerLevel == key,
                            onClick = { draft = draft.copy(bannerLevel = key) },
                            label = { Text(label) }
                        )
                    }
                }

                OutlinedTextField(
                    value = draft.bannerActionLabel,
                    onValueChange = { draft = draft.copy(bannerActionLabel = it.take(40)) },
                    label = { Text("Libellé bouton (optionnel)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = draft.bannerActionUrl,
                    onValueChange = { draft = draft.copy(bannerActionUrl = it.take(500)) },
                    label = { Text("Lien https:// (optionnel)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mode maintenance (pause)", color = theme.gold, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Switch(
                        checked = draft.maintenanceEnabled,
                        onCheckedChange = { draft = draft.copy(maintenanceEnabled = it) }
                    )
                }
                OutlinedTextField(
                    value = draft.maintenanceMessage,
                    onValueChange = { draft = draft.copy(maintenanceMessage = it.take(500)) },
                    label = { Text("Message de maintenance") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
            }
        }

        // Feature flags
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = theme.gold)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Interrupteurs de fonctionnalités",
                        color = theme.textOnSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
                ToggleRow("Onglet Social", draft.socialEnabled) { draft = draft.copy(socialEnabled = it) }
                ToggleRow("Commentaires", draft.commentsEnabled) { draft = draft.copy(commentsEnabled = it) }
                ToggleRow("Mode Super Vitesse", draft.superSpeedEnabled) { draft = draft.copy(superSpeedEnabled = it) }
                ToggleRow("Transfert Hors-ligne", draft.transferEnabled) { draft = draft.copy(transferEnabled = it) }
                ToggleRow("Demande de note J+3", draft.ratingPromptEnabled) { draft = draft.copy(ratingPromptEnabled = it) }
            }
        }

        // Lecteurs, Curation, Modération & Supabase
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFF87171))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Lecteurs, Curation, Modération & Secours",
                        color = theme.textOnSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }

                OutlinedTextField(
                    value = disabledServersText,
                    onValueChange = { disabledServersText = it },
                    label = { Text("Serveurs masqués (1 par ligne, ex: sibnet)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                OutlinedTextField(
                    value = priorityServersText,
                    onValueChange = { priorityServersText = it },
                    label = { Text("Priorité serveurs (1 par ligne, ex: voe)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                OutlinedTextField(
                    value = pinnedWorksText,
                    onValueChange = { pinnedWorksText = it },
                    label = { Text("Animés épinglés À la une (IDs, 1 par ligne)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                OutlinedTextField(
                    value = hiddenWorksText,
                    onValueChange = { hiddenWorksText = it },
                    label = { Text("Animés masqués (IDs, 1 par ligne)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                OutlinedTextField(
                    value = blockedVisitorsText,
                    onValueChange = { blockedVisitorsText = it },
                    label = { Text("Liste noire visitorId (1 par ligne)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                OutlinedTextField(
                    value = draft.supabaseUrlOverride,
                    onValueChange = { draft = draft.copy(supabaseUrlOverride = it.take(200)) },
                    label = { Text("URL Supabase de secours (https://...)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = draft.supabaseAnonKeyOverride,
                    onValueChange = { draft = draft.copy(supabaseAnonKeyOverride = it.take(400)) },
                    label = { Text("Clé anon publique de secours (optionnelle)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Button(
                    onClick = {
                        scope.launch {
                            savingRemote = true
                            runCatching {
                                RemoteControlRepository.saveRemoteConfigAsAdmin(
                                    context,
                                    draft.copy(
                                        disabledServers = RemoteControlRepository.parseBoundedTokenList(disabledServersText, 30, 60, true),
                                        serverPriorityOrder = RemoteControlRepository.parseBoundedTokenList(priorityServersText, 30, 60, true),
                                        pinnedWorkIds = RemoteControlRepository.parseBoundedTokenList(pinnedWorksText, 20, 160, false),
                                        hiddenWorkIds = RemoteControlRepository.parseBoundedTokenList(hiddenWorksText, 100, 160, false),
                                        blockedVisitorIds = RemoteControlRepository.parseBoundedTokenList(blockedVisitorsText, 200, 128, false)
                                    )
                                )
                            }.onSuccess { saved ->
                                onRemoteSaved(saved)
                                onMessage("Pilotage à distance enregistré.")
                            }.onFailure { err ->
                                onMessage(err.localizedMessage ?: "Erreur lors de l'enregistrement.")
                            }
                            savingRemote = false
                        }
                    },
                    enabled = !savingRemote,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent)
                ) {
                    if (savingRemote) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("Enregistrer le pilotage à distance", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Notification globale in-app
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, theme.gold.copy(alpha = 0.35f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Notifications, contentDescription = null, tint = theme.gold)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Notification globale in-app",
                            color = theme.textOnSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                    Switch(
                        checked = bcDraft.enabled,
                        onCheckedChange = { bcDraft = bcDraft.copy(enabled = it) }
                    )
                }

                OutlinedTextField(
                    value = bcDraft.title,
                    onValueChange = { bcDraft = bcDraft.copy(title = it.take(100)) },
                    label = { Text("Titre") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = bcDraft.message,
                    onValueChange = { bcDraft = bcDraft.copy(message = it.take(500)) },
                    label = { Text("Message pour tous les utilisateurs") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "Tous", "android" to "Android", "web" to "Web").forEach { (key, label) ->
                        FilterChip(
                            selected = bcDraft.targetPlatform == key,
                            onClick = { bcDraft = bcDraft.copy(targetPlatform = key) },
                            label = { Text(label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("info" to "Info", "promo" to "Promo", "alert" to "Alerte").forEach { (key, label) ->
                        FilterChip(
                            selected = bcDraft.level == key,
                            onClick = { bcDraft = bcDraft.copy(level = key) },
                            label = { Text(label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = bcDraft.actionLabel,
                    onValueChange = { bcDraft = bcDraft.copy(actionLabel = it.take(40)) },
                    label = { Text("Bouton (optionnel)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = bcDraft.actionUrl,
                    onValueChange = { bcDraft = bcDraft.copy(actionUrl = it.take(500)) },
                    label = { Text("Lien https:// (optionnel)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                savingBroadcast = true
                                runCatching {
                                    RemoteControlRepository.publishBroadcastAsAdmin(context, bcDraft, newBroadcastId = false)
                                }.onSuccess {
                                    onBroadcastSaved(it)
                                    onMessage("Notification globale mise à jour.")
                                }.onFailure {
                                    onMessage(it.localizedMessage ?: "Erreur lors de la publication.")
                                }
                                savingBroadcast = false
                            }
                        },
                        enabled = !savingBroadcast,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Mettre à jour", fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                savingBroadcast = true
                                runCatching {
                                    RemoteControlRepository.publishBroadcastAsAdmin(context, bcDraft, newBroadcastId = true)
                                }.onSuccess {
                                    onBroadcastSaved(it)
                                    onMessage("Nouvelle notification globale envoyée.")
                                }.onFailure {
                                    onMessage(it.localizedMessage ?: "Erreur lors de l'envoi.")
                                }
                                savingBroadcast = false
                            }
                        },
                        enabled = !savingBroadcast,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = theme.gold, contentColor = Color.Black)
                    ) {
                        if (savingBroadcast) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.Black)
                        } else {
                            Text("Envoyer à tous", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Message privé à un utilisateur & blocage rapide
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Notifications, contentDescription = null, tint = theme.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Message privé & Blocage rapide",
                        color = theme.textOnSurface,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
                Text(
                    "Sélectionnez un utilisateur récent pour lui envoyer une notification privée (cloche) ou suspendre/rétablir son accès.",
                    color = theme.textOnSurface.copy(alpha = 0.7f),
                    fontSize = 12.sp
                )

                val recentUsers = remember(knownUsers) {
                    knownUsers.sortedByDescending { it.lastActiveAt }.take(12)
                }
                if (recentUsers.isNotEmpty()) {
                    val blockedSet = remember(draft.blockedVisitorIds) {
                        draft.blockedVisitorIds.map { it.trim() }.toSet()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        recentUsers.forEach { user ->
                            val isBlocked = blockedSet.contains(user.visitorId.trim())
                            val shortId = user.visitorId.takeLast(4)
                            val displayName = user.visitorLabel.ifBlank { "Utilisateur" }
                            val platformLabel = if (user.platform == "android") "Android" else "Web"
                            Surface(
                                color = Color.White.copy(alpha = 0.04f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (isBlocked) Color(0xFFF87171).copy(alpha = 0.5f)
                                    else if (dmVisitorId.trim() == user.visitorId.trim()) theme.accent.copy(alpha = 0.6f)
                                    else Color.White.copy(alpha = 0.06f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = "$displayName #$shortId",
                                            color = theme.textOnSurface,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "$platformLabel · ${if (isBlocked) "Bloqué" else "Actif"}",
                                            color = if (isBlocked) Color(0xFFF87171) else theme.textOnSurface.copy(alpha = 0.7f),
                                            fontSize = 11.sp
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = { dmVisitorId = user.visitorId },
                                            modifier = Modifier.height(32.dp)
                                        ) {
                                            Text("Message", fontSize = 11.sp)
                                        }
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    togglingBlockId = user.visitorId
                                                    val current = draft.blockedVisitorIds.toMutableList()
                                                    val targetId = user.visitorId.trim()
                                                    val nowBlocked = if (current.any { it.trim() == targetId }) {
                                                        current.removeAll { it.trim() == targetId }
                                                        false
                                                    } else {
                                                        current.add(targetId)
                                                        true
                                                    }
                                                    val updatedDraft = draft.copy(
                                                        disabledServers = RemoteControlRepository.parseBoundedTokenList(disabledServersText, 30, 60, true),
                                                        serverPriorityOrder = RemoteControlRepository.parseBoundedTokenList(priorityServersText, 30, 60, true),
                                                        pinnedWorkIds = RemoteControlRepository.parseBoundedTokenList(pinnedWorksText, 20, 160, false),
                                                        hiddenWorkIds = RemoteControlRepository.parseBoundedTokenList(hiddenWorksText, 100, 160, false),
                                                        blockedVisitorIds = current.distinct().take(200)
                                                    )
                                                    runCatching {
                                                        RemoteControlRepository.saveRemoteConfigAsAdmin(context, updatedDraft)
                                                    }.onSuccess { saved ->
                                                        draft = saved
                                                        blockedVisitorsText = saved.blockedVisitorIds.joinToString("\n")
                                                        onRemoteSaved(saved)
                                                        onMessage(if (nowBlocked) "$displayName bloqué." else "$displayName débloqué.")
                                                    }.onFailure { err ->
                                                        onMessage(err.localizedMessage ?: "Erreur lors de la mise à jour.")
                                                    }
                                                    togglingBlockId = null
                                                }
                                            },
                                            enabled = togglingBlockId == null && !savingRemote,
                                            modifier = Modifier.height(32.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isBlocked) Color(0xFF10B981) else Color(0xFFEF4444),
                                                contentColor = Color.White
                                            )
                                        ) {
                                            if (togglingBlockId == user.visitorId) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(12.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color.White
                                                )
                                            } else {
                                                Text(if (isBlocked) "Débloquer" else "Bloquer", fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = dmVisitorId,
                    onValueChange = { dmVisitorId = it.take(128) },
                    label = { Text("visitorId du destinataire") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = dmTitle,
                    onValueChange = { dmTitle = it.take(180) },
                    label = { Text("Titre du message") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = dmMessage,
                    onValueChange = { dmMessage = it.take(500) },
                    label = { Text("Contenu du message privé") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                Button(
                    onClick = {
                        scope.launch {
                            sendingDm = true
                            runCatching {
                                CommunityRepository.sendDirectMessageToVisitor(
                                    context = context,
                                    rawVisitorId = dmVisitorId,
                                    rawTitle = dmTitle,
                                    rawMessage = dmMessage
                                )
                            }.onSuccess {
                                dmMessage = ""
                                onMessage("Message privé envoyé.")
                            }.onFailure { err ->
                                onMessage(err.localizedMessage ?: "Erreur lors de l'envoi.")
                            }
                            sendingDm = false
                        }
                    },
                    enabled = !sendingDm && dmVisitorId.trim().length >= 16 && dmMessage.trim().isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent)
                ) {
                    if (sendingDm) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("Envoyer le message privé", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val theme = LocalAnimstreamTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = theme.textOnSurface, fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
