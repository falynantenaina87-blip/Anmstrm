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

private val DonSurface = Color(0xFF3A2338)
private val DonBg = Color(0xFF2B192A)
private val DonBorder = Color(0x26FFFFFF)
private val DonCrimson = Color(0xFF5F222A)
private val DonCrimsonBright = Color(0xFFEAB84B)
private val DonMuted = Color(0xFFDCD9EA)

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
    val bodyMessage = config.supportMessage.ifBlank {
        "Animstream est 100% gratuit et sans publicité. Si l'application vous plaît, votre soutien aide à financer les serveurs et les mises à jour."
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DonSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, DonBorder, RoundedCornerShape(20.dp))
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
                        color = Color(0x445F222A),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(modifier = Modifier.padding(10.dp)) {
                            Icon(
                                imageVector = CineFlowIcons.Favorite,
                                contentDescription = null,
                                tint = DonCrimsonBright,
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
                            text = "100% sans pub · don libre",
                            color = DonMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Text(
                    text = bodyMessage,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )

                if (config.binancePayId.isNotBlank()) {
                    Surface(
                        color = DonBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, DonBorder, RoundedCornerShape(12.dp))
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
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "Copier",
                                color = DonCrimsonBright,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (config.usdtAddress.isNotBlank()) {
                    Surface(
                        color = DonBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, DonBorder, RoundedCornerShape(12.dp))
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
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Copier",
                                color = DonCrimsonBright,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (config.donateLinkUrl.startsWith("https://")) {
                    Button(
                        onClick = { openHttpsExternally(context, config.donateLinkUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = DonCrimson),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = config.donateLinkLabel.ifBlank { "Soutenir en ligne" },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = CineFlowIcons.OpenInNew,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Fermer", color = DonMuted, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
