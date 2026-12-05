package com.cineflow.app.data

import com.cineflow.app.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest

object SupabaseManager {
    val supabaseUrl: String
        get() = BuildConfig.SUPABASE_URL.trim().trimEnd('/')

    val supabaseAnonKey: String
        get() = BuildConfig.SUPABASE_ANON_KEY.trim()

    val tmdbApiKey: String
        get() = BuildConfig.TMDB_API_KEY.trim()

    val isConfigured: Boolean
        get() = supabaseUrl.isNotBlank() && supabaseAnonKey.isNotBlank()

    val client: SupabaseClient by lazy {
        require(isConfigured) {
            "SUPABASE_URL et SUPABASE_ANON_KEY doivent être définis dans local.properties ou les variables d'environnement."
        }
        createSupabaseClient(
            supabaseUrl = supabaseUrl,
            supabaseKey = supabaseAnonKey
        ) {
            install(Postgrest)
        }
    }
}
