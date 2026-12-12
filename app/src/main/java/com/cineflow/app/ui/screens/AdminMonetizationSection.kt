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
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.data.repository.MonetizationRepository
import com.cineflow.app.ui.icons.CineFlowIcons
import kotlinx.coroutines.launch

private val MonAdminBg = Color(0xFF08090C)
private val MonAdminSurface = Color(0xFF11131B)
private val MonAdminBorder = Color(0xFF242938)
private val MonAdminCrimson = Color(0xFFE11D48)
private val MonAdminCrimsonBright = Color(0xFFF43F5E)
private val MonAdminMuted = Color(0xFF94A3B8)
private val MonAdminSubtle = Color(0xFF64748B)

private const val DEFAULT_GITHUB_BANNER_URL = "https://falynantenaina87-blip.github.io/Anmstrm/banner.html"

@Composable
fun AdminMonetizationPanel(
    initialConfig: MonetizationConfig,
    onConfigSaved: (MonetizationConfig) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var enabled by remember(initialConfig) { mutableStateOf(initialConfig.enabled) }
    var bannerUrl by remember(initialConfig) { mutableStateOf(initialConfig.bannerUrl) }
    var sponsorEnabled by remember(initialConfig) { mutableStateOf(initialConfig.sponsorEnabled) }
    var sponsorTitle by remember(initialConfig) { mutableStateOf(initialConfig.sponsorTitle) }
    var sponsorSubtitle by remember(initialConfig) { mutableStateOf(initialConfig.sponsorSubtitle) }
    var sponsorImageUrl by remember(initialConfig) { mutableStateOf(initialConfig.sponsorImageUrl) }
    var sponsorCtaLabel by remember(initialConfig) { mutableStateOf(initialConfig.sponsorCtaLabel) }
    var sponsorCtaUrl by remember(initialConfig) { mutableStateOf(initialConfig.sponsorCtaUrl) }
    var donateEnabled by remember(initialConfig) { mutableStateOf(initialConfig.donateEnabled) }
    var binancePayId by remember(initialConfig) { mutableStateOf(initialConfig.binancePayId) }
    var usdtAddress by remember(initialConfig) { mutableStateOf(initialConfig.usdtAddress) }
    var usdtNetwork by remember(initialConfig) { mutableStateOf(initialConfig.usdtNetwork) }
    var directLinkUrl by remember(initialConfig) { mutableStateOf(initialConfig.directLinkUrl) }
    var directCooldown by remember(initialConfig) { mutableIntStateOf(initialConfig.directLinkCooldownHours) }

    var isSaving by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item {
            Surface(
                color = MonAdminSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MonAdminBorder, RoundedCornerShape(16.dp))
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
                            tint = MonAdminCrimsonBright,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Monétisation Hybride Anti-DNS",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "Zéro blocage utilisateur : la bannière web rapporte sur les téléphones sans bloqueur, et bascule automatiquement vers votre carte Sponsor Firestore (inblocable par AdGuard DNS) si la pub est bloquée.",
                        color = MonAdminMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Activer la monétisation", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Interrupteur général instantané", color = MonAdminSubtle, fontSize = 11.sp)
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MonAdminCrimson)
                        )
                    }

                    HorizontalDivider(color = MonAdminBorder)

                    // 1. Bannière web
                    Text("1. Bannière Web (A-ADS / GitHub banner.html)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = bannerUrl,
                        onValueChange = { if (it.length <= 500) bannerUrl = it },
                        singleLine = true,
                        label = { Text("URL HTTPS de la bannière") },
                        placeholder = { Text(DEFAULT_GITHUB_BANNER_URL, color = MonAdminSubtle, fontSize = 11.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MonAdminCrimson,
                            unfocusedBorderColor = MonAdminBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { bannerUrl = DEFAULT_GITHUB_BANNER_URL },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Utiliser GitHub banner.html", color = Color(0xFF38BDF8), fontSize = 11.sp)
                        }
                        if (bannerUrl.trim().startsWith("https://")) {
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(bannerUrl.trim())))
                                    }
                                }
                            ) {
                                Text("Tester", color = MonAdminMuted, fontSize = 11.sp)
                            }
                        }
                    }

                    HorizontalDivider(color = MonAdminBorder)

                    // 2. Carte Sponsor Anti-DNS (Firestore)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("2. Carte Sponsor / Affiliation (Anti-DNS)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Servie par Firestore : impossible à bloquer par DNS", color = MonAdminSubtle, fontSize = 11.sp)
                        }
                        Switch(
                            checked = sponsorEnabled,
                            onCheckedChange = { sponsorEnabled = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MonAdminCrimson)
                        )
                    }

                    if (sponsorEnabled) {
                        OutlinedTextField(
                            value = sponsorTitle,
                            onValueChange = { if (it.length <= 100) sponsorTitle = it },
                            singleLine = true,
                            label = { Text("Titre partenaire / offre") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MonAdminCrimson,
                                unfocusedBorderColor = MonAdminBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = sponsorSubtitle,
                            onValueChange = { if (it.length <= 240) sponsorSubtitle = it },
                            maxLines = 2,
                            label = { Text("Courte description (optionnel)") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MonAdminCrimson,
                                unfocusedBorderColor = MonAdminBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = sponsorCtaLabel,
                                onValueChange = { if (it.length <= 40) sponsorCtaLabel = it },
                                singleLine = true,
                                label = { Text("Bouton") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MonAdminCrimson,
                                    unfocusedBorderColor = MonAdminBorder,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.weight(0.9f)
                            )
                            OutlinedTextField(
                                value = sponsorCtaUrl,
                                onValueChange = { if (it.length <= 500) sponsorCtaUrl = it },
                                singleLine = true,
                                label = { Text("Lien HTTPS affilié") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MonAdminCrimson,
                                    unfocusedBorderColor = MonAdminBorder,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.weight(1.4f)
                            )
                        }
                        OutlinedTextField(
                            value = sponsorImageUrl,
                            onValueChange = { if (it.length <= 500) sponsorImageUrl = it },
                            singleLine = true,
                            label = { Text("Image HTTPS miniature (optionnel)") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MonAdminCrimson,
                                unfocusedBorderColor = MonAdminBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider(color = MonAdminBorder)

                    // 3. Dons Crypto (Onglet Social)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("3. Bouton Soutien & Dons Crypto (Social)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Copie en 1 clic dans l'onglet Social", color = MonAdminSubtle, fontSize = 11.sp)
                        }
                        Switch(
                            checked = donateEnabled,
                            onCheckedChange = { donateEnabled = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MonAdminCrimson)
                        )
                    }

                    if (donateEnabled) {
                        OutlinedTextField(
                            value = binancePayId,
                            onValueChange = { if (it.length <= 80) binancePayId = it },
                            singleLine = true,
                            label = { Text("Binance Pay ID (optionnel)") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MonAdminCrimson,
                                unfocusedBorderColor = MonAdminBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = usdtAddress,
                                onValueChange = { if (it.length <= 140) usdtAddress = it },
                                singleLine = true,
                                label = { Text("Adresse USDT") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MonAdminCrimson,
                                    unfocusedBorderColor = MonAdminBorder,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.weight(1.5f)
                            )
                            OutlinedTextField(
                                value = usdtNetwork,
                                onValueChange = { if (it.length <= 40) usdtNetwork = it },
                                singleLine = true,
                                label = { Text("Réseau") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MonAdminCrimson,
                                    unfocusedBorderColor = MonAdminBorder,
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                modifier = Modifier.weight(0.9f)
                            )
                        }
                    }

                    HorizontalDivider(color = MonAdminBorder)

                    // 4. Direct Link doux optionnel
                    Text("4. Direct Link doux optionnel (PopAds / Monetag)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Ne bloque jamais le téléchargement ni la lecture. S'ouvre au maximum une fois par délai choisi.",
                        color = MonAdminSubtle,
                        fontSize = 11.sp
                    )
                    OutlinedTextField(
                        value = directLinkUrl,
                        onValueChange = { if (it.length <= 500) directLinkUrl = it },
                        singleLine = true,
                        label = { Text("Direct Link HTTPS (optionnel)") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MonAdminCrimson,
                            unfocusedBorderColor = MonAdminBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Désactivé", 12 to "1x / 12h", 24 to "1x / 24h").forEach { (hrs, lbl) ->
                            val active = directCooldown == hrs
                            Surface(
                                onClick = { directCooldown = hrs },
                                color = if (active) MonAdminCrimson else MonAdminBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) MonAdminCrimson else MonAdminBorder,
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
                                            bannerUrl = bannerUrl,
                                            sponsorEnabled = sponsorEnabled,
                                            sponsorTitle = sponsorTitle,
                                            sponsorSubtitle = sponsorSubtitle,
                                            sponsorImageUrl = sponsorImageUrl,
                                            sponsorCtaLabel = sponsorCtaLabel,
                                            sponsorCtaUrl = sponsorCtaUrl,
                                            donateEnabled = donateEnabled,
                                            binancePayId = binancePayId,
                                            usdtAddress = usdtAddress,
                                            usdtNetwork = usdtNetwork,
                                            directLinkUrl = directLinkUrl,
                                            directLinkCooldownHours = directCooldown
                                        )
                                    )
                                }.onSuccess { saved ->
                                    isSaving = false
                                    onConfigSaved(saved)
                                    localStatus = "Configuration enregistrée sur Firestore ✓"
                                    Toast.makeText(context, "Monétisation enregistrée", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    isSaving = false
                                    onError(err)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MonAdminCrimson),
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
                        Text("Enregistrer la monétisation", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
