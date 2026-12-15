package com.cineflow.app.ui.theme

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

data class AnimstreamThemePalette(
    val presetId: String,
    val bg: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val pillInactive: Color,
    val pillHover: Color,
    val accent: Color,
    val accentHover: Color,
    val gold: Color,
    val searchBg: Color,
    val searchBorder: Color,
    val textOnBg: Color,
    val textOnSurface: Color,
    val textOnAccent: Color,
    val textOnGold: Color
)

data class AppThemePreset(
    val id: String,
    val name: String,
    val description: String,
    val bgHex: String,
    val surfaceHex: String,
    val accentHex: String,
    val goldHex: String
)

object AppThemeManager {
    private const val PREFS_NAME = "animstream_theme_prefs"
    private const val KEY_PRESET_ID = "preset_id"
    private const val KEY_BG = "color_bg"
    private const val KEY_SURFACE = "color_surface"
    private const val KEY_ACCENT = "color_accent"
    private const val KEY_GOLD = "color_gold"

    const val DEFAULT_BG_HEX = "#585776"
    const val DEFAULT_SURFACE_HEX = "#3A2338"
    const val DEFAULT_ACCENT_HEX = "#5F222A"
    const val DEFAULT_GOLD_HEX = "#EAB84B"

    val presets: List<AppThemePreset> = listOf(
        AppThemePreset(
            id = "default-plum",
            name = "Prune & Or",
            description = "Thème officiel Animstream",
            bgHex = DEFAULT_BG_HEX,
            surfaceHex = DEFAULT_SURFACE_HEX,
            accentHex = DEFAULT_ACCENT_HEX,
            goldHex = DEFAULT_GOLD_HEX
        ),
        AppThemePreset(
            id = "midnight-cobalt",
            name = "Océan Cobalt",
            description = "Bleu nuit & ciel électrique",
            bgHex = "#131C31",
            surfaceHex = "#1D2944",
            accentHex = "#2563EB",
            goldHex = "#38BDF8"
        ),
        AppThemePreset(
            id = "emerald-night",
            name = "Nuit Émeraude",
            description = "Vert forêt & menthe dorée",
            bgHex = "#122623",
            surfaceHex = "#193530",
            accentHex = "#059669",
            goldHex = "#34D399"
        ),
        AppThemePreset(
            id = "crimson-noir",
            name = "Carmin Nocturne",
            description = "Bordeaux sombre & ambre vif",
            bgHex = "#23141A",
            surfaceHex = "#331A22",
            accentHex = "#BE123C",
            goldHex = "#FBBF24"
        ),
        AppThemePreset(
            id = "amethyst-dusk",
            name = "Améthyste",
            description = "Violet crépuscule & or doux",
            bgHex = "#201936",
            surfaceHex = "#2E224C",
            accentHex = "#7C3AED",
            goldHex = "#F59E0B"
        ),
        AppThemePreset(
            id = "oled-obsidian",
            name = "Noir OLED",
            description = "Contraste profond & or pur",
            bgHex = "#09090D",
            surfaceHex = "#16161D",
            accentHex = "#B45309",
            goldHex = "#FACC15"
        )
    )

    fun normalizeHex(raw: String?, fallback: String): String {
        val trimmed = raw?.trim()?.uppercase().orEmpty()
        val match6 = Regex("^#?([0-9A-F]{6})$").find(trimmed)
        if (match6 != null) return "#${match6.groupValues[1]}"
        val match3 = Regex("^#?([0-9A-F]{3})$").find(trimmed)
        if (match3 != null) {
            val g = match3.groupValues[1]
            return "#${g[0]}${g[0]}${g[1]}${g[1]}${g[2]}${g[2]}"
        }
        return fallback
    }

    fun parseColor(hex: String, fallback: Color): Color = runCatching {
        val clean = normalizeHex(hex, "").removePrefix("#")
        if (clean.length != 6) return@runCatching fallback
        Color(clean.toLong(16) or 0xFF000000L)
    }.getOrDefault(fallback)

    fun colorToHex(color: Color): String {
        val argb = color.toArgb()
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return "#%02X%02X%02X".format(r, g, b)
    }

    private fun mix(a: Color, b: Color, ratioB: Float): Color {
        val t = ratioB.coerceIn(0f, 1f)
        return Color(
            red = a.red + (b.red - a.red) * t,
            green = a.green + (b.green - a.green) * t,
            blue = a.blue + (b.blue - a.blue) * t,
            alpha = 1f
        )
    }

    private fun contrastText(bg: Color): Color {
        return if (bg.luminance() > 0.42f) Color(0xFF14111A) else Color.White
    }

