package com.cineflow.app.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.transfer.PreparedTransferFile
import com.cineflow.app.transfer.QrCodeUtils
import com.cineflow.app.transfer.TransferConnectionMode
import com.cineflow.app.transfer.TransferEngine
import com.cineflow.app.transfer.TransferNetworkManager
import com.cineflow.app.transfer.TransferProgressState
import com.cineflow.app.transfer.TransferProtocol
import com.cineflow.app.transfer.TransferQrPayload
import com.cineflow.app.transfer.TransferRole
import com.cineflow.app.ui.components.QrScannerView
import com.cineflow.app.ui.components.rememberHapticTrigger
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

private enum class TransferStep {
    ROLE,
    PICK_FILES,
    MODE,
    HOTSPOT_QR,
    WIFI_SCAN,
    TRANSFERRING
}

@Composable
fun TransferDialog(
    downloads: List<DownloadedEpisodeEntity>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val theme = LocalAnimstreamTheme.current
    val scope = rememberCoroutineScope()
    val triggerHaptic = rememberHapticTrigger()
    val engine = remember(context) { TransferEngine(context) }

    val completedDownloads = remember(downloads) {
        downloads.filter { it.status == DownloadStatus.COMPLETED.name }
            .sortedWith(compareBy({ it.title.lowercase() }, { it.seasonNumber }, { it.episodeNumber }))
    }

    var step by remember { mutableStateOf(TransferStep.ROLE) }
    var role by remember { mutableStateOf<TransferRole?>(null) }
    var selectedIds by remember { mutableStateOf(completedDownloads.map { it.id }.toSet()) }
    var permissions by remember { mutableStateOf(TransferNetworkManager.getPermissionsStatus(context)) }

    var hotspotSsid by remember { mutableStateOf("") }
    var hotspotPassword by remember { mutableStateOf("") }
    var qrContent by remember { mutableStateOf("") }
    var hotspotStatus by remember { mutableStateOf("") }
    var serverIp by remember { mutableStateOf("") }
    var transferState by remember { mutableStateOf(TransferProgressState()) }
    var preparedFiles by remember { mutableStateOf<List<PreparedTransferFile>>(emptyList()) }
    var scanError by remember { mutableStateOf<String?>(null) }

    val qrBitmap = remember(qrContent) {
        if (qrContent.isNotBlank()) QrCodeUtils.generateQrBitmap(qrContent, 720) else null
    }

    fun cleanupSession() {
        engine.cancel()
        TransferNetworkManager.releaseAll(context)
    }

    // Rafraîchir l'état des permissions au retour depuis les Paramètres Android
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = TransferNetworkManager.getPermissionsStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            cleanupSession()
        }
    }

    val mainExecutor = remember(context) { androidx.core.content.ContextCompat.getMainExecutor(context) }

    val startHotspotServer: () -> Unit = {
        val chosenRole = role ?: TransferRole.SENDER
        step = TransferStep.HOTSPOT_QR
        hotspotStatus = "Activation du point d'accès et du serveur rapide…"
        qrContent = ""
        hotspotSsid = ""
        hotspotPassword = ""

        val sessionToken = TransferProtocol.generateSessionToken()
        val outgoing = if (chosenRole == TransferRole.SENDER) {
            engine.prepareOutgoingFiles(completedDownloads.filter { it.id in selectedIds })
        } else {
            emptyList()
        }
        preparedFiles = outgoing

        if (chosenRole == TransferRole.SENDER && outgoing.isEmpty()) {
            transferState = TransferProgressState(
                isActive = false,
                error = "Aucun fichier vidéo hors-ligne valide sélectionné."
            )
            step = TransferStep.TRANSFERRING
        } else {
            TransferNetworkManager.startLocalHotspot(
                context = context,
                onReady = { info ->
                    hotspotSsid = info.ssid
                    hotspotPassword = info.password
                    serverIp = info.ip
                    hotspotStatus = "Point d'accès actif — scannez ce QR code sur l'autre téléphone"

                    scope.launch {
                        engine.runAsServer(
                            role = chosenRole,
                            token = sessionToken,
                            filesToSend = outgoing,
                            onPortBound = { boundPort ->
                                val payload = TransferQrPayload(
                                    role = chosenRole.name,
                                    mode = TransferConnectionMode.HOTSPOT.name,
                                    ip = info.ip,
                                    port = boundPort,
                                    token = sessionToken,
                                    ssid = info.ssid,
                                    password = info.password,
                                    deviceName = Build.MODEL.orEmpty().take(32)
                                )
                                val encoded = TransferProtocol.encodeQrPayload(payload)
                                mainExecutor.execute { qrContent = encoded }
                            },
                            onProgress = { state ->
                                mainExecutor.execute {
                                    transferState = state
                                    if (state.isCompleted || state.error != null || state.bytesTransferred > 0L) {
                                        step = TransferStep.TRANSFERRING
                                    }
                                }
                            }
                        )
                    }
                },
                onError = { msg ->
                    val fallbackIp = TransferNetworkManager.detectLocalIpv4(preferHotspot = true)
                    if (fallbackIp.isNotBlank()) {
                        serverIp = fallbackIp
                        hotspotStatus = "Activez votre point d'accès ou Wi-Fi commun — QR prêt ($fallbackIp)"
                        scope.launch {
                            engine.runAsServer(
                                role = chosenRole,
                                token = sessionToken,
                                filesToSend = outgoing,
                                onPortBound = { boundPort ->
                                    val payload = TransferQrPayload(
                                        role = chosenRole.name,
                                        mode = TransferConnectionMode.HOTSPOT.name,
                                        ip = fallbackIp,
                                        port = boundPort,
                                        token = sessionToken,
                                        deviceName = Build.MODEL.orEmpty().take(32)
                                    )
                                    val encoded = TransferProtocol.encodeQrPayload(payload)
                                    mainExecutor.execute { qrContent = encoded }
                                },
                                onProgress = { state ->
                                    mainExecutor.execute {
                                        transferState = state
                                        if (state.isCompleted || state.error != null || state.bytesTransferred > 0L) {
                                            step = TransferStep.TRANSFERRING
                                        }
                                    }
                                }
                            )
                        }
                    } else {
                        hotspotStatus = msg
                    }
                }
            )
        }
    }

    val handleQrScanned: (String) -> Unit = { raw ->
        val payload = TransferProtocol.decodeQrPayload(raw)
        if (payload == null) {
            scanError = "QR code invalide. Scannez le QR code affiché par Animstream."
        } else {
            scanError = null
            triggerHaptic()
            val localRole = role ?: TransferRole.RECEIVER
            val outgoing = if (payload.role == TransferRole.RECEIVER.name) {
                engine.prepareOutgoingFiles(completedDownloads.filter { it.id in selectedIds })
            } else {
                emptyList()
            }
            preparedFiles = outgoing
            step = TransferStep.TRANSFERRING
            transferState = TransferProgressState(
                isActive = true,
                statusText = if (payload.ssid.isNotBlank()) {
                    "Connexion automatique au point d'accès « ${payload.ssid} »…"
                } else {
                    "Connexion rapide à ${payload.ip}…"
                }
            )

            TransferNetworkManager.connectToHotspot(
                context = context,
                ssid = payload.ssid,
                password = payload.password,
                onConnected = { network ->
                    scope.launch {
                        engine.runAsClient(
                            localRole = localRole,
                            target = payload,
                            network = network,
                            filesToSend = outgoing,
                            onProgress = { state ->
                                mainExecutor.execute { transferState = state }
                            }
                        )
                    }
                },
                onError = { errMsg ->
                    mainExecutor.execute {
                        transferState = TransferProgressState(isActive = false, error = errMsg)
                    }
                }
            )
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissions = TransferNetworkManager.getPermissionsStatus(context)
        if (granted) {
            scanError = null
            step = TransferStep.WIFI_SCAN
        } else {
            Toast.makeText(context, "Permission caméra requise pour scanner le QR code.", Toast.LENGTH_LONG).show()
        }
    }

    val wifiPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissions = TransferNetworkManager.getPermissionsStatus(context)
        if (permissions.nearbyWifiGranted) {
            startHotspotServer()
        } else {
            Toast.makeText(
                context,
                "Autorisez Appareils à proximité / Localisation pour créer le point d'accès.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val allRuntimePermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissions = TransferNetworkManager.getPermissionsStatus(context)
    }

    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedCol = theme.textOnSurface.copy(alpha = 0.72f)

    Dialog(
        onDismissRequest = {
            cleanupSession()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .border(1.dp, borderCol, RoundedCornerShape(26.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (step != TransferStep.ROLE) {
                            IconButton(
                                onClick = {
                                    cleanupSession()
                                    scanError = null
                                    step = when (step) {
                                        TransferStep.PICK_FILES -> TransferStep.ROLE
                                        TransferStep.MODE -> if (role == TransferRole.SENDER) TransferStep.PICK_FILES else TransferStep.ROLE
                                        TransferStep.HOTSPOT_QR, TransferStep.WIFI_SCAN -> TransferStep.MODE
                                        TransferStep.TRANSFERRING -> TransferStep.ROLE
                                        TransferStep.ROLE -> TransferStep.ROLE
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Retour",
                                    tint = theme.textOnSurface
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Transférer des épisodes",
                                color = theme.textOnSurface,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Black
                            )
                            Text(
                                text = "Transfert direct haute vitesse · sans internet",
                                color = mutedCol,
                                fontSize = 11.sp
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            cleanupSession()
                            onDismiss()
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .background(theme.textOnSurface.copy(alpha = 0.08f), CircleShape)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = theme.textOnSurface, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                when (step) {
                    TransferStep.ROLE -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    TransferChoiceCard(
                                        title = "Envoyer",
                                        subtitle = "${completedDownloads.size} épisode(s) prêt(s)",
                                        accentColor = theme.gold,
                                        enabled = completedDownloads.isNotEmpty(),
                                        onClick = {
                                            triggerHaptic()
                                            role = TransferRole.SENDER
                                            selectedIds = completedDownloads.map { it.id }.toSet()
                                            step = TransferStep.PICK_FILES
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TransferChoiceCard(
                                        title = "Recevoir",
                                        subtitle = "Ajouter à Hors-ligne",
                                        accentColor = Color(0xFF34D399),
                                        enabled = true,
                                        onClick = {
                                            triggerHaptic()
                                            role = TransferRole.RECEIVER
                                            step = TransferStep.MODE
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            item {
                                Surface(
                                    color = theme.surfaceMuted,
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Autorisations pour un transfert fluide",
                                            color = theme.textOnSurface,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "L'app utilise la caméra (QR code), l'accès Wi-Fi/Point d'accès, les paramètres système et la superposition sur les autres apps.",
                                            color = mutedCol,
                                            fontSize = 11.sp
                                        )

                                        PermissionRow(
                                            label = "Caméra (scan QR code)",
                                            granted = permissions.cameraGranted,
                                            onRequest = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
                                        )
                                        PermissionRow(
                                            label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                "Appareils à proximité (Wi-Fi / Hotspot)"
                                            } else {
                                                "Localisation (Wi-Fi / Hotspot)"
                                            },
                                            granted = permissions.nearbyWifiGranted,
                                            onRequest = {
                                                val perms = buildList {
                                                    addAll(TransferNetworkManager.requiredWifiRuntimePermissions())
                                                    if (!permissions.cameraGranted) add(Manifest.permission.CAMERA)
                                                }.toTypedArray()
                                                allRuntimePermissionsLauncher.launch(perms)
                                            }
                                        )
                                        PermissionRow(
                                            label = "Superposition sur les autres apps",
                                            granted = permissions.overlayGranted,
                                            onRequest = {
                                                runCatching {
                                                    context.startActivity(
                                                        TransferNetworkManager.buildOverlayPermissionIntent(context)
                                                    )
                                                }
                                            }
                                        )
                                        PermissionRow(
                                            label = "Modifier paramètres (Wi-Fi / Hotspot)",
                                            granted = permissions.writeSettingsGranted,
                                            onRequest = {
                                                runCatching {
                                                    context.startActivity(
                                                        TransferNetworkManager.buildWriteSettingsPermissionIntent(context)
                                                    )
                                                }
                                            }
                                        )
                                    }
                                }
                            }

                            item {
                                Surface(
                                    color = theme.accent.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Vitesse maximale : flux séquentiel pur (tampons 1 Mo, blocs 256 Ko) sans revérification lente à chaque tranche. Une seule vérification finale garantit un fichier propre et jouable.",
                                        color = theme.textOnSurface,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }

                    TransferStep.PICK_FILES -> {
                        val selectedCount = completedDownloads.count { it.id in selectedIds }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$selectedCount / ${completedDownloads.size} épisode(s) sélectionné(s)",
                                color = theme.textOnSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(
                                onClick = {
                                    selectedIds = if (selectedCount == completedDownloads.size) {
                                        emptySet()
                                    } else {
                                        completedDownloads.map { it.id }.toSet()
                                    }
                                }
                            ) {
                                Text(
                                    text = if (selectedCount == completedDownloads.size) "Tout décocher" else "Tout sélectionner",
                                    color = theme.gold,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(completedDownloads, key = { it.id }) { ep ->
                                val isSelected = ep.id in selectedIds
                                Surface(
                                    color = if (isSelected) theme.accent.copy(alpha = 0.22f) else theme.surfaceMuted,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            1.dp,
                                            if (isSelected) theme.gold else borderCol,
                                            RoundedCornerShape(14.dp)
                                        )
                                        .clickable {
                                            selectedIds = if (isSelected) selectedIds - ep.id else selectedIds + ep.id
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Checkbox(
                                            checked = isSelected,
                                            onCheckedChange = {
                                                selectedIds = if (isSelected) selectedIds - ep.id else selectedIds + ep.id
                                            },
                                            colors = CheckboxDefaults.colors(checkedColor = theme.gold)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = ep.title,
                                                color = theme.textOnSurface,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "S${ep.seasonNumber}E${ep.episodeNumber} · ${ep.language} · ${ep.fileSize.ifBlank { "Prêt" }}",
                                                color = mutedCol,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                triggerHaptic()
                                step = TransferStep.MODE
                            },
                            enabled = selectedCount > 0,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.textOnAccent
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text(
                                text = "Continuer ($selectedCount épisode(s))",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }

                    TransferStep.MODE -> {
                        val isSender = role == TransferRole.SENDER
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (isSender) {
                                    "Choisissez comment envoyer vos épisodes"
                                } else {
                                    "Choisissez comment recevoir les épisodes"
                                },
                                color = theme.textOnSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )

                            TransferChoiceCard(
                                title = "Point d'accès",
                                subtitle = "Active le partage et affiche automatiquement un QR code",
                                accentColor = theme.gold,
                                enabled = true,
                                onClick = {
                                    triggerHaptic()
                                    permissions = TransferNetworkManager.getPermissionsStatus(context)
                                    if (!permissions.nearbyWifiGranted) {
                                        wifiPermissionLauncher.launch(TransferNetworkManager.requiredWifiRuntimePermissions())
                                    } else {
                                        startHotspotServer()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            TransferChoiceCard(
                                title = "Wi-Fi",
                                subtitle = "Active automatiquement la caméra pour scanner le QR code",
                                accentColor = Color(0xFF38BDF8),
                                enabled = true,
                                onClick = {
                                    triggerHaptic()
                                    permissions = TransferNetworkManager.getPermissionsStatus(context)
                                    if (!permissions.cameraGranted) {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    } else {
                                        scanError = null
                                        step = TransferStep.WIFI_SCAN
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { TransferNetworkManager.openWifiPanelOrSettings(context) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(15.dp), tint = theme.gold)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Réglages Wi-Fi", color = theme.textOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { TransferNetworkManager.openHotspotSettings(context) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(15.dp), tint = theme.gold)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Point d'accès", color = theme.textOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    TransferStep.HOTSPOT_QR -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = hotspotStatus.ifBlank { "Préparation du QR code…" },
                                color = theme.textOnSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )

                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(22.dp),
                                modifier = Modifier.size(260.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    if (qrBitmap != null) {
                                        Image(
                                            bitmap = qrBitmap.asImageBitmap(),
                                            contentDescription = "QR code de transfert Animstream",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(14.dp)
                                        )
                                    } else {
                                        CircularProgressIndicator(color = Color.Black)
                                    }
                                }
                            }

                            Surface(
                                color = theme.surfaceMuted,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (hotspotSsid.isNotBlank()) {
                                        Text("Réseau : $hotspotSsid", color = theme.textOnSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    if (hotspotPassword.isNotBlank()) {
                                        Text("Mot de passe : $hotspotPassword", color = mutedCol, fontSize = 12.sp)
                                    }
                                    if (serverIp.isNotBlank()) {
                                        Text("Adresse locale : $serverIp", color = mutedCol, fontSize = 11.sp)
                                    }
                                    Text(
                                        text = if (role == TransferRole.SENDER) {
                                            "${preparedFiles.size} épisode(s) prêt(s) (${TransferProtocol.formatBytes(preparedFiles.sumOf { it.item.fileSize })})"
                                        } else {
                                            "Prêt à recevoir les épisodes envoyés"
                                        },
                                        color = theme.gold,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { TransferNetworkManager.openHotspotSettings(context) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Ouvrir Hotspot", color = theme.textOnSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { startHotspotServer() },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, tint = theme.gold, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Régénérer", color = theme.textOnSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    TransferStep.WIFI_SCAN -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Scannez le QR code affiché sur l'autre téléphone",
                                color = theme.textOnSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )

                            QrScannerView(
                                accentColor = theme.gold,
                                hintText = "Alignez le QR code dans le cadre",
                                onQrScanned = handleQrScanned,
                                onError = { err -> scanError = err },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )

                            if (!scanError.isNullOrBlank()) {
                                Text(
                                    text = scanError.orEmpty(),
                                    color = Color(0xFFFCA5A5),
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            OutlinedButton(
                                onClick = { TransferNetworkManager.openWifiPanelOrSettings(context) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, tint = theme.gold, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Activer / choisir un réseau Wi-Fi", color = theme.textOnSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    TransferStep.TRANSFERRING -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (transferState.isCompleted) {
                                Surface(
                                    color = Color(0xFF34D399).copy(alpha = 0.20f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(34.dp))
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                Text(
                                    text = transferState.statusText,
                                    color = theme.textOnSurface,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Black,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "${TransferProtocol.formatBytes(transferState.bytesTransferred)} transférés · ${TransferProtocol.formatSpeed(transferState.speedBytesPerSec)}",
                                    color = mutedCol,
                                    fontSize = 13.sp
                                )
                                Spacer(Modifier.height(22.dp))
                                Button(
                                    onClick = {
                                        cleanupSession()
                                        onDismiss()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = theme.accent,
                                        contentColor = theme.textOnAccent
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(0.75f)
                                ) {
                                    Text("Terminé", fontWeight = FontWeight.Bold)
                                }
                            } else if (transferState.error != null) {
                                Text(
                                    text = "Transfert interrompu",
                                    color = Color(0xFFFCA5A5),
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = transferState.error.orEmpty(),
                                    color = mutedCol,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(18.dp))
                                Button(
                                    onClick = {
                                        cleanupSession()
                                        transferState = TransferProgressState()
                                        step = TransferStep.MODE
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = theme.accent,
                                        contentColor = theme.textOnAccent
                                    ),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Réessayer", fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Text(
                                    text = "${transferState.progressPercent}%",
                                    color = theme.gold,
                                    fontSize = 38.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = transferState.statusText.ifBlank { "Transfert en cours…" },
                                    color = theme.textOnSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                if (transferState.currentFileName.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "(${transferState.currentFileIndex}/${transferState.totalFiles}) ${transferState.currentFileName}",
                                        color = mutedCol,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.height(16.dp))
                                LinearProgressIndicator(
                                    progress = { transferState.progressPercent / 100f },
                                    color = theme.gold,
                                    trackColor = theme.textOnSurface.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = TransferProtocol.formatSpeed(transferState.speedBytesPerSec),
                                        color = Color(0xFF34D399),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${TransferProtocol.formatBytes(transferState.bytesTransferred)} / ${TransferProtocol.formatBytes(transferState.totalBytes)}",
                                        color = mutedCol,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        text = "ETA ${TransferProtocol.formatEta(transferState.etaSeconds)}",
                                        color = mutedCol,
                                        fontSize = 12.sp
                                    )
                                }
                                Spacer(Modifier.height(22.dp))
                                OutlinedButton(
                                    onClick = {
                                        cleanupSession()
                                        step = TransferStep.ROLE
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Annuler", color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferChoiceCard(
    title: String,
    subtitle: String,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = LocalAnimstreamTheme.current
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = theme.surfaceMuted,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .border(
                1.dp,
                if (enabled) accentColor.copy(alpha = 0.45f) else theme.textOnSurface.copy(alpha = 0.12f),
                RoundedCornerShape(18.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(if (enabled) accentColor else theme.textOnSurface.copy(alpha = 0.3f), CircleShape)
            )
            Text(
                text = title,
                color = if (enabled) theme.textOnSurface else theme.textOnSurface.copy(alpha = 0.45f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = subtitle,
                color = theme.textOnSurface.copy(alpha = if (enabled) 0.72f else 0.38f),
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onRequest: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = theme.textOnSurface,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        if (granted) {
            Text(
                text = "OK",
                color = Color(0xFF34D399),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        } else {
            TextButton(
                onClick = onRequest,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Autoriser",
                    color = theme.gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
