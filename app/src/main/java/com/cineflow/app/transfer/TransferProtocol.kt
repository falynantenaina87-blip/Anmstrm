package com.cineflow.app.transfer

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.Locale

enum class TransferRole {
    SENDER,
    RECEIVER
}

enum class TransferConnectionMode {
    HOTSPOT,
    WIFI
}

@Serializable
data class TransferQrPayload(
    val v: Int = 1,
    val role: String, // "SENDER" | "RECEIVER"
    val mode: String, // "HOTSPOT" | "WIFI"
    val ip: String,
    val port: Int,
    val token: String,
    val ssid: String = "",
    val password: String = "",
    val deviceName: String = ""
)

@Serializable
data class TransferHandshake(
    val v: Int = 1,
    val role: String,
    val token: String
)

@Serializable
data class TransferFileItem(
    val episodeKey: String,
    val filmId: String,
    val title: String,
    val episodeTitle: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val language: String,
    val serverName: String,
    val posterUrl: String = "",
    val fileName: String,
    val fileSize: Long,
    val ext: String = "mp4"
)

@Serializable
data class TransferManifest(
    val token: String,
    val files: List<TransferFileItem>,
    val totalBytes: Long
)

data class TransferProgressState(
    val isActive: Boolean = false,
    val isCompleted: Boolean = false,
    val error: String? = null,
    val statusText: String = "",
    val currentFileIndex: Int = 0,
    val totalFiles: Int = 0,
    val currentFileName: String = "",
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val completedFilesCount: Int = 0
) {
    val progressPercent: Int
        get() = if (totalBytes > 0L) ((bytesTransferred * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}

object TransferProtocol {
    const val QR_PREFIX = "ASTF1|"
    const val DEFAULT_PORT = 45880
    // Flux séquentiel pur haute vitesse : gros tampons réseau/disque, aucune revérification par tranche pendant le transfert
    const val SOCKET_BUFFER_BYTES = 1024 * 1024 // 1 Mo
    const val STREAM_CHUNK_BYTES = 256 * 1024   // 256 Ko
    const val DISK_BUFFER_BYTES = 1024 * 1024   // 1 Mo
    const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
    const val PROGRESS_INTERVAL_MS = 160L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val safeNameRegex = Regex("[^a-zA-Z0-9._-]")
    private val ipv4Regex = Regex("^((25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.){3}(25[0-5]|2[0-4]\\d|[01]?\\d\\d?)$")
    private val secureRandom = SecureRandom()

    fun generateSessionToken(bytes: Int = 18): String {
        val buf = ByteArray(bytes)
        secureRandom.nextBytes(buf)
        return Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun sanitizeEpisodeKey(raw: String): String {
        return raw.trim().replace(safeNameRegex, "_").replace(Regex("\\.{2,}"), "__").take(120).ifBlank { "episode" }
    }

    fun sanitizeExtension(raw: String): String {
        val clean = raw.trim().lowercase(Locale.US).trimStart('.')
        return when (clean) {
            "mp4", "ts", "mkv", "webm", "m4v" -> clean
            else -> "mp4"
        }
    }

    fun buildSafeFileName(episodeKey: String, ext: String): String {
        return "${sanitizeEpisodeKey(episodeKey)}.${sanitizeExtension(ext)}"
    }

    fun isValidIpv4(ip: String): Boolean = ipv4Regex.matches(ip.trim())

    fun encodeQrPayload(payload: TransferQrPayload): String {
        val raw = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val b64 = Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "$QR_PREFIX$b64"
    }

    fun decodeQrPayload(raw: String): TransferQrPayload? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(QR_PREFIX)) return null
        val encoded = trimmed.removePrefix(QR_PREFIX)
        if (encoded.isBlank() || encoded.length > 4096) return null
        return runCatching {
            val decoded = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
            val parsed = json.decodeFromString<TransferQrPayload>(String(decoded, Charsets.UTF_8))
            val validRole = parsed.role == TransferRole.SENDER.name || parsed.role == TransferRole.RECEIVER.name
            val validMode = parsed.mode == TransferConnectionMode.HOTSPOT.name || parsed.mode == TransferConnectionMode.WIFI.name
            val validPort = parsed.port in 1024..65535
            val validToken = parsed.token.length in 16..128
            val validHost = parsed.ip.isNotBlank() && isValidIpv4(parsed.ip)
            if (validRole && validMode && validPort && validToken && validHost) parsed else null
        }.getOrNull()
    }

    fun encodeHandshake(handshake: TransferHandshake): String = json.encodeToString(handshake)
    fun decodeHandshake(line: String): TransferHandshake? =
        runCatching { json.decodeFromString<TransferHandshake>(line) }.getOrNull()

    fun encodeManifest(manifest: TransferManifest): String = json.encodeToString(manifest)
    fun decodeManifest(line: String): TransferManifest? =
        runCatching { json.decodeFromString<TransferManifest>(line) }.getOrNull()

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 o"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.FRANCE, "%.2f Go", bytes / gb)
            bytes >= mb -> String.format(Locale.FRANCE, "%.1f Mo", bytes / mb)
            bytes >= kb -> String.format(Locale.FRANCE, "%.0f Ko", bytes / kb)
            else -> "$bytes o"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "—"
        val mbps = bytesPerSec / (1024.0 * 1024.0)
        return if (mbps >= 1.0) {
            String.format(Locale.FRANCE, "%.1f Mo/s", mbps)
        } else {
            String.format(Locale.FRANCE, "%.0f Ko/s", bytesPerSec / 1024.0)
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds < 0L) return "—"
        if (seconds < 60L) return "${seconds}s"
        val min = seconds / 60L
        val sec = seconds % 60L
        return if (min < 60L) "${min}m ${sec.toString().padStart(2, '0')}s" else "${min / 60L}h ${(min % 60L).toString().padStart(2, '0')}m"
    }
}
