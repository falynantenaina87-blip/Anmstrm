package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.ui.components.SocialVideoUrlHelper
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AboutContactConfig(
    val appTitle: String = "Animstream",
    val aboutDescription: String = "Animstream est une application dédiée au streaming et au téléchargement hors-ligne d'animés en VOSTFR et VF, pensée pour offrir une lecture fluide, rapide et sans publicité.",
    val developerNote: String = "Développée avec passion pour la communauté animé.",
    val contactEmail: String = "",
    val contactLabel: String = "Nous contacter",
    val contactUrl: String = "",
    val availabilityNote: String = "Réponse généralement sous 24 à 48 heures.",
    val updatedAt: Long = 0L
)

private suspend fun <T> Task<T>.awaitAboutResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
}

object AboutContactRepository {
    private const val COLLECTION_APP_CONFIG = "app_config"
    private const val DOC_ABOUT_CONTACT = "about_contact"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L
    private val emailRegex = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    @Volatile
    private var cachedConfig: AboutContactConfig? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    private fun cleanText(raw: String, maxLen: Int): String =
        raw.replace("\r", "").trim().take(maxLen)

    private fun cleanSingleLine(raw: String, maxLen: Int): String =
        raw.replace("\r", "").replace("\n", " ").trim().take(maxLen)

    private fun cleanSafeHttpsUrl(raw: String): String {
        val cleaned = raw.replace("\r", "").replace("\n", "").trim().take(500)
        return if (cleaned.isNotBlank() && SocialVideoUrlHelper.isSafeExternalHttpsUrl(cleaned)) cleaned else ""
    }

    fun isValidEmailOrBlank(raw: String): Boolean {
        val cleaned = cleanSingleLine(raw, 120)
        return cleaned.isBlank() || emailRegex.matches(cleaned)
    }

    suspend fun fetchConfig(
        context: Context,
        forceRefresh: Boolean = false
    ): AboutContactConfig = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cachedConfig
        if (!forceRefresh && cached != null && (now - cachedAtMs) in 0L until CACHE_TTL_MS) {
            return@withContext cached
        }
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: return@withContext cached ?: AboutContactConfig()
        runCatching {
            val doc = db.collection(COLLECTION_APP_CONFIG)
                .document(DOC_ABOUT_CONTACT)
                .get()
                .awaitAboutResult()
            val cfg = if (!doc.exists()) {
                AboutContactConfig()
            } else {
                val defaults = AboutContactConfig()
                val rawEmail = cleanSingleLine(doc.getString("contactEmail").orEmpty(), 120)
                AboutContactConfig(
                    appTitle = cleanSingleLine(doc.getString("appTitle").orEmpty(), 80).ifBlank { defaults.appTitle },
                    aboutDescription = cleanText(doc.getString("aboutDescription").orEmpty(), 1200).ifBlank { defaults.aboutDescription },
                    developerNote = cleanText(doc.getString("developerNote").orEmpty(), 300),
                    contactEmail = if (emailRegex.matches(rawEmail)) rawEmail else "",
                    contactLabel = cleanSingleLine(doc.getString("contactLabel").orEmpty(), 60).ifBlank { defaults.contactLabel },
                    contactUrl = cleanSafeHttpsUrl(doc.getString("contactUrl").orEmpty()),
                    availabilityNote = cleanSingleLine(doc.getString("availabilityNote").orEmpty(), 120),
                    updatedAt = doc.getTimestamp("updatedAt")?.toDate()?.time ?: 0L
                )
            }
            cachedConfig = cfg
            cachedAtMs = System.currentTimeMillis()
            cfg
        }.getOrElse { cached ?: AboutContactConfig() }
    }

    suspend fun saveConfigAsAdmin(
        context: Context,
        config: AboutContactConfig
    ): AboutContactConfig = withContext(Dispatchers.IO) {
        val db = FirebaseCommunityClient.getFirestore(context)
            ?: throw IllegalStateException("Firebase n'est pas configuré.")

        val safeTitle = cleanSingleLine(config.appTitle, 80).ifBlank { "Animstream" }
        val safeDescription = cleanText(config.aboutDescription, 1200)
        val safeDevNote = cleanText(config.developerNote, 300)
        val safeEmail = cleanSingleLine(config.contactEmail, 120)
        if (safeEmail.isNotBlank() && !emailRegex.matches(safeEmail)) {
            throw IllegalArgumentException("Adresse e-mail de contact invalide.")
        }
        val safeLabel = cleanSingleLine(config.contactLabel, 60).ifBlank { "Nous contacter" }
        val rawUrl = config.contactUrl.replace("\r", "").replace("\n", "").trim().take(500)
        if (rawUrl.isNotBlank() && !SocialVideoUrlHelper.isSafeExternalHttpsUrl(rawUrl)) {
            throw IllegalArgumentException("Le lien de contact doit être une URL HTTPS publique valide.")
        }
        val safeAvailability = cleanSingleLine(config.availabilityNote, 120)

        val payload = hashMapOf<String, Any>(
            "appTitle" to safeTitle,
            "aboutDescription" to safeDescription,
            "developerNote" to safeDevNote,
            "contactEmail" to safeEmail,
            "contactLabel" to safeLabel,
            "contactUrl" to rawUrl,
            "availabilityNote" to safeAvailability,
            "updatedAt" to FieldValue.serverTimestamp()
        )

        db.collection(COLLECTION_APP_CONFIG)
            .document(DOC_ABOUT_CONTACT)
            .set(payload)
            .awaitAboutResult()

        val saved = AboutContactConfig(
            appTitle = safeTitle,
            aboutDescription = safeDescription,
            developerNote = safeDevNote,
            contactEmail = safeEmail,
            contactLabel = safeLabel,
            contactUrl = rawUrl,
            availabilityNote = safeAvailability,
            updatedAt = System.currentTimeMillis()
        )
        cachedConfig = saved
        cachedAtMs = System.currentTimeMillis()
        saved
    }
}
