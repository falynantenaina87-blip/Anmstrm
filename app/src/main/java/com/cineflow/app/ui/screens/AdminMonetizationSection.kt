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
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.data.repository.MonetizationRepository
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

@Composable
fun AdminMonetizationPanel(
    initialConfig: MonetizationConfig,
    onConfigSaved: (MonetizationConfig) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var enabled by remember(initialConfig) { mutableStateOf(initialConfig.enabled) }
    var supportMessage by remember(initialConfig) { mutableStateOf(initialConfig.supportMessage) }
    var binancePayId by remember(initialConfig) { mutableStateOf(initialConfig.binancePayId) }
    var usdtAddress by remember(initialConfig) { mutableStateOf(initialConfig.usdtAddress) }
    var usdtNetwork by remember(initialConfig) { mutableStateOf(initialConfig.usdtNetwork) }
    var donateLinkLabel by remember(initialConfig) { mutableStateOf(initialConfig.donateLinkLabel) }
    var donateLinkUrl by remember(initialConfig) { mutableStateOf(initialConfig.donateLinkUrl) }

    var isSaving by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<String?>(null) }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = theme.accent,
        unfocusedBorderColor = borderCol,
        focusedTextColor = theme.textOnSurface,
        unfocusedTextColor = theme.textOnSurface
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
                            imageVector = CineFlowIcons.Favorite,
                            contentDescription = null,
                            tint = theme.gold,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Dons & Soutien (100% Sans Pub)",
                            color = theme.textOnSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "Aucune publicité dans l'application. Activez simplement le bouton Soutenir pour afficher vos coordonnées de don (Binance Pay, USDT, PayPal.me, Ko-fi...) aux utilisateurs reconnaissants.",
                        color = mutedOnSurface,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Afficher le bouton Soutenir", color = theme.textOnSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Visible sur l'accueil et dans l'onglet Social", color = subtleOnSurface, fontSize = 11.sp)
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = theme.textOnAccent, checkedTrackColor = theme.accent)
                        )
                    }

                    HorizontalDivider(color = borderCol)

                    OutlinedTextField(
                        value = supportMessage,
                        onValueChange = { if (it.length <= 280) supportMessage = it },
                        maxLines = 3,
                        label = { Text("Message de remerciement (optionnel)") },
                        placeholder = {
                            Text(
                                "Animstream est 100% gratuit et sans pub. Merci pour votre soutien !",
                                color = subtleOnSurface,
                                fontSize = 11.sp
                            )
                        },
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = binancePayId,
                        onValueChange = { if (it.length <= 80) binancePayId = it },
                        singleLine = true,
                        label = { Text("Binance Pay ID (optionnel · 0 frais)") },
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = usdtAddress,
                            onValueChange = { if (it.length <= 140) usdtAddress = it },
                            singleLine = true,
                            label = { Text("Adresse USDT (optionnel)") },
                            colors = fieldColors,
                            modifier = Modifier.weight(1.5f)
                        )
                        OutlinedTextField(
                            value = usdtNetwork,
                            onValueChange = { if (it.length <= 40) usdtNetwork = it },
                            singleLine = true,
                            label = { Text("Réseau") },
                            colors = fieldColors,
                            modifier = Modifier.weight(0.9f)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = donateLinkLabel,
                            onValueChange = { if (it.length <= 40) donateLinkLabel = it },
                            singleLine = true,
                            label = { Text("Bouton lien") },
                            colors = fieldColors,
                            modifier = Modifier.weight(0.9f)
                        )
                        OutlinedTextField(
                            value = donateLinkUrl,
                            onValueChange = { if (it.length <= 500) donateLinkUrl = it },
                            singleLine = true,
                            label = { Text("Lien HTTPS (Ko-fi / PayPal.me...)") },
                            colors = fieldColors,
                            modifier = Modifier.weight(1.5f)
                        )
                    }

                    if (!localStatus.isNullOrBlank()) {
                        Text(localStatus.orEmpty(), color = Color(0xFF34D399), fontSize = 12.sp)
                    }

                    Button(
                        enabled = !isSaving,
                        onClick = {
                            scope.launch {
                                isSaving = true
                                localStatus = null
                                runCatching {
                                    MonetizationRepository.saveConfigAsAdmin(
                                        context = context,
                                        config = MonetizationConfig(
                                            enabled = enabled,
                                            supportMessage = supportMessage,
                                            binancePayId = binancePayId,
                                            usdtAddress = usdtAddress,
                                            usdtNetwork = usdtNetwork,
                                            donateLinkLabel = donateLinkLabel,
                                            donateLinkUrl = donateLinkUrl
                                        )
                                    )
                                }.onSuccess { saved ->
                                    isSaving = false
                                    onConfigSaved(saved)
                                    localStatus = "Configuration des dons enregistrée ✓"
                                    Toast.makeText(context, "Dons enregistrés", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    isSaving = false
                                    onError(err)
                                }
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
                        Text("Enregistrer les dons", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