    fun resolvePalette(
        bgHex: String,
        surfaceHex: String,
        accentHex: String,
        goldHex: String
    ): AnimstreamThemePalette {
        val nBg = normalizeHex(bgHex, DEFAULT_BG_HEX)
        val nSurface = normalizeHex(surfaceHex, DEFAULT_SURFACE_HEX)
        val nAccent = normalizeHex(accentHex, DEFAULT_ACCENT_HEX)
        val nGold = normalizeHex(goldHex, DEFAULT_GOLD_HEX)

        val matched = presets.firstOrNull {
            it.bgHex == nBg && it.surfaceHex == nSurface && it.accentHex == nAccent && it.goldHex == nGold
        }

        val bg = parseColor(nBg, Color(0xFF585776))
        val surface = parseColor(nSurface, Color(0xFF3A2338))
        val accent = parseColor(nAccent, Color(0xFF5F222A))
        val gold = parseColor(nGold, Color(0xFFEAB84B))

        if (matched?.id == "default-plum") {
            return AnimstreamThemePalette(
                presetId = "default-plum",
                bg = bg,
                surface = surface,
                surfaceMuted = Color(0xFF2B192A),
                pillInactive = Color(0xFF3D243A),
                pillHover = Color(0xFF4B2D47),
                accent = accent,
                accentHover = Color(0xFF7A2B36),
                gold = gold,
                searchBg = Color(0x8C6C6B8A),
                searchBorder = Color(0xFF362034),
                textOnBg = Color.White,
                textOnSurface = Color.White,
                textOnAccent = Color.White,
                textOnGold = Color(0xFF2B192A)
            )
        }

        val surfaceLight = surface.luminance() > 0.42f
        val bgLight = bg.luminance() > 0.42f

        return AnimstreamThemePalette(
            presetId = matched?.id ?: "custom",
            bg = bg,
            surface = surface,
            surfaceMuted = if (surfaceLight) mix(surface, Color.Black, 0.10f) else mix(surface, Color.Black, 0.25f),
            pillInactive = if (surfaceLight) mix(surface, Color.Black, 0.05f) else mix(surface, Color.White, 0.04f),
            pillHover = if (surfaceLight) mix(surface, Color.Black, 0.12f) else mix(surface, Color.White, 0.12f),
            accent = accent,
            accentHover = mix(accent, Color.White, 0.18f),
            gold = gold,
            searchBg = (if (bgLight) mix(bg, Color.Black, 0.08f) else mix(bg, Color.White, 0.12f)).copy(alpha = 0.6f),
            searchBorder = mix(surface, Color.Black, 0.10f),
            textOnBg = contrastText(bg),
            textOnSurface = contrastText(surface),
            textOnAccent = contrastText(accent),
            textOnGold = contrastText(gold)
        )
    }

    fun loadPalette(context: Context): AnimstreamThemePalette {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val bgHex = prefs.getString(KEY_BG, DEFAULT_BG_HEX) ?: DEFAULT_BG_HEX
        val surfaceHex = prefs.getString(KEY_SURFACE, DEFAULT_SURFACE_HEX) ?: DEFAULT_SURFACE_HEX
        val accentHex = prefs.getString(KEY_ACCENT, DEFAULT_ACCENT_HEX) ?: DEFAULT_ACCENT_HEX
        val goldHex = prefs.getString(KEY_GOLD, DEFAULT_GOLD_HEX) ?: DEFAULT_GOLD_HEX
        return resolvePalette(bgHex, surfaceHex, accentHex, goldHex)
    }

    fun savePalette(
        context: Context,
        bgHex: String,
        surfaceHex: String,
        accentHex: String,
        goldHex: String
    ): AnimstreamThemePalette {
        val resolved = resolvePalette(bgHex, surfaceHex, accentHex, goldHex)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRESET_ID, resolved.presetId)
            .putString(KEY_BG, normalizeHex(bgHex, DEFAULT_BG_HEX))
            .putString(KEY_SURFACE, normalizeHex(surfaceHex, DEFAULT_SURFACE_HEX))
            .putString(KEY_ACCENT, normalizeHex(accentHex, DEFAULT_ACCENT_HEX))
            .putString(KEY_GOLD, normalizeHex(goldHex, DEFAULT_GOLD_HEX))
            .apply()
        return resolved
    }

    fun resetPalette(context: Context): AnimstreamThemePalette {
        return savePalette(
            context = context,
            bgHex = DEFAULT_BG_HEX,
            surfaceHex = DEFAULT_SURFACE_HEX,
            accentHex = DEFAULT_ACCENT_HEX,
            goldHex = DEFAULT_GOLD_HEX
        )
    }
}

val LocalAnimstreamTheme = compositionLocalOf {
    AppThemeManager.resolvePalette(
        AppThemeManager.DEFAULT_BG_HEX,
        AppThemeManager.DEFAULT_SURFACE_HEX,
        AppThemeManager.DEFAULT_ACCENT_HEX,
        AppThemeManager.DEFAULT_GOLD_HEX
    )
}
