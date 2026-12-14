package com.cineflow.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cineflow.app.BuildConfig
import com.cineflow.app.data.repository.AppUpdateConfig
import com.cineflow.app.data.repository.AppUpdateRepository
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.icons.CineFlowIcons
import kotlinx.coroutines.launch

private val UpdAdminSurface = Color(0xFF3A2338)
private val UpdAdminBorder = Color(0x26FFFFFF)
private val UpdAdminCrimson = Color(0xFF5F222A)
private val UpdAdminCrimsonBright = Color(0xFFEAB84B)
private val UpdAdminMuted = Color(0xFFDCD9EA)
private val UpdAdminSubtle = Color(0xFFB4B0C8)
private val UpdAdminSuccess = Color(0xFF10B981)
private val UpdAdminAmber = Color(0xFFF59E0B)

@Composable
fun AdminUpdatePanel(
    initialConfig: AppUpdateConfig,
    onConfigSaved: (AppUpdateConfig) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var latestCodeStr by remember(initialConfig) { mutableStateOf(initialConfig.latestVersionCode.toString()) }
    var latestName by remember(initialConfig) { mutableStateOf(initialConfig.latestVersionName) }
    var minCodeStr by remember(initialConfig) { mutableStateOf(initialConfig.minSupportedVersionCode.toString()) }
    var apkUrl by remember(initialConfig) { mutableStateOf(initialConfig.apkUrl) }
    var changelog by remember(initialConfig) { mutableStateOf(initialConfig.changelog) }
    var forceUpdate by remember(initialConfig) { mutableStateOf(initialConfig.forceUpdate) }

    var isSaving by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<String?>(null) }

    val currentCode = BuildConfig.VERSION_CODE
    val currentName = BuildConfig.VERSION_NAME

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        // 1. État actuel de l'application
        item {
            Surface(
                color = UpdAdminSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, UpdAdminBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.CloudDownload,
                            contentDescription = null,
                            tint = UpdAdminCrimsonBright,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Gestion des Mises à jour & Obsolescence",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "Contrôlez à distance le déploiement des APK (hébergés sur Supabase Storage ou votre CDN) et rendez obsolètes les anciennes versions pour forcer les utilisateurs à se mettre à jour.",
                        color = UpdAdminMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = Color(0xFF2B192A),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .border(1.dp, UpdAdminBorder, RoundedCornerShape(10.dp))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("Version actuelle (Ce build)", color = UpdAdminSubtle, fontSize = 10.sp)
                                Text("v$currentName ($currentCode)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Surface(
                            color = Color(0xFF2B192A),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .border(1.dp, UpdAdminBorder, RoundedCornerShape(10.dp))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("Cible distante", color = UpdAdminSubtle, fontSize = 10.sp)
                                Text(
                                    "v$latestName ($latestCodeStr)",
                                    color = if (initialConfig.isUpdateAvailable(currentCode)) UpdAdminAmber else UpdAdminSuccess,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (initialConfig.updatedAt > 0L) {
                        Text(
                            text = "Dernière modification : ${formatCommunityDate(initialConfig.updatedAt)}",
                            color = UpdAdminSubtle,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // 2. Configuration de la nouvelle version
        item {
            Surface(
                color = UpdAdminSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, UpdAdminBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "1. Définir la version la plus récente",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = latestCodeStr,
                            onValueChange = { latestCodeStr = it.filter(Char::isDigit) },
                            label = { Text("Code version (ex: 14)", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = UpdAdminCrimson,
                                unfocusedBorderColor = UpdAdminBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                        OutlinedTextField(
                            value = latestName,
                            onValueChange = { latestName = it.take(30) },
                            label = { Text("Nom version (ex: 1.4.7)", fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = UpdAdminCrimson,
                                unfocusedBorderColor = UpdAdminBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                    }

                    OutlinedTextField(
                        value = apkUrl,
                        onValueChange = { apkUrl = it },
                        label = { Text("Lien direct HTTPS vers l'APK", fontSize = 12.sp) },
                        placeholder = { Text("https://xxx.supabase.co/storage/v1/object/public/app-updates/app.apk", fontSize = 11.sp, color = UpdAdminSubtle) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = UpdAdminCrimson,
                            unfocusedBorderColor = UpdAdminBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )

                    OutlinedTextField(
                        value = changelog,
                        onValueChange = { changelog = it.take(1000) },
                        label = { Text("Nouveautés / Changelog (visible par les utilisateurs)", fontSize = 12.sp) },
                        placeholder = { Text("• Correction des lecteurs\n• Ajout du nouveau catalogue", fontSize = 12.sp, color = UpdAdminSubtle) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 90.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = UpdAdminCrimson,
                            unfocusedBorderColor = UpdAdminBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                }
            }
        }

        // 3. Obsolescence et verrouillage
        item {
            Surface(
                color = UpdAdminSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, UpdAdminBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "2. Rendre obsolètes les anciennes versions (Kill Switch)",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Toute version d'Animstream dont le versionCode est inférieur à la version minimale ci-dessous sera immédiatement bloquée. L'utilisateur ne pourra rien faire d'autre que mettre à jour.",
                        color = UpdAdminMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    OutlinedTextField(
                        value = minCodeStr,
                        onValueChange = { minCodeStr = it.filter(Char::isDigit) },
                        label = { Text("Version minimale autorisée (minSupportedVersionCode)", fontSize = 12.sp) },
                        placeholder = { Text("Ex: 13", fontSize = 12.sp, color = UpdAdminSubtle) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = UpdAdminCrimson,
                            unfocusedBorderColor = UpdAdminBorder,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Forcer la mise à jour (Bloquant)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Empêche de fermer la fenêtre de mise à jour même pour les versions non obsolètes", color = UpdAdminSubtle, fontSize = 11.sp)
                        }
                        Switch(
                            checked = forceUpdate,
                            onCheckedChange = { forceUpdate = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = UpdAdminCrimson
                            )
                        )
                    }
                }
            }
        }

        // 4. Guide d'hébergement Supabase Storage
        item {
            Surface(
                color = UpdAdminSurface,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, UpdAdminBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "💡 Où déposer votre fichier APK (Hors GitHub) ?",
                        color = UpdAdminAmber,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "1. Connectez-vous à votre console Supabase.\n" +
                            "2. Allez dans 'Storage' et créez un bucket Public nommé 'app-updates'.\n" +
                            "3. Déposez-y votre fichier APK (ex: animstream-1.4.7.apk).\n" +
                            "4. Cliquez sur 'Get Public URL' et collez le lien dans le champ ci-dessus.\n" +
                            "5. Cliquez sur 'Sauvegarder'. Dès lors, tous les utilisateurs recevront l'alerte et téléchargeront l'APK directement dans l'application !",
                        color = UpdAdminMuted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        // 5. Bouton Enregistrer
        item {
            if (localStatus != null) {
                Text(
                    text = localStatus.orEmpty(),
                    color = UpdAdminSuccess,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            Button(
                onClick = {
                    val parsedLatestCode = latestCodeStr.toIntOrNull() ?: currentCode
                    val parsedMinCode = minCodeStr.toIntOrNull() ?: 1
                    val cleanUrl = apkUrl.trim()

                    if (cleanUrl.isNotBlank() && !cleanUrl.startsWith("https://")) {
                        Toast.makeText(context, "L'URL de l'APK doit impérativement débuter par https://", Toast.LENGTH_LONG).show()
                        return@Button
                    }

                    scope.launch {
                        isSaving = true
                        localStatus = null
                        runCatching {
                            val newConfig = AppUpdateConfig(
                                latestVersionCode = parsedLatestCode,
                                latestVersionName = latestName.trim().ifBlank { currentName },
                                minSupportedVersionCode = parsedMinCode,
                                apkUrl = cleanUrl,
                                changelog = changelog.trim(),
                                forceUpdate = forceUpdate
                            )
                            AppUpdateRepository.saveUpdateConfigAsAdmin(context, newConfig)
                        }.onSuccess { saved ->
                            onConfigSaved(saved)
                            localStatus = "Configuration de mise à jour enregistrée avec succès !"
                            Toast.makeText(context, "Mise à jour enregistrée !", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            onError(err)
                        }
                        isSaving = false
                    }
                },
                enabled = !isSaving,
                colors = ButtonDefaults.buttonColors(containerColor = UpdAdminCrimson),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Text("Sauvegarder la configuration", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }
}
