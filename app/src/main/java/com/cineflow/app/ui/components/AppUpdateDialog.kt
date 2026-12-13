package com.cineflow.app.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cineflow.app.data.repository.ApkDownloadProgress
import com.cineflow.app.data.repository.AppUpdateConfig
import com.cineflow.app.data.repository.InAppUpdateInstaller
import com.cineflow.app.ui.icons.CineFlowIcons
import kotlinx.coroutines.launch
import java.io.File

private val UpSurface = Color(0xFF11131B)
private val UpBorder = Color(0xFF242938)
private val UpCrimson = Color(0xFFE11D48)
private val UpCrimsonBright = Color(0xFFF43F5E)
private val UpMuted = Color(0xFF94A3B8)

@Composable
fun AppUpdateDialog(
    config: AppUpdateConfig,
    currentVersionCode: Int,
    currentVersionName: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isObsolete = config.isObsolete(currentVersionCode)

    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<ApkDownloadProgress?>(null) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var needsInstallPermission by remember { mutableStateOf(false) }

    // Empêche de fermer la boîte si la version est obsolète
    if (isObsolete) {
        BackHandler(enabled = true) { /* Bloqué pour mise à jour obligatoire */ }
    }

    Dialog(
        onDismissRequest = {
            if (!isObsolete && !isDownloading) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !isObsolete && !isDownloading,
            dismissOnClickOutside = !isObsolete && !isDownloading
        )
    ) {
        Surface(
            color = UpSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (isObsolete) UpCrimsonBright else UpBorder,
                    RoundedCornerShape(20.dp)
                )
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = if (isObsolete) Color(0x33E11D48) else Color(0x2238BDF8),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(modifier = Modifier.padding(10.dp)) {
                            Icon(
                                imageVector = if (isObsolete) CineFlowIcons.Shield else CineFlowIcons.Bolt,
                                contentDescription = null,
                                tint = if (isObsolete) UpCrimsonBright else Color(0xFF38BDF8),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    val hasDownloadUrl = config.apkUrl.trim().startsWith("https://")

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isObsolete) {
                                if (!hasDownloadUrl) "ACCÈS SUSPENDU · MAINTENANCE" else "MISE À JOUR OBLIGATOIRE"
                            } else "MISE À JOUR DISPONIBLE",
                            color = if (isObsolete) UpCrimsonBright else Color(0xFF38BDF8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.6.sp
                        )
                        Text(
                            text = "Animstream v${config.latestVersionName}",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                Text(
                    text = if (isObsolete) {
                        if (!hasDownloadUrl) {
                            "Cette version de test d'Animstream (v$currentVersionName) est désormais fermée. L'accès est temporairement suspendu pendant la finalisation et la préparation de la prochaine version."
                        } else {
                            "Cette version d'Animstream (v$currentVersionName) est désormais obsolète et ne fonctionne plus. Veuillez installer la mise à jour officielle pour continuer à regarder vos animés."
                        }
                    } else {
                        "Une nouvelle version d'Animstream (v${config.latestVersionName}) est disponible. Installez-la pour profiter des dernières nouveautés et corrections."
                    },
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )

                if (config.changelog.isNotBlank()) {
                    Surface(
                        color = Color(0xFF08090C),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, UpBorder, RoundedCornerShape(10.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Nouveautés :",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = config.changelog,
                                color = UpMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                if (isDownloading) {
                    val p = downloadProgress
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Téléchargement de la mise à jour…",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${p?.percent ?: 0}%",
                                color = UpCrimsonBright,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ((p?.percent ?: 0) / 100f).coerceIn(0f, 1f) },
                            color = UpCrimson,
                            trackColor = Color(0xFF1E293B),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                    }
                }

                if (downloadProgress?.error != null) {
                    Text(
                        text = downloadProgress?.error.orEmpty(),
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.sp
                    )
                }

                if (needsInstallPermission) {
                    Text(
                        text = "Autorisation requise : veuillez autoriser Animstream à installer des applications dans les paramètres Android, puis réessayez.",
                        color = Color(0xFFFBBF24),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isObsolete && !isDownloading) {
                        TextButton(onClick = onDismiss) {
                            Text("Plus tard", color = UpMuted, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.width(8.dp))
                    }

                    if (isObsolete && !hasDownloadUrl) {
                        Surface(
                            color = Color(0xFF1E293B),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.Lock,
                                    contentDescription = null,
                                    tint = UpCrimsonBright,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Mise à jour en préparation…",
                                    color = Color(0xFFE2E8F0),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    } else {
                        Button(
                            enabled = !isDownloading,
                            onClick = {
                                val apk = downloadedFile
                                if (apk != null && apk.exists()) {
                                    if (!InAppUpdateInstaller.canRequestPackageInstalls(context)) {
                                        needsInstallPermission = true
                                        InAppUpdateInstaller.openManageUnknownAppSources(context)
                                    } else {
                                        val launched = InAppUpdateInstaller.launchApkInstallation(context, apk)
                                        if (!launched) {
                                            Toast.makeText(context, "Impossible de lancer l'installateur.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    return@Button
                                }

                                if (!InAppUpdateInstaller.canRequestPackageInstalls(context)) {
                                    needsInstallPermission = true
                                    InAppUpdateInstaller.openManageUnknownAppSources(context)
                                    Toast.makeText(context, "Autorisez l'installation pour Animstream", Toast.LENGTH_LONG).show()
                                    return@Button
                                }

                                needsInstallPermission = false
                                isDownloading = true
                                downloadProgress = ApkDownloadProgress(percent = 0)

                                scope.launch {
                                    val file = InAppUpdateInstaller.downloadApk(
                                        context = context,
                                        urlStr = config.apkUrl
                                    ) { prog ->
                                        downloadProgress = prog
                                    }
                                    isDownloading = false
                                    if (file != null && file.exists()) {
                                        downloadedFile = file
                                        InAppUpdateInstaller.launchApkInstallation(context, file)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = UpCrimson
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = if (downloadedFile != null) "Installer maintenant" else "Mettre à jour",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
