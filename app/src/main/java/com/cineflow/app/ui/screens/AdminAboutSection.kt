package com.cineflow.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.data.repository.AboutContactConfig
import com.cineflow.app.data.repository.AboutContactRepository
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

@Composable
fun AdminAboutPanel(
    initialConfig: AboutContactConfig,
    onConfigSaved: (AboutContactConfig) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var appTitle by remember(initialConfig) { mutableStateOf(initialConfig.appTitle) }
    var aboutDescription by remember(initialConfig) { mutableStateOf(initialConfig.aboutDescription) }
    var developerNote by remember(initialConfig) { mutableStateOf(initialConfig.developerNote) }
    var contactEmail by remember(initialConfig) { mutableStateOf(initialConfig.contactEmail) }
    var contactLabel by remember(initialConfig) { mutableStateOf(initialConfig.contactLabel) }
    var contactUrl by remember(initialConfig) { mutableStateOf(initialConfig.contactUrl) }
    var availabilityNote by remember(initialConfig) { mutableStateOf(initialConfig.availabilityNote) }
    var isSaving by remember { mutableStateOf(false) }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = theme.accent,
        unfocusedBorderColor = borderCol,
        focusedTextColor = theme.textOnSurface,
        unfocusedTextColor = theme.textOnSurface,
        focusedLabelColor = theme.gold,
        unfocusedLabelColor = mutedOnSurface
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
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
                            imageVector = CineFlowIcons.Info,
                            contentDescription = null,
                            tint = theme.gold,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "À propos & Nous contacter",
                            color = theme.textOnSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Modifiez les informations affichées dans le bouton (i) sur l'écran d'accueil : présentation de l'application, note du créateur, e-mail et lien de contact HTTPS.",
                        color = mutedOnSurface,
                        fontSize = 12.sp
                    )

                    OutlinedTextField(
                        value = appTitle,
                        onValueChange = { appTitle = it.take(80) },
                        label = { Text("Nom affiché de l'application") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = aboutDescription,
                        onValueChange = { aboutDescription = it.take(1200) },
                        label = { Text("Présentation « À propos »") },
                        minLines = 3,
                        maxLines = 6,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = developerNote,
                        onValueChange = { developerNote = it.take(300) },
                        label = { Text("Note ou devise (optionnel)") },
                        minLines = 2,
                        maxLines = 4,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider(color = borderCol, thickness = 1.dp)

                    OutlinedTextField(
                        value = contactEmail,
                        onValueChange = { contactEmail = it.take(120) },
                        label = { Text("Adresse e-mail de contact (optionnel)") },
                        placeholder = { Text("contact@exemple.com") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = contactLabel,
                        onValueChange = { contactLabel = it.take(60) },
                        label = { Text("Texte du bouton lien externe") },
                        placeholder = { Text("Rejoindre Discord / Telegram / Support") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = contactUrl,
                        onValueChange = { contactUrl = it.take(500) },
                        label = { Text("Lien de contact HTTPS (Discord, Telegram, Site…)") },
                        placeholder = { Text("https://...") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = availabilityNote,
                        onValueChange = { availabilityNote = it.take(120) },
                        label = { Text("Note de disponibilité (optionnel)") },
                        placeholder = { Text("Réponse sous 24 à 48h") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        enabled = !isSaving,
                        onClick = {
                            scope.launch {
                                isSaving = true
                                runCatching {
                                    AboutContactRepository.saveConfigAsAdmin(
                                        context,
                                        AboutContactConfig(
                                            appTitle = appTitle,
                                            aboutDescription = aboutDescription,
                                            developerNote = developerNote,
                                            contactEmail = contactEmail,
                                            contactLabel = contactLabel,
                                            contactUrl = contactUrl,
                                            availabilityNote = availabilityNote
                                        )
                                    )
                                }.onSuccess { saved ->
                                    onConfigSaved(saved)
                                    Toast.makeText(context, "Section « À propos » enregistrée ✓", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    onError(err)
                                    Toast.makeText(context, err.localizedMessage ?: "Erreur lors de l'enregistrement.", Toast.LENGTH_LONG).show()
                                }
                                isSaving = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = theme.textOnAccent
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Enregistrer « À propos & Contact »", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
