import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) {
        file.inputStream().use(::load)
    }
}

fun readRawConfig(key: String): String {
    val propVal = localProperties.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
    val envVal = System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }
    return propVal ?: envVal ?: ""
}

fun toBuildConfigLiteral(raw: String): String {
    val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

fun readConfigLiteral(key: String, fallback: String = ""): String {
    val raw = readRawConfig(key).ifBlank { fallback }
    return toBuildConfigLiteral(raw)
}

fun sha256AdminCodeLiteral(): String {
    val raw = readRawConfig("ADMIN_ACCESS_CODE")
    if (raw.isBlank()) return "\"\""
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("animstream_admin_v1:$raw".toByteArray(Charsets.UTF_8))
    val hex = digest.joinToString("") { "%02x".format(it) }
    return "\"$hex\""
}

@Suppress("UNCHECKED_CAST")
val firebaseAppletConfig: Map<String, Any?> = runCatching {
    val f = rootProject.file("firebase-applet-config.json")
    if (f.exists()) JsonSlurper().parse(f) as? Map<String, Any?> else null
}.getOrNull() ?: emptyMap()

@Suppress("UNCHECKED_CAST")
val googleServicesJson: Map<String, Any?> = runCatching {
    val f = file("google-services.json")
    if (f.exists()) JsonSlurper().parse(f) as? Map<String, Any?> else null
}.getOrNull() ?: emptyMap()

@Suppress("UNCHECKED_CAST")
val gsProjectInfo: Map<String, Any?> = (googleServicesJson["project_info"] as? Map<String, Any?>) ?: emptyMap()
@Suppress("UNCHECKED_CAST")
val gsClient: Map<String, Any?> = ((googleServicesJson["client"] as? List<*>)?.firstOrNull() as? Map<String, Any?>) ?: emptyMap()
@Suppress("UNCHECKED_CAST")
val gsClientInfo: Map<String, Any?> = (gsClient["client_info"] as? Map<String, Any?>) ?: emptyMap()
@Suppress("UNCHECKED_CAST")
val gsApiKey: String = (((gsClient["api_key"] as? List<*>)?.firstOrNull() as? Map<String, Any?>)?.get("current_key") as? String).orEmpty()
@Suppress("UNCHECKED_CAST")
val gsWebClientId: String = ((gsClient["oauth_client"] as? List<*>)
    ?.mapNotNull { it as? Map<String, Any?> }
    ?.firstOrNull { (it["client_type"] as? Number)?.toInt() == 3 }
    ?.get("client_id") as? String).orEmpty()

val fbProjectId = (gsProjectInfo["project_id"] as? String).orEmpty()
    .ifBlank { (firebaseAppletConfig["projectId"] as? String).orEmpty() }
val fbAppId = (gsClientInfo["mobilesdk_app_id"] as? String).orEmpty()
    .ifBlank { (firebaseAppletConfig["appId"] as? String).orEmpty() }
val fbApiKey = gsApiKey
    .ifBlank { (firebaseAppletConfig["apiKey"] as? String).orEmpty() }
val fbFirestoreDbId = (firebaseAppletConfig["firestoreDatabaseId"] as? String).orEmpty()
val fbStorageBucket = (gsProjectInfo["storage_bucket"] as? String).orEmpty()
    .ifBlank { (firebaseAppletConfig["storageBucket"] as? String).orEmpty() }
val fbSenderId = (gsProjectInfo["project_number"] as? String).orEmpty()
    .ifBlank { (firebaseAppletConfig["messagingSenderId"] as? String).orEmpty() }
val fbWebClientId = gsWebClientId
    .ifBlank { (firebaseAppletConfig["oAuthClientId"] as? String).orEmpty() }

fun readSigningValue(propKey: String, envKey: String): String? {
    return (keystoreProperties.getProperty(propKey) ?: System.getenv(envKey))?.takeIf { it.isNotBlank() }
}

android {
    namespace = "com.cineflow.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.anmstrm.player"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        versionName = "1.4.8"

        buildConfigField("String", "SUPABASE_URL", readConfigLiteral("SUPABASE_URL"))
        buildConfigField("String", "SUPABASE_ANON_KEY", readConfigLiteral("SUPABASE_ANON_KEY"))
        buildConfigField("String", "TMDB_API_KEY", readConfigLiteral("TMDB_API_KEY"))
        buildConfigField("String", "ADMIN_CODE_HASH", sha256AdminCodeLiteral())
        buildConfigField("String", "FIREBASE_PROJECT_ID", readConfigLiteral("FIREBASE_PROJECT_ID", fbProjectId))
        buildConfigField("String", "FIREBASE_APP_ID", readConfigLiteral("FIREBASE_APP_ID", fbAppId))
        buildConfigField("String", "FIREBASE_API_KEY", readConfigLiteral("FIREBASE_API_KEY", fbApiKey))
        buildConfigField("String", "FIREBASE_FIRESTORE_DB_ID", readConfigLiteral("FIREBASE_FIRESTORE_DB_ID", fbFirestoreDbId))
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", readConfigLiteral("FIREBASE_STORAGE_BUCKET", fbStorageBucket))
        buildConfigField("String", "FIREBASE_SENDER_ID", readConfigLiteral("FIREBASE_SENDER_ID", fbSenderId))
        buildConfigField("String", "FIREBASE_WEB_CLIENT_ID", readConfigLiteral("FIREBASE_WEB_CLIENT_ID", fbWebClientId))

        resourceConfigurations += listOf("fr", "en")
    }

    val releaseStorePath = readSigningValue("storeFile", "ANDROID_KEYSTORE_PATH")
    val releaseStorePassword = readSigningValue("storePassword", "ANDROID_KEYSTORE_PASSWORD")
    val releaseKeyAlias = readSigningValue("keyAlias", "ANDROID_KEY_ALIAS")
    val releaseKeyPassword = readSigningValue("keyPassword", "ANDROID_KEY_PASSWORD")

    if (releaseStorePath != null && releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null) {
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(releaseStorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/INDEX.LIST",
                "DebugProbesKt.bin"
            )
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.kt)
    implementation(libs.supabase.postgrest)
    implementation(libs.ktor.client.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.auth)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.database)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
}
