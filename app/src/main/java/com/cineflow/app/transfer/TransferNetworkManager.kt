package com.cineflow.app.transfer

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

data class TransferPermissionsStatus(
    val cameraGranted: Boolean,
    val overlayGranted: Boolean,
    val writeSettingsGranted: Boolean,
    val nearbyWifiGranted: Boolean
) {
    val allGranted: Boolean
        get() = cameraGranted && overlayGranted && writeSettingsGranted && nearbyWifiGranted
}

data class LocalHotspotInfo(
    val ssid: String,
    val password: String,
    val ip: String
)

object TransferNetworkManager {
    @Volatile private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun requiredWifiRuntimePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun getPermissionsStatus(context: Context): TransferPermissionsStatus {
        val cameraGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        val overlayGranted = Settings.canDrawOverlays(context)
        val writeSettingsGranted = Settings.System.canWrite(context)
        val nearbyWifiGranted = requiredWifiRuntimePermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        return TransferPermissionsStatus(
            cameraGranted = cameraGranted,
            overlayGranted = overlayGranted,
            writeSettingsGranted = writeSettingsGranted,
            nearbyWifiGranted = nearbyWifiGranted
        )
    }

    fun buildOverlayPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildWriteSettingsPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openWifiPanelOrSettings(context: Context) {
        val launched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.startActivity(
                    Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
        } else {
            false
        }
        if (!launched) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    fun openHotspotSettings(context: Context) {
        val opened = runCatching {
            val intent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName("com.android.settings", "com.android.settings.TetherSettings")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.isSuccess
        if (!opened) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    fun detectLocalIpv4(preferHotspot: Boolean = false): String {
        val interfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val candidates = mutableListOf<Pair<Int, String>>()
        for (iface in interfaces) {
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase()
            val priority = when {
                preferHotspot && (name.startsWith("ap") || name.startsWith("swlan") || name.contains("tether") || name.startsWith("rndis")) -> 0
                name.startsWith("wlan") -> if (preferHotspot) 1 else 0
                name.startsWith("ap") || name.startsWith("swlan") || name.contains("tether") -> 1
                else -> 2
            }
            for (addr in iface.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress.orEmpty()
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.matches(Regex("^172\\.(1[6-9]|2\\d|3[01])\\..*"))) {
                        candidates.add(priority to host)
                    }
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
            ?: if (preferHotspot) "192.168.43.1" else ""
    }

    @Suppress("MissingPermission")
    fun startLocalHotspot(
        context: Context,
        onReady: (LocalHotspotInfo) -> Unit,
        onError: (String) -> Unit
    ) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: run {
                onError("Service Wi-Fi indisponible sur cet appareil")
                return
            }

        stopLocalHotspot()

        val status = getPermissionsStatus(context)
        if (!status.nearbyWifiGranted) {
            onError("Permission Appareils à proximité / Localisation requise pour activer le point d'accès")
            return
        }

        val handler = Handler(Looper.getMainLooper())
        runCatching {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation?) {
                        hotspotReservation = reservation
                        val ssid: String
                        val password: String
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val softAp = reservation?.softApConfiguration
                            ssid = softAp?.ssid.orEmpty()
                            password = softAp?.passphrase.orEmpty()
                        } else {
                            @Suppress("DEPRECATION")
                            val cfg = reservation?.wifiConfiguration
                            ssid = cfg?.SSID.orEmpty().trim('"')
                            password = cfg?.preSharedKey.orEmpty().trim('"')
                        }
                        // Laisser 500 ms au système pour monter l'interface AP et obtenir l'IP réelle
                        handler.postDelayed({
                            val ip = detectLocalIpv4(preferHotspot = true).ifBlank { "192.168.43.1" }
                            onReady(LocalHotspotInfo(ssid = ssid, password = password, ip = ip))
                        }, 500L)
                    }

                    override fun onStopped() {
                        hotspotReservation = null
                    }

                    override fun onFailed(reason: Int) {
                        hotspotReservation = null
                        val existingIp = detectLocalIpv4(preferHotspot = true)
                        if (existingIp.isNotBlank()) {
                            onReady(LocalHotspotInfo(ssid = "", password = "", ip = existingIp))
                        } else {
                            onError(
                                "Impossible de démarrer le point d'accès automatiquement (code $reason). Activez-le depuis les paramètres."
                            )
                        }
                    }
                },
                handler
            )
        }.onFailure { err ->
            onError(err.localizedMessage ?: "Échec du démarrage du point d'accès")
        }
    }

    fun stopLocalHotspot() {
        runCatching { hotspotReservation?.close() }
        hotspotReservation = null
    }

    fun connectToHotspot(
        context: Context,
        ssid: String,
        password: String,
        onConnected: (Network?) -> Unit,
        onError: (String) -> Unit
    ) {
        if (ssid.isBlank() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onConnected(null)
            return
        }
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: run {
                onConnected(null)
                return
            }

        releaseBoundNetwork(context)

        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(ssid)
        if (password.isNotBlank()) {
            specifierBuilder.setWpa2Passphrase(password)
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching { cm.bindProcessToNetwork(network) }
                onConnected(network)
            }

            override fun onUnavailable() {
                onError("Connexion au point d'accès « $ssid » refusée ou introuvable.")
            }
        }
        networkCallback = callback
        runCatching {
            cm.requestNetwork(request, callback, 20_000)
        }.onFailure { err ->
            onError(err.localizedMessage ?: "Impossible de rejoindre le point d'accès")
        }
    }

    fun releaseBoundNetwork(context: Context) {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.bindProcessToNetwork(null) }
        networkCallback?.let { cb ->
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
    }

    fun releaseAll(context: Context) {
        releaseBoundNetwork(context)
        stopLocalHotspot()
    }
}
