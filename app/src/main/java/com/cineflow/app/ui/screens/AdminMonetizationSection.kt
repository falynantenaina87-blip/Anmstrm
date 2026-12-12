package com.cineflow.app.ui.screens

import android.content.Intent
import android.net.Uri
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
import com.cineflow.app.data.local.MonetizationPassManager
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.data.repository.MonetizationRepository
import com.cineflow.app.ui.icons.CineFlowIcons
import kotlinx.coroutines.launch

private val MonBg = Color(0xFF08090C)
private val MonSurface = Color(0xFF11131B)
private val MonBorder = Color(0xFF242938)
private val MonCrimson = Color(0xFFE11D48)
private val MonCrimsonBright = Color(0xFFF43F5E)
private val MonMuted = Color(0xFF94A3B8)
private val MonSubtle = Color(0xFF64748B)

@Composable
fun AdminMonetizationPanel(
    initialConfig: MonetizationConfig,
    onConfigSaved: (MonetizationConfig) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var enabled by remember(initialConfig) { mutableStateOf(initialConfig.enabled) }
    var providerLabel by remember(initialConfig) { mutableStateOf(initialConfig.providerLabel) }
    var passShortlinkUrl by remember(initialConfig) { mutableStateOf(initialConfig.passShortlinkUrl) }
    var directLinkUrl by remember(initialConfig) { mutableStateOf(initialConfig.directLinkUrl) }
    var passDurationHours by remember(initialConfig) { mutableIntStateOf(initialConfig.passDurationHours) }
    var requireSeason by remember(initialConfig) { mutableStateOf(initialConfig.requirePassForSeasonBatch) }
    var requireSpeed by remember(initialConfig) { mutableStateOf(initialConfig.requirePassForSuperSpeed) }
    var freeActions by remember(initialConfig) { mutableIntStateOf(initialConfig.freeActionsBeforePass) }

    var isSaving by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<String?>(null) }
    val todayCode = remember { MonetizationPassManager.computeDailyPassCode() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Surface(
                color = MonSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MonBorder, RoundedCornerShape(16.dp))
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
                            imageVector = CineFlowIcons.Bolt,
                            contentDescription = null,
                            tint = MonCrimsonBright,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Pass 24h & Monétisation Crypto",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "Raccourcissez l'URL de votre page GitHub Pages (docs/index.html) sur ShrinkMe.io (5 $ Binance Pay / 10 $ USDT) ou Exe.io (5 $ USDT), puis collez le lien ci-dessous. Zéro recompilation nécessaire.",
                        color = MonMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Surface(
                        color = MonBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MonBorder, RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Code du jour (sync avec index.html)", color = MonSubtle, fontSize = 10.sp)
                                Text(todayCode, color = Color(0xFF34D399), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Text(
                                text = if (enabled) "ACTIF" else "INACTIF",
                                color = if (enabled) Color(0xFF34D399) else MonMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Activer le Pass ${passDurationHours}h",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Les utilisateurs déjà détenteurs d'un Pass ne sont pas coupés.",
                                color = MonSubtle,
                                fontSize = 11.sp
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = MonCrimson
                            )
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ShrinkMe.io", "Exe.io", "Ouo.io").forEach { label ->
                            val active = providerLabel == label
                            Surface(
                                onClick = { providerLabel = label },
                                color = if (active) MonCrimson else MonBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) MonCrimson else MonBorder,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = label,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = passShortlinkUrl,
                        onValueChange = { if (it.length <= 500) passShortlinkUrl = it },
                        singleLine = true,
                        label = { Text("Lien raccourci HTTPS (ShrinkMe / Exe.io)") },
                        placeholder = { Text("https://shrinkme.ink/...", color = MonSubtle, fontSize = 12.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MonCrimson,
                            unfocusedBorderColor = MonBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (passShortlinkUrl.trim().startsWith("https://")) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(passShortlinkUrl.trim()))
                                    )
                                }
                            },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.OpenInNew,
                                contentDescription = null,
                                tint = Color(0xFF38BDF8),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Tester ce lien dans le navigateur", color = Color(0xFF38BDF8), fontSize = 12.sp)
                        }
                    }

                    Text("Durée du Pass :", color = MonMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(12, 24, 48).forEach { h ->
                            val active = passDurationHours == h
                            Surface(
                                onClick = { passDurationHours = h },
                                color = if (active) MonCrimson else MonBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) MonCrimson else MonBorder,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = "${h}h",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Exiger pour saison complète", color = Color.White, fontSize = 12.sp)
                        Switch(
                            checked = requireSeason,
                            onCheckedChange = { requireSeason = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MonCrimson)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Exiger pour Super Vitesse", color = Color.White, fontSize = 12.sp)
                        Switch(
                            checked = requireSpeed,
                            onCheckedChange = { requireSpeed = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MonCrimson)
                        )
                    }

                    Text(
                        text = "Épisodes téléchargés gratuitement par jour avant Pass :",
                        color = MonMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Illimité", 1 to "1/jour", 2 to "2/jour", 3 to "3/jour").forEach { (cnt, lbl) ->
                            val active = freeActions == cnt
                            Surface(
                                onClick = { freeActions = cnt },
                                color = if (active) MonCrimson else MonBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) MonCrimson else MonBorder,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = lbl,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = directLinkUrl,
                        onValueChange = { if (it.length <= 500) directLinkUrl = it },
                        singleLine = true,
                        label = { Text("Direct Link optionnel (PopAds / AdMaven)") },
                        placeholder = { Text("https://... (max 1 fois / 4h, optionnel)", color = MonSubtle, fontSize = 12.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MonCrimson,
                            unfocusedBorderColor = MonBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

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
                                            providerLabel = providerLabel,
                                            passShortlinkUrl = passShortlinkUrl,
                                            directLinkUrl = directLinkUrl,
                                            passDurationHours = passDurationHours,
                                            requirePassForSeasonBatch = requireSeason,
                                            requirePassForSuperSpeed = requireSpeed,
                                            freeActionsBeforePass = freeActions
                                        )
                                    )
                                }.onSuccess { saved ->
                                    isSaving = false
                                    onConfigSaved(saved)
                                    localStatus = "Configuration enregistrée sur Firestore ✓"
                                    Toast.makeText(context, "Monétisation mise à jour", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    isSaving = false
                                    onError(err)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MonCrimson),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Enregistrer la configuration", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
