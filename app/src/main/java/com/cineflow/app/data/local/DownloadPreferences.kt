package com.cineflow.app.data.local

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

object DownloadPreferences {
    private const val PREFS_NAME = "cineflow_download_settings"
    private const val KEY_WIFI_ONLY = "pref_download_wifi_only"
    private const val KEY_SUPER_SPEED = "pref_download_super_speed"

    @Volatile
    private var cachedWifiOnly: Boolean? = null

    @Volatile
    private var cachedSuperSpeed: Boolean? = null

    /**
     * Mode Wi-Fi uniquement : restreint les téléchargements au réseau Wi-Fi / Ethernet non facturé.
     */
    fun isWifiOnly(context: Context): Boolean {
        cachedWifiOnly?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val value = prefs.getBoolean(KEY_WIFI_ONLY, false)
        cachedWifiOnly = value
        return value
    }

    fun setWifiOnly(context: Context, enabled: Boolean) {
        cachedWifiOnly = enabled
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_WIFI_ONLY, enabled).apply()
    }

    /**
     * Mode Super Vitesse :
     * - false (Mode normal) : vitesse réduite d'un facteur 1,8× (cycle actif 1 / 1,8).
     * - true (Mode Super Vitesse) : vitesse maximale débridée (identique à la vitesse d'origine).
     */
    fun isSuperSpeed(context: Context): Boolean {
        cachedSuperSpeed?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val value = prefs.getBoolean(KEY_SUPER_SPEED, false)
        cachedSuperSpeed = value
        return value
    }

    fun setSuperSpeed(context: Context, enabled: Boolean) {
        cachedSuperSpeed = enabled
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SUPER_SPEED, enabled).apply()
    }

    /**
     * Vérifie si le terminal est actuellement connecté à un réseau Wi-Fi, Ethernet ou non mesuré.
     */
    fun isWifiConnected(context: Context): Boolean {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }.getOrDefault(false)
    }

    /**
     * Indique si un téléchargement est autorisé compte tenu de la règle Wi-Fi uniquement et du réseau actuel.
     */
    fun isDownloadAllowed(context: Context): Boolean {
        if (!isWifiOnly(context)) return true
        return isWifiConnected(context)
    }
}
