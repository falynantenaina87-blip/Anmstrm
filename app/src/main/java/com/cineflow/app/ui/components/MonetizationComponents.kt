package com.cineflow.app.ui.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.ui.icons.CineFlowIcons
import kotlinx.coroutines.delay

private val MonSurface = Color(0xFF11131B)
private val MonBg = Color(0xFF08090C)
private val MonBorder = Color(0xFF242938)
private val MonCrimson = Color(0xFFE11D48)
private val MonCrimsonBright = Color(0xFFF43F5E)
private val MonMuted = Color(0xFF94A3B8)

private fun copyTextToClipboard(context: Context, label: String, value: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
    }
    Toast.makeText(context, "$label copié ✓", Toast.LENGTH_SHORT).show()
}

private fun openHttpsExternally(context: Context, url: String) {
    val clean = url.trim()
    if (!clean.startsWith("https://")) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)))
    }
}

/**
 * Emplacement hybride anti-DNS et zéro-frustration :
 * 1. Tente de charger la bannière web (A-ADS / Monetag / Adsterra via banner.html) si configurée.
 * 2. Détecte automatiquement les bloqueurs DNS / AdBlock (erreur réseau ou DOM vide après chargement)
 *    et bascule instantanément vers la carte Sponsor/Affiliation servie par Firestore (impossible à bloquer par DNS).
 * 3. Bloque toute redirection automatique non cliquée pour ne jamais faire fuir l'utilisateur.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MonetizationBannerSlot(
    config: MonetizationConfig,
    modifier: Modifier = Modifier
) {
    if (!config.enabled) return
    val hasBanner = config.bannerUrl.startsWith("https://")
    val hasSponsor = config.hasSponsorCard
    if (!hasBanner && !hasSponsor) return

    val context = LocalContext.current
    var bannerFailedOrBlocked by remember(config.bannerUrl) { mutableStateOf(!hasBanner) }
    var pageLoaded by remember(config.bannerUrl) { mutableStateOf(false) }
    var webViewRef by remember(config.bannerUrl) { mutableStateOf<WebView?>(null) }

    // Vérification anti-DNS / anti-espace vide : si le script interne est bloqué par AdGuard DNS,
    // le DOM reste vide -> on bascule proprement vers la carte Sponsor Firestore.
    LaunchedEffect(config.bannerUrl, pageLoaded, bannerFailedOrBlocked) {
        if (!hasBanner || bannerFailedOrBlocked) return@LaunchedEffect
        delay(3_600L)
        val wv = webViewRef ?: return@LaunchedEffect
        runCatching {
            wv.evaluateJavascript(
                """
                (function() {
                  try {
                    var slot = document.getElementById('ad-slot');
                    if (slot) {
                      var hasMedia = slot.querySelectorAll('iframe,img,ins,a,canvas,svg').length;
                      var txt = (slot.innerText || '').trim().length;
                      return (slot.offsetHeight || 0) + '|' + (hasMedia + (txt > 3 ? 1 : 0));
                    }
                    var h = document.body ? document.body.scrollHeight : 0;
                    var tags = document.body ? document.body.querySelectorAll('iframe,img,ins,a,canvas,svg').length : 0;
                    var bodyTxt = document.body ? (document.body.innerText || '').trim().length : 0;
                    return h + '|' + (tags + (bodyTxt > 3 ? 1 : 0));
                  } catch (e) {
                    return '0|0';
                  }
                })();
                """.trimIndent()
            ) { raw ->
                val clean = raw?.replace("\"", "")?.trim().orEmpty()
                val parts = clean.split("|")
                val height = parts.getOrNull(0)?.toIntOrNull() ?: 0
                val elements = parts.getOrNull(1)?.toIntOrNull() ?: 0
                if (height < 24 || elements == 0) {
                    bannerFailedOrBlocked = true
                }
            }
        }
    }

    if (!bannerFailedOrBlocked && hasBanner) {
        Surface(
            color = MonSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = modifier
                .fillMaxWidth()
                .border(1.dp, MonBorder, RoundedCornerShape(14.dp))
        ) {
            Column(modifier = Modifier.padding(6.dp)) {
                Text(
                    text = "SPONSORISÉ",
                    color = Color(0xFF64748B),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(62.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MonBg)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                setBackgroundColor(android.graphics.Color.parseColor("#11131B"))
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.setSupportMultipleWindows(false)
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                isVerticalScrollBarEnabled = false
                                isHorizontalScrollBarEnabled = false

                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageLoaded = true
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            bannerFailedOrBlocked = true
                                        }
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val targetUrl = request?.url?.toString().orEmpty()
                                        if (!targetUrl.startsWith("https://")) return true
                                        if (request?.isForMainFrame == true && targetUrl == config.bannerUrl) {
                                            return false
                                        }
                                        // Empêche toute redirection sauvage non cliquée
                                        if (request?.hasGesture() == true) {
                                            openHttpsExternally(ctx, targetUrl)
                                        }
                                        return true
                                    }
                                }
                                webViewRef = this
                                loadUrl(config.bannerUrl)
                            }
                        },
                        update = { wv ->
                            if (wv.url != config.bannerUrl && config.bannerUrl.startsWith("https://")) {
                                pageLoaded = false
                                wv.loadUrl(config.bannerUrl)
                            }
                        },
                        onRelease = { wv ->
                            runCatching {
                                wv.loadUrl("about:blank")
                                wv.stopLoading()
                                wv.destroy()
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    } else if (hasSponsor) {
        FirestoreSponsorCard(config = config, modifier = modifier)
    }
}

@Composable
fun FirestoreSponsorCard(
    config: MonetizationConfig,
    modifier: Modifier = Modifier
) {
    if (!config.hasSponsorCard) return
    val context = LocalContext.current

    Surface(
        onClick = { openHttpsExternally(context, config.sponsorCtaUrl) },
        color = MonSurface,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, Color(0x44F43F5E), RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(Color(0x1EE11D48), Color(0xFF11131B))
                    )
                )
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (config.sponsorImageUrl.startsWith("https://")) {
                AsyncImage(
                    model = config.sponsorImageUrl,
                    contentDescription = config.sponsorTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MonBg)
                )
            } else {
                Surface(
                    color = Color(0x28E11D48),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = CineFlowIcons.Bolt,
                            contentDescription = null,
                            tint = MonCrimsonBright,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PARTENAIRE",
                    color = MonCrimsonBright,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = config.sponsorTitle,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (config.sponsorSubtitle.isNotBlank()) {
                    Text(
                        text = config.sponsorSubtitle,
                        color = MonMuted,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                color = MonCrimson,
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = config.sponsorCtaLabel.ifBlank { "Voir" },
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Icon(
                        imageVector = CineFlowIcons.OpenInNew,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun CryptoSupportDialog(
    config: MonetizationConfig,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MonSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MonBorder, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = Color(0x28E11D48),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(modifier = Modifier.padding(10.dp)) {
                            Icon(
                                imageVector = CineFlowIcons.Favorite,
                                contentDescription = null,
                                tint = MonCrimsonBright,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Soutenir Animstream",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "100% libre · zéro obligation",
                            color = MonMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Text(
                    text = "Votre soutien aide à financer les serveurs, les mises à jour et l'ajout de nouveaux animés sans jamais bloquer l'application.",
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                if (config.binancePayId.isNotBlank()) {
                    Surface(
                        color = MonBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MonBorder, RoundedCornerShape(12.dp))
                            .clickable {
                                copyTextToClipboard(context, "Binance Pay ID", config.binancePayId)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Binance Pay ID (0 frais)", color = Color(0xFFF59E0B), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Text(config.binancePayId, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("Copier", color = MonCrimsonBright, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (config.usdtAddress.isNotBlank()) {
                    Surface(
                        color = MonBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MonBorder, RoundedCornerShape(12.dp))
                            .clickable {
                                copyTextToClipboard(context, "Adresse USDT", config.usdtAddress)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("USDT (${config.usdtNetwork})", color = Color(0xFF34D399), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = config.usdtAddress,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("Copier", color = MonCrimsonBright, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (config.hasSponsorCard) {
                    FirestoreSponsorCard(config = config)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Fermer", color = MonMuted, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
