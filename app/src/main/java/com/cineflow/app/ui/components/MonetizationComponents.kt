package com.cineflow.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme

private fun copyTextToClipboard(context: Context, label: String, value: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
    }
    Toast.makeText(context, "$label copié ✓", Toast.LENGTH_SHORT).show()
}

private fun openHttpsExternally(context: Context, url: String) {
    val clean = url.replace("\r", "").replace("\n", "").trim()
    if (!SocialVideoUrlHelper.isSafeExternalHttpsUrl(clean)) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)))
    }
}

@Composable
fun SupportCreatorDialog(
    config: MonetizationConfig,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedText = theme.textOnSurface.copy(alpha = 0.78f)
    val bodyMessage = config.supportMessage.ifBlank {
        "Animstream est 100% gratuit et sans publicité. Si l'application vous plaît, votre soutien aide à financer les serveurs et les mises à jour."
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, borderCol, RoundedCornerShape(20.dp))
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
                        color = theme.accent.copy(alpha = 0.28f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(modifier = Modifier.padding(10.dp)) {
                            Icon(
                                imageVector = CineFlowIcons.Favorite,
                                contentDescription = null,
                                tint = theme.gold,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Soutenir Animstream",
                            color = theme.textOnSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "100% sans pub · don libre",
                            color = mutedText,
                            fontSize = 11.sp
                        )
                    }
                }

                Text(
                    text = bodyMessage,
                    color = theme.textOnSurface.copy(alpha = 0.88f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )

                if (config.binancePayId.isNotBlank()) {
                    Surface(
                        color = theme.surfaceMuted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, borderCol, RoundedCornerShape(12.dp))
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
                                Text(
                                    text = "Binance Pay ID (0 frais)",
                                    color = Color(0xFFF59E0B),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = config.binancePayId,
                                    color = theme.textOnSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "Copier",
                                color = theme.gold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (config.usdtAddress.isNotBlank()) {
                    Surface(
                        color = theme.surfaceMuted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, borderCol, RoundedCornerShape(12.dp))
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
                                Text(
                                    text = "USDT (${config.usdtNetwork})",
                                    color = Color(0xFF34D399),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = config.usdtAddress,
                                    color = theme.textOnSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Copier",
                                color = theme.gold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (config.donateLinkUrl.startsWith("https://")) {
                    Button(
                        onClick = { openHttpsExternally(context, config.donateLinkUrl) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = config.donateLinkLabel.ifBlank { "Soutenir en ligne" },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = CineFlowIcons.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Fermer", color = mutedText, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
