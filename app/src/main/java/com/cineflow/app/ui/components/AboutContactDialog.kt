package com.cineflow.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cineflow.app.BuildConfig
import com.cineflow.app.data.repository.AboutContactConfig
import com.cineflow.app.data.repository.AboutContactRepository
import com.cineflow.app.ui.icons.CineFlowIcons

private val AboutSurface = Color(0xFF3A2338)
private val AboutBg = Color(0xFF2B192A)
private val AboutBorder = Color(0x26FFFFFF)
private val AboutCrimson = Color(0xFF5F222A)
private val AboutCrimsonBright = Color(0xFFEAB84B)
private val AboutMuted = Color(0xFFDCD9EA)
private val AboutSubtle = Color(0xFFB4B0C8)

private fun copyEmailToClipboard(context: Context, value: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("E-mail de contact", value))
    }
    Toast.makeText(context, "Adresse e-mail copiée ✓", Toast.LENGTH_SHORT).show()
}

private fun openSafeContactUrl(context: Context, url: String) {
    val clean = url.replace("\r", "").replace("\n", "").trim()
    if (!SocialVideoUrlHelper.isSafeExternalHttpsUrl(clean)) {
        Toast.makeText(context, "Lien externe invalide.", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)))
    }.onFailure {
        Toast.makeText(context, "Impossible d'ouvrir ce lien.", Toast.LENGTH_SHORT).show()
    }
}

private fun openSafeMailto(context: Context, email: String, appTitle: String) {
    val cleanEmail = email.replace("\r", "").replace("\n", "").trim()
    if (cleanEmail.isBlank() || !AboutContactRepository.isValidEmailOrBlank(cleanEmail)) {
        Toast.makeText(context, "Adresse e-mail invalide.", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:${Uri.encode(cleanEmail)}")
            putExtra(Intent.EXTRA_SUBJECT, "Contact $appTitle (v${BuildConfig.VERSION_NAME})")
        }
        context.startActivity(intent)
    }.onFailure {
        copyEmailToClipboard(context, cleanEmail)
    }
}

@Composable
fun AboutContactDialog(
    config: AboutContactConfig,
    showDonateButton: Boolean = false,
    onOpenDonate: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val appTitle = config.appTitle.ifBlank { "Animstream" }
    val description = config.aboutDescription.ifBlank {
        "Animstream est une application dédiée au streaming et au téléchargement hors-ligne d'animés en VOSTFR et VF."
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = AboutSurface,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, AboutBorder, RoundedCornerShape(24.dp))
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AboutCrimson)
                            .border(1.dp, Color(0x55EAB84B), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Info,
                            contentDescription = null,
                            tint = AboutCrimsonBright,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "À propos · $appTitle",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                            color = AboutMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Text(
                    text = description,
                    color = Color(0xFFE2E8F0),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )

                if (config.developerNote.isNotBlank()) {
                    Surface(
                        color = AboutBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, AboutBorder, RoundedCornerShape(12.dp))
                    ) {
                        Text(
                            text = config.developerNote,
                            color = AboutMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                HorizontalDivider(color = AboutBorder, thickness = 1.dp)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Email,
                        contentDescription = null,
                        tint = AboutCrimsonBright,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Nous contacter",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (config.contactEmail.isNotBlank()) {
                    Surface(
                        color = AboutBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, AboutBorder, RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Adresse e-mail",
                                    color = AboutMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = config.contactEmail,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { copyEmailToClipboard(context, config.contactEmail) }) {
                                    Text("Copier", color = AboutMuted, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                }
                                TextButton(onClick = { openSafeMailto(context, config.contactEmail, appTitle) }) {
                                    Text("Écrire", color = AboutCrimsonBright, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                if (config.contactUrl.isNotBlank() && SocialVideoUrlHelper.isSafeExternalHttpsUrl(config.contactUrl)) {
                    Button(
                        onClick = { openSafeContactUrl(context, config.contactUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = AboutCrimson),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = config.contactLabel.ifBlank { "Ouvrir le lien de contact" },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (config.contactEmail.isBlank() && config.contactUrl.isBlank()) {
                    Text(
                        text = "Aucun canal de contact externe configuré pour le moment. Vous pouvez aussi laisser un message dans l'onglet Social.",
                        color = AboutSubtle,
                        fontSize = 12.sp
                    )
                }

                if (config.availabilityNote.isNotBlank()) {
                    Text(
                        text = config.availabilityNote,
                        color = AboutMuted,
                        fontSize = 11.sp
                    )
                }

                if (showDonateButton) {
                    Button(
                        onClick = onOpenDonate,
                        colors = ButtonDefaults.buttonColors(containerColor = AboutCrimson),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0x66EAB84B), RoundedCornerShape(14.dp))
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Favorite,
                            contentDescription = null,
                            tint = AboutCrimsonBright,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Soutenir Animstream",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    color = AboutBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, AboutBorder, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Shield,
                            contentDescription = null,
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "100% sans publicité · Aucun compte requis · Connexions sécurisées",
                            color = Color(0xFFCBD5E1),
                            fontSize = 11.sp
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Fermer", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
