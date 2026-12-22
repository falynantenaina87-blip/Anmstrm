package com.cineflow.app.transfer

import android.content.Context
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import com.cineflow.app.data.local.AppDatabase
import com.cineflow.app.data.local.DownloadStatus
import com.cineflow.app.data.local.DownloadedEpisodeEntity
import com.cineflow.app.worker.CineFlowDownloadService
import com.cineflow.app.worker.DirectDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

data class PreparedTransferFile(
    val entity: DownloadedEpisodeEntity,
    val file: File,
    val item: TransferFileItem
)

class TransferEngine(private val context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var activeServerSocket: ServerSocket? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        runCatching { activeSocket?.close() }
        runCatching { activeServerSocket?.close() }
        activeSocket = null
        activeServerSocket = null
    }

    fun prepareOutgoingFiles(entities: List<DownloadedEpisodeEntity>): List<PreparedTransferFile> {
        val dir = DirectDownloader.downloadsDir(appContext)
        val dirCanonical = runCatching { dir.canonicalPath }.getOrNull()
        val prepared = mutableListOf<PreparedTransferFile>()
        for (entity in entities) {
            if (entity.status != DownloadStatus.COMPLETED.name) continue
            val directFile = DirectDownloader.getCompletedFileIfExists(appContext, entity.id)
                ?: entity.localFilePath.takeIf { it.isNotBlank() }?.let { path ->
                    val f = File(path)
                    if (f.exists() && f.length() > 0L) f else null
                }
            if (directFile == null || !directFile.exists() || directFile.length() <= 0L) continue
            // Sécurité : n'autoriser que les fichiers situés dans le dossier de l'application
            if (dirCanonical != null) {
                val canonical = runCatching { directFile.canonicalPath }.getOrNull() ?: continue
                if (!canonical.startsWith(appContext.filesDir.canonicalPath + File.separator)) continue
            }
            val ext = TransferProtocol.sanitizeExtension(directFile.extension.ifBlank { "mp4" })
            val fileName = TransferProtocol.buildSafeFileName(entity.id, ext)
            prepared.add(
                PreparedTransferFile(
                    entity = entity,
                    file = directFile,
                    item = TransferFileItem(
                        episodeKey = entity.id,
                        filmId = entity.filmId,
                        title = entity.title,
                        episodeTitle = entity.episodeTitle,
                        seasonNumber = entity.seasonNumber,
                        episodeNumber = entity.episodeNumber,
                        language = entity.language,
                        serverName = entity.serverName,
                        posterUrl = entity.posterUrl,
                        fileName = fileName,
                        fileSize = directFile.length(),
                        ext = ext
                    )
                )
            )
        }
        return prepared
    }

    private fun acquireHighPerfLocks(): Pair<PowerManager.WakeLock?, WifiManager.WifiLock?> {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wake = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Animstream::FastTransfer")?.apply {
                setReferenceCounted(false)
                acquire(30 * 60 * 1000L)
            }
        }.getOrNull()
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        val wifi = runCatching {
            wm?.createWifiLock(wifiMode, "Animstream::FastTransferWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
        return wake to wifi
    }

    private fun releaseLocks(wake: PowerManager.WakeLock?, wifi: WifiManager.WifiLock?) {
        runCatching { if (wake?.isHeld == true) wake.release() }
        runCatching { if (wifi?.isHeld == true) wifi.release() }
    }

    private fun openServerSocket(): ServerSocket {
        val server = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = TransferProtocol.SOCKET_BUFFER_BYTES
                bind(InetSocketAddress(TransferProtocol.DEFAULT_PORT))
            }
        }.getOrElse {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = TransferProtocol.SOCKET_BUFFER_BYTES
                bind(InetSocketAddress(0))
            }
        }
        activeServerSocket = server
        return server
    }

    private fun configureSocket(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            socket.sendBufferSize = TransferProtocol.SOCKET_BUFFER_BYTES
            socket.receiveBufferSize = TransferProtocol.SOCKET_BUFFER_BYTES
            socket.soTimeout = 45_000
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(
            a.toByteArray(Charsets.UTF_8),
            b.toByteArray(Charsets.UTF_8)
        )
    }

    private fun writeUtfLine(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readUtfLine(input: DataInputStream, maxBytes: Int = TransferProtocol.MAX_MANIFEST_BYTES): String {
        val len = input.readInt()
        if (len <= 0 || len > maxBytes) {
            throw IOException("Trame de protocole invalide ($len octets)")
        }
        val buf = ByteArray(len)
        input.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }

    /**
     * Mode serveur (celui qui crée le Point d'accès et affiche le QR code).
     * Supporte à la fois SENDER (envoie dès que le récepteur scanne) et RECEIVER (reçoit dès que l'émetteur scanne).
     */
    suspend fun runAsServer(
        role: TransferRole,
        token: String,
        filesToSend: List<PreparedTransferFile>,
        onPortBound: (Int) -> Unit,
        onProgress: (TransferProgressState) -> Unit
    ) = withContext(Dispatchers.IO) {
        cancelled = false
        val (wake, wifi) = acquireHighPerfLocks()
        var server: ServerSocket? = null
        var client: Socket? = null
        try {
            server = openServerSocket()
            onPortBound(server.localPort)
            onProgress(
                TransferProgressState(
                    isActive = true,
                    statusText = if (role == TransferRole.SENDER) {
                        "En attente du scan du récepteur…"
                    } else {
                        "En attente du scan de l'émetteur…"
                    },
                    totalFiles = filesToSend.size,
                    totalBytes = filesToSend.sumOf { it.item.fileSize }
                )
            )
            client = server.accept()
            activeSocket = client
            configureSocket(client)

            val input = DataInputStream(BufferedInputStream(client.getInputStream(), TransferProtocol.SOCKET_BUFFER_BYTES))
            val output = DataOutputStream(BufferedOutputStream(client.getOutputStream(), TransferProtocol.SOCKET_BUFFER_BYTES))

            val hsLine = readUtfLine(input, 8_192)
            val hs = TransferProtocol.decodeHandshake(hsLine)
                ?: throw IOException("Poignée de main invalide")
            if (!constantTimeEquals(hs.token, token)) {
                throw SecurityException("Jeton de session invalide")
            }

            if (role == TransferRole.SENDER) {
                streamSendFiles(filesToSend, token, input, output, onProgress)
            } else {
                streamReceiveFiles(token, input, output, onProgress)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            if (!cancelled) {
                onProgress(
                    TransferProgressState(
                        isActive = false,
                        error = err.localizedMessage ?: "Erreur lors du transfert"
                    )
                )
            }
        } finally {
            runCatching { client?.close() }
            runCatching { server?.close() }
            activeSocket = null
            activeServerSocket = null
            releaseLocks(wake, wifi)
        }
    }

    /**
     * Mode client (celui qui choisit Wi-Fi et scanne le QR code).
     * Supporte les deux sens : si le pair est SENDER, on reçoit ; si le pair est RECEIVER, on envoie.
     */
    suspend fun runAsClient(
        localRole: TransferRole,
        target: TransferQrPayload,
        network: Network?,
        filesToSend: List<PreparedTransferFile>,
        onProgress: (TransferProgressState) -> Unit
    ) = withContext(Dispatchers.IO) {
        cancelled = false
        val (wake, wifi) = acquireHighPerfLocks()
        var socket: Socket? = null
        try {
            onProgress(
                TransferProgressState(
                    isActive = true,
                    statusText = "Connexion rapide à ${target.ip}…"
                )
            )
            socket = (network?.socketFactory?.createSocket() ?: Socket())
            activeSocket = socket
            configureSocket(socket)
            socket.connect(InetSocketAddress(target.ip, target.port), 12_000)

            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), TransferProtocol.SOCKET_BUFFER_BYTES))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), TransferProtocol.SOCKET_BUFFER_BYTES))

            val hs = TransferHandshake(role = localRole.name, token = target.token)
            writeUtfLine(output, TransferProtocol.encodeHandshake(hs))
            output.flush()

            // Déterminer le sens effectif selon le rôle du serveur scanné
            val peerIsSender = target.role == TransferRole.SENDER.name
            if (peerIsSender) {
                streamReceiveFiles(target.token, input, output, onProgress)
            } else {
                streamSendFiles(filesToSend, target.token, input, output, onProgress)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            if (!cancelled) {
                onProgress(
                    TransferProgressState(
                        isActive = false,
                        error = err.localizedMessage ?: "Connexion au pair impossible"
                    )
                )
            }
        } finally {
            runCatching { socket?.close() }
            activeSocket = null
            releaseLocks(wake, wifi)
        }
    }

    /**
     * Envoi séquentiel pur à vitesse maximale : aucune revérification par tranche pendant le flux.
     */
    private fun streamSendFiles(
        files: List<PreparedTransferFile>,
        token: String,
        input: DataInputStream,
        output: DataOutputStream,
        onProgress: (TransferProgressState) -> Unit
    ) {
        if (files.isEmpty()) {
            onProgress(
                TransferProgressState(
                    isActive = false,
                    error = "Aucun épisode terminé à envoyer."
                )
            )
            return
        }
        val totalBytes = files.sumOf { it.item.fileSize }
        val manifest = TransferManifest(
            token = token,
            files = files.map { it.item },
            totalBytes = totalBytes
        )
        writeUtfLine(output, TransferProtocol.encodeManifest(manifest))
        output.flush()

        val buffer = ByteArray(TransferProtocol.STREAM_CHUNK_BYTES)
        var globalTransferred = 0L
        var speedWindowStart = System.currentTimeMillis()
        var speedWindowBytes = 0L
        var currentSpeed = 0L
        var lastUiUpdate = 0L

        files.forEachIndexed { idx, prepared ->
            if (cancelled) throw CancellationException("Transfert annulé")
            val fileSize = prepared.file.length()
            val resumeOffset = input.readLong().coerceIn(0L, fileSize)
            globalTransferred += resumeOffset

            onProgress(
                TransferProgressState(
                    isActive = true,
                    statusText = "Envoi : ${prepared.item.title} S${prepared.item.seasonNumber}E${prepared.item.episodeNumber}",
                    currentFileIndex = idx + 1,
                    totalFiles = files.size,
                    currentFileName = "${prepared.item.title} · S${prepared.item.seasonNumber}E${prepared.item.episodeNumber}",
                    bytesTransferred = globalTransferred,
                    totalBytes = totalBytes,
                    speedBytesPerSec = currentSpeed,
                    completedFilesCount = idx
                )
            )

            FileInputStream(prepared.file).use { fis ->
                if (resumeOffset > 0L) {
                    fis.channel.position(resumeOffset)
                }
                while (true) {
                    if (cancelled) throw CancellationException("Transfert annulé")
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    globalTransferred += read
                    speedWindowBytes += read

                    val now = System.currentTimeMillis()
                    if (now - speedWindowStart >= 600L) {
                        val elapsed = (now - speedWindowStart).coerceAtLeast(1L)
                        currentSpeed = (speedWindowBytes * 1000L) / elapsed
                        speedWindowStart = now
                        speedWindowBytes = 0L
                    }
                    if (now - lastUiUpdate >= TransferProtocol.PROGRESS_INTERVAL_MS) {
                        lastUiUpdate = now
                        val remaining = (totalBytes - globalTransferred).coerceAtLeast(0L)
                        val eta = if (currentSpeed > 0L) remaining / currentSpeed else -1L
                        onProgress(
                            TransferProgressState(
                                isActive = true,
                                statusText = "Envoi en cours…",
                                currentFileIndex = idx + 1,
                                totalFiles = files.size,
                                currentFileName = "${prepared.item.title} · S${prepared.item.seasonNumber}E${prepared.item.episodeNumber}",
                                bytesTransferred = globalTransferred,
                                totalBytes = totalBytes,
                                speedBytesPerSec = currentSpeed,
                                etaSeconds = eta,
                                completedFilesCount = idx
                            )
                        )
                    }
                }
                output.flush()
            }

            // Un seul accusé de réception par fichier à la fin (zéro contrôle par tranche !)
            val ack = readUtfLine(input, 1_024)
            if (ack != "OK") {
                throw IOException("Le récepteur a signalé une erreur : $ack")
            }
        }

        onProgress(
            TransferProgressState(
                isActive = false,
                isCompleted = true,
                statusText = "${files.size} épisode(s) envoyé(s) avec succès !",
                currentFileIndex = files.size,
                totalFiles = files.size,
                bytesTransferred = totalBytes,
                totalBytes = totalBytes,
                speedBytesPerSec = currentSpeed,
                etaSeconds = 0L,
                completedFilesCount = files.size
            )
        )
    }

    /**
     * Réception séquentielle pure à vitesse maximale :
     * écrit directement dans un fichier .part (tampon 1 Mo), puis effectue
     * UNE seule vérification finale de la taille avant de renommer et d'ajouter à Room.
     */
    private suspend fun streamReceiveFiles(
        expectedToken: String,
        input: DataInputStream,
        output: DataOutputStream,
        onProgress: (TransferProgressState) -> Unit
    ) {
        val manifestLine = readUtfLine(input)
        val manifest = TransferProtocol.decodeManifest(manifestLine)
            ?: throw IOException("Liste de fichiers invalide")
        if (!constantTimeEquals(manifest.token, expectedToken)) {
            throw SecurityException("Jeton de manifeste invalide")
        }

        val dir = DirectDownloader.downloadsDir(appContext)
        val dirCanonical = dir.canonicalPath
        val dao = AppDatabase.getDatabase(appContext).downloadDao()
        val totalBytes = manifest.files.sumOf { it.fileSize.coerceAtLeast(0L) }
        val buffer = ByteArray(TransferProtocol.STREAM_CHUNK_BYTES)

        var globalReceived = 0L
        var speedWindowStart = System.currentTimeMillis()
        var speedWindowBytes = 0L
        var currentSpeed = 0L
        var lastUiUpdate = 0L

        manifest.files.forEachIndexed { idx, fileItem ->
            if (cancelled) throw CancellationException("Transfert annulé")
            val expectedSize = fileItem.fileSize
            if (expectedSize <= 0L) {
                throw IOException("Taille invalide pour ${fileItem.title}")
            }

            val ext = TransferProtocol.sanitizeExtension(fileItem.ext)
            val safeFileName = TransferProtocol.buildSafeFileName(fileItem.episodeKey, ext)
            val finalFile = File(dir, safeFileName)
            val partFile = File(dir, "$safeFileName.xfer.part")
            if (!finalFile.canonicalPath.startsWith(dirCanonical + File.separator)) {
                throw SecurityException("Chemin de destination interdit")
            }

            // Reprise unique si le transfert précédent a été coupé en cours de route (sinon 0)
            val existingPartLen = if (partFile.exists() && partFile.length() in 1L until expectedSize) {
                partFile.length()
            } else {
                if (partFile.exists()) partFile.delete()
                0L
            }

            output.writeLong(existingPartLen)
            output.flush()
            globalReceived += existingPartLen

            var fileReceived = existingPartLen
            onProgress(
                TransferProgressState(
                    isActive = true,
                    statusText = "Réception : ${fileItem.title} S${fileItem.seasonNumber}E${fileItem.episodeNumber}",
                    currentFileIndex = idx + 1,
                    totalFiles = manifest.files.size,
                    currentFileName = "${fileItem.title} · S${fileItem.seasonNumber}E${fileItem.episodeNumber}",
                    bytesTransferred = globalReceived,
                    totalBytes = totalBytes,
                    speedBytesPerSec = currentSpeed,
                    completedFilesCount = idx
                )
            )

            FileOutputStream(partFile, existingPartLen > 0L).use { fos ->
                BufferedOutputStream(fos, TransferProtocol.DISK_BUFFER_BYTES).use { bos ->
                    while (fileReceived < expectedSize) {
                        if (cancelled) throw CancellationException("Transfert annulé")
                        val remaining = (expectedSize - fileReceived).coerceAtMost(buffer.size.toLong()).toInt()
                        val read = input.read(buffer, 0, remaining)
                        if (read <= 0) {
                            throw IOException("Flux interrompu prématurément (${fileReceived}/${expectedSize} o)")
                        }
                        bos.write(buffer, 0, read)
                        fileReceived += read
                        globalReceived += read
                        speedWindowBytes += read

                        val now = System.currentTimeMillis()
                        if (now - speedWindowStart >= 600L) {
                            val elapsed = (now - speedWindowStart).coerceAtLeast(1L)
                            currentSpeed = (speedWindowBytes * 1000L) / elapsed
                            speedWindowStart = now
                            speedWindowBytes = 0L
                        }
                        if (now - lastUiUpdate >= TransferProtocol.PROGRESS_INTERVAL_MS) {
                            lastUiUpdate = now
                            val remGlobal = (totalBytes - globalReceived).coerceAtLeast(0L)
                            val eta = if (currentSpeed > 0L) remGlobal / currentSpeed else -1L
                            onProgress(
                                TransferProgressState(
                                    isActive = true,
                                    statusText = "Réception en cours…",
                                    currentFileIndex = idx + 1,
                                    totalFiles = manifest.files.size,
                                    currentFileName = "${fileItem.title} · S${fileItem.seasonNumber}E${fileItem.episodeNumber}",
                                    bytesTransferred = globalReceived,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = currentSpeed,
                                    etaSeconds = eta,
                                    completedFilesCount = idx
                                )
                            )
                        }
                    }
                    bos.flush()
                }
            }

            // Une seule vérification finale d'intégrité après écriture complète
            if (partFile.length() != expectedSize) {
                writeUtfLine(output, "ERR:SIZE_MISMATCH")
                output.flush()
                throw IOException("Taille finale incohérente pour ${fileItem.title}")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            // Marqueur .complete compatible avec DirectDownloader pour lecture hors-ligne instantanée
            val marker = DirectDownloader.getCompleteMarker(appContext, fileItem.episodeKey)
            marker.writeText("file=${finalFile.name}\ntotal=$expectedSize")

            val entity = DownloadedEpisodeEntity(
                id = fileItem.episodeKey,
                filmId = fileItem.filmId,
                title = fileItem.title,
                episodeTitle = fileItem.episodeTitle,
                seasonNumber = fileItem.seasonNumber,
                episodeNumber = fileItem.episodeNumber,
                language = fileItem.language,
                serverName = fileItem.serverName.ifBlank { "Transfert local" },
                posterUrl = fileItem.posterUrl,
                iframeUrl = "",
                localFilePath = finalFile.absolutePath,
                fileSize = CineFlowDownloadService.formatFileSize(expectedSize),
                progress = 100,
                status = DownloadStatus.COMPLETED.name,
                downloadDate = System.currentTimeMillis()
            )
            dao.insertDownload(entity)

            writeUtfLine(output, "OK")
            output.flush()
        }

        onProgress(
            TransferProgressState(
                isActive = false,
                isCompleted = true,
                statusText = "${manifest.files.size} épisode(s) reçu(s) et prêt(s) hors-ligne !",
                currentFileIndex = manifest.files.size,
                totalFiles = manifest.files.size,
                bytesTransferred = totalBytes,
                totalBytes = totalBytes,
                speedBytesPerSec = currentSpeed,
                etaSeconds = 0L,
                completedFilesCount = manifest.files.size
            )
        )
    }
}
