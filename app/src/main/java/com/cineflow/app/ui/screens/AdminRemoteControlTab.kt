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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.repository.BroadcastNotificationConfig
import com.cineflow.app.data.repository.RemoteControlConfig
import com.cineflow.app.data.repository.RemoteControlRepository
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

@Composable
fun AdminRemoteControlTab(
    initialRemote: RemoteControlConfig,
    initialBroadcast: BroadcastNotificationConfig,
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
