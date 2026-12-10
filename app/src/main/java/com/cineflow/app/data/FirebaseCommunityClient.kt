package com.cineflow.app.data

import android.content.Context
import com.cineflow.app.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Initialisation programmatique de Firebase Auth & Cloud Firestore
 * (ciblant l'instance Firestore nommée définie dans BuildConfig.FIREBASE_FIRESTORE_DB_ID).
 */
object FirebaseCommunityClient {

    @Volatile
    private var cachedApp: FirebaseApp? = null

    fun isConfigured(@Suppress("UNUSED_PARAMETER") context: Context? = null): Boolean =
        BuildConfig.FIREBASE_PROJECT_ID.isNotBlank() &&
            BuildConfig.FIREBASE_APP_ID.isNotBlank() &&
            BuildConfig.FIREBASE_API_KEY.isNotBlank()

    fun getApp(context: Context): FirebaseApp? {
        if (!isConfigured(context)) return null
        cachedApp?.let { return it }
        return synchronized(this) {
            cachedApp?.let { return it }
            val appCtx = context.applicationContext
            val existing = runCatching { FirebaseApp.getInstance() }.getOrNull()
                ?: FirebaseApp.getApps(appCtx).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            val app = existing ?: run {
                val builder = FirebaseOptions.Builder()
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                if (BuildConfig.FIREBASE_STORAGE_BUCKET.isNotBlank()) {
                    builder.setStorageBucket(BuildConfig.FIREBASE_STORAGE_BUCKET)
                }
                if (BuildConfig.FIREBASE_SENDER_ID.isNotBlank()) {
                    builder.setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                }
                FirebaseApp.initializeApp(appCtx, builder.build())
            }
            cachedApp = app
            app
        }
    }

    fun getFirestore(context: Context): FirebaseFirestore? {
        val app = getApp(context) ?: return null
        val dbId = BuildConfig.FIREBASE_FIRESTORE_DB_ID.trim()
        return if (dbId.isNotBlank()) {
            FirebaseFirestore.getInstance(app, dbId)
        } else {
            FirebaseFirestore.getInstance(app)
        }
    }

    fun getAuth(context: Context): FirebaseAuth? {
        val app = getApp(context) ?: return null
        return FirebaseAuth.getInstance(app)
    }
}
