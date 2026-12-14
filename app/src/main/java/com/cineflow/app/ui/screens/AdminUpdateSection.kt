package com.cineflow.app.ui.screens

import android.widget.Toast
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
private val UpdAdminDanger = Color(0xFFDC2626)

@Composable
fun AdminUpdatePanel(
    initialConfig: AppUpdateConfig,
    onConfigSaved: (AppUpdateConfig) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val currentCode = BuildConfig.VERSION_CODE
    val currentName = BuildConfig.VERSION_NAME
    val hasRemoteDoc = initialConfig.updatedAt > 0L

    var latestCodeStr by remember(initialConfig) {
        mutableStateOf(
            (if (hasRemoteDoc) initialConfig.latestVersionCode else currentCode).toString()
        )
    }
    var latestName by remember(initialConfig) {
        mutableStateOf(
            if (hasRemoteDoc) initialConfig.latestVersionName else currentName
        )
    }
    var minCodeStr by remember(initialConfig) {
        mutableStateOf(initialConfig.minSupportedVersionCode.toString())
    }
    var apkUrl by remember(initialConfig) { mutableStateOf(initialConfig.apkUrl) }
    var changelog by remember(initialConfig) { mutableStateOf(initialConfig.changelog) }
    var forceUpdate by remember(initialConfig) { mutableStateOf(initialConfig.forceUpdate) }

    var isSaving by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }

    fun persistConfig(target: AppUpdateConfig, successMsg: String) {
        val cleanUrl = target.apkUrl.trim()
        if (cleanUrl.isNotBlank() && !cleanUrl.startsWith("https://")) {
            localError = "L'URL de l'APK doit impérativement débuter par https://"
            Toast.makeText(context, localError, Toast.LENGTH_LONG).show()
            return
        }

        scope.launch {
            isSaving = true
            localStatus = null
            localError = null
            runCatching {
                AppUpdateRepository.saveUpdateConfigAsAdmin(context, target.copy(apkUrl = cleanUrl))
            }.onSuccess { saved ->
                latestCodeStr = saved.latestVersionCode.toString()
                latestName = saved.latestVersionName
                minCodeStr = saved.minSupportedVersionCode.toString()
                apkUrl = saved.apkUrl
                changelog = saved.changelog
                forceUpdate = saved.forceUpdate
                onConfigSaved(saved)
                localStatus = successMsg
                Toast.makeText(context, successMsg, Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                localError = err.localizedMessage ?: "Échec de l'enregistrement Firestore."
                onError(err)
            }
            isSaving = false
        }
    }

    val isCurrentBlocked = initialConfig.isObsolete(currentCode)
    val isOldOnlyBlocked = !isCurrentBlocked && initialConfig.minSupportedVersionCode > 1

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
                        text = "Activez ou coupez l'accès des anciennes versions en 1 clic directement depuis ici, sans rien modifier sur Firestore, Supabase ou GitHub.",
                        color = UpdAdminMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Surface(
                        color = when {
                            isCurrentBlocked -> Color(0x44DC2626)
                            isOldOnlyBlocked -> Color(0x33F59E0B)
                            else -> Color(0x2210B981)
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                when {
                                    isCurrentBlocked -> Color(0x88F87171)
                                    isOldOnlyBlocked -> Color(0x66FBBF24)
                                    else -> Color(0x5534D399)
                                },
                                RoundedCornerShape(10.dp)
                            )
                    ) {
                        Text(
                            text = when {
                                isCurrentBlocked ->
                                    "⛔ Verrou actif : TOUTES les versions ≤ v$currentName (code $currentCode) sont bloquées"
                                isOldOnlyBlocked ->
                                    "⚠️ Obsolescence partielle : versions < code ${initialConfig.minSupportedVersionCode} bloquées"
                                else ->
                                    "✅ Aucun blocage actif : toutes les versions peuvent accéder à l'application"
                            },
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }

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

        // 2. Actions rapides d'obsolescence (1 clic)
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
                    Text(
                        text = "1. Actions rapides d'obsolescence (Kill Switch)",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Text(
                        text = "Fonctionne immédiatement sur tous les téléphones même sans lien APK. Toute personne ouvrant ou reprenant une version bloquée sera stoppée.",
                        color = UpdAdminMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Button(
                        enabled = !isSaving,
                        onClick = {
                            val baseLatest = maxOf(latestCodeStr.toIntOrNull() ?: currentCode, currentCode)
                            persistConfig(
                                AppUpdateConfig(
                                    latestVersionCode = baseLatest,
                                    latestVersionName = latestName.trim().ifBlank { currentName },
                                    minSupportedVersionCode = currentCode,
                                    apkUrl = apkUrl.trim(),
                                    changelog = changelog.trim(),
                                    forceUpdate = true
                                ),
                                "Anciennes versions (< v$currentName) rendues obsolètes ✓"
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = UpdAdminCrimson),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Bloquer anciennes versions (< v$currentName)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    Button(
                        enabled = !isSaving,
                        onClick = {
                            val blockedTarget = currentCode + 1
                            val baseLatest = maxOf(latestCodeStr.toIntOrNull() ?: blockedTarget, blockedTarget)
                            persistConfig(
                                AppUpdateConfig(
                                    latestVersionCode = baseLatest,
                                    latestVersionName = latestName.trim().ifBlank { currentName },
                                    minSupportedVersionCode = blockedTarget,
                                    apkUrl = apkUrl.trim(),
                                    changelog = changelog.trim(),
                                    forceUpdate = true
                                ),
                                "Accès bloqué pour toutes les versions (y compris v$currentName) ✓"
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = UpdAdminDanger),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Bloquer aussi v$currentName (Maintenance / Sans lien)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    if (initialConfig.minSupportedVersionCode > 1 || initialConfig.forceUpdate) {
                        OutlinedButton(
                            enabled = !isSaving,
                            onClick = {
                                val baseLatest = maxOf(latestCodeStr.toIntOrNull() ?: currentCode, currentCode)
                                persistConfig(
                                    AppUpdateConfig(
                                        latestVersionCode = baseLatest,
                                        latestVersionName = latestName.trim().ifBlank { currentName },
                                        minSupportedVersionCode = 1,
                                        apkUrl = apkUrl.trim(),
                                        changelog = changelog.trim(),
                                        forceUpdate = false
                                    ),
                                    "Blocage levé : toutes les versions sont réactivées ✓"
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Lever le blocage (Tout réactiver)",
                                color = UpdAdminSuccess,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }

        // 3. Configuration avancée / nouvelle version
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
                        text = "2. Paramètres personnalisés & lien APK (optionnel)",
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
                            label = { Text("Code cible (ex: 15)", fontSize = 12.sp) },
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
                            label = { Text("Nom version (ex: 1.4.8)", fontSize = 12.sp) },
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
                        value = minCodeStr,
                        onValueChange = { minCodeStr = it.filter(Char::isDigit) },
                        label = { Text("Version minimale autorisée (minSupportedVersionCode)", fontSize = 12.sp) },
                        placeholder = { Text("Ex: 15 pour bloquer v14", fontSize = 12.sp, color = UpdAdminSubtle) },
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

                    OutlinedTextField(
                        value = apkUrl,
                        onValueChange = { apkUrl = it },
                        label = { Text("Lien direct HTTPS vers l'APK (optionnel)", fontSize = 12.sp) },
                        placeholder = { Text("Laisser vide pour maintenance bloquante sans lien", fontSize = 11.sp, color = UpdAdminSubtle) },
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
                        label = { Text("Message / Changelog (visible par les utilisateurs)", fontSize = 12.sp) },
                        placeholder = { Text("• Nouvelle mise à jour en préparation", fontSize = 12.sp, color = UpdAdminSubtle) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 84.dp),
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
                            Text("Bloque aussi toute version < Code cible même sans modifier la version minimale", color = UpdAdminSubtle, fontSize = 11.sp)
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

        // 4. Bouton Enregistrer + retours visibles
        item {
            if (!localError.isNullOrBlank()) {
                Text(
                    text = localError.orEmpty(),
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
            if (!localStatus.isNullOrBlank()) {
                Text(
                    text = localStatus.orEmpty(),
                    color = UpdAdminSuccess,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }

            Button(
                onClick = {
                    val parsedMinCode = (minCodeStr.toIntOrNull() ?: 1).coerceIn(1, 1_000_000)
                    val rawLatest = latestCodeStr.toIntOrNull() ?: currentCode
                    val effectiveLatestCode = maxOf(rawLatest, parsedMinCode).coerceIn(1, 1_000_000)
                    persistConfig(
                        AppUpdateConfig(
                            latestVersionCode = effectiveLatestCode,
                            latestVersionName = latestName.trim().ifBlank { currentName },
                            minSupportedVersionCode = parsedMinCode,
                            apkUrl = apkUrl.trim(),
                            changelog = changelog.trim(),
                            forceUpdate = forceUpdate
                        ),
                        "Configuration de mise à jour enregistrée ✓"
                    )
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
