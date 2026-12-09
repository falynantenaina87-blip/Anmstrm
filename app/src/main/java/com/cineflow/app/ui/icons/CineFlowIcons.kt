package com.cineflow.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Jeu d'icônes vectorielles légères remplaçant material-icons-extended (~28 Mo économisés dans l'APK).
 * Utilise uniquement des commandes simples et sûres pour éviter toute erreur de parsing sur ancien SDK.
 */
object CineFlowIcons {

    private fun buildIcon(name: String, pathData: String): ImageVector =
        runCatching {
            ImageVector.Builder(
                name = name,
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f
            ).addPath(
                pathData = addPathNodes(pathData),
                fill = SolidColor(Color.Black)
            ).build()
        }.getOrElse {
            ImageVector.Builder(
                name = name,
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f
            ).build()
        }

    val Download: ImageVector by lazy {
        buildIcon("Download", "M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z")
    }

    val DownloadDone: ImageVector by lazy {
        buildIcon("DownloadDone", "M5 18h14v2H5v-2zm4.6-2.7L5 10.7l2-1.9 2.6 2.6L17 4l2 2-9.4 9.3z")
    }

    val Movie: ImageVector by lazy {
        buildIcon(
            "Movie",
            "M18 4l2 4h-3l-2-4h-2l2 4h-3l-2-4H8l2 4H7L5 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4h-4z"
        )
    }

    val Pause: ImageVector by lazy {
        buildIcon("Pause", "M6 19h4V5H6v14zm8-14v14h4V5h-4z")
    }

    val Language: ImageVector by lazy {
        buildIcon(
            "Language",
            "M3 5h18v2H3V5zm0 6h18v2H3v-2zm0 6h12v2H3v-2z"
        )
    }

    val SkipNext: ImageVector by lazy {
        buildIcon("SkipNext", "M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z")
    }

    val Speed: ImageVector by lazy {
        buildIcon(
            "Speed",
            "M4 18l8.5-6L4 6v12zm9-12v12l8.5-6L13 6z"
        )
    }

    val Tune: ImageVector by lazy {
        buildIcon(
            "Tune",
            "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z"
        )
    }

    val PlaylistPlay: ImageVector by lazy {
        buildIcon(
            "PlaylistPlay",
            "M4 10h12v2H4v-2zm0-4h12v2H4V6zm0 8h8v2H4v-2zm10 0v6l5-3-5-3z"
        )
    }

    val OrientationLandscape: ImageVector by lazy {
        buildIcon(
            "OrientationLandscape",
            "M3 6h18v12H3V6zm2 2v8h14V8H5z"
        )
    }

    val OrientationPortrait: ImageVector by lazy {
        buildIcon(
            "OrientationPortrait",
            "M6 3h12v18H6V3zm2 2v14h8V5H8z"
        )
    }

    val VolumeUp: ImageVector by lazy {
        buildIcon(
            "VolumeUp",
            "M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z"
        )
    }

    val ContrastBrightness: ImageVector by lazy {
        buildIcon(
            "ContrastBrightness",
            "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18V4c4.41 0 8 3.59 8 8s-3.59 8-8 8z"
        )
    }
}
