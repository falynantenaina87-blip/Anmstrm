package com.cineflow.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.AnimstreamThemePalette
import com.cineflow.app.ui.theme.AppThemeManager
import kotlin.math.roundToInt

private enum class ThemeColorSlot(val label: String, val hint: String) {
    BG("Fond principal", "Arrière-plan de toute l'application"),
    SURFACE("Surfaces & barres", "En-tête, cartes, fenêtres et barre basse"),
    ACCENT("Couleur d'accent", "Boutons principaux, onglet actif, lecture"),
    GOLD("Icônes & titres", "Logo ANIMESTREAM, icônes et repères")
}

private val QUICK_SWATCHES = listOf(
    "#585776", "#3A2338", "#5F222A", "#EAB84B",
    "#131C31", "#1D2944", "#2563EB", "#38BDF8",
    "#122623", "#193530", "#059669", "#34D399",
    "#201936", "#7C3AED", "#BE123C", "#09090D"
)

@Composable
fun ThemeCustomizerDialog(
    currentPalette: AnimstreamThemePalette,
    onPaletteChanged: (AnimstreamThemePalette) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    var bgHex by remember(currentPalette.bg) { mutableStateOf(AppThemeManager.colorToHex(currentPalette.bg)) }
    var surfaceHex by remember(currentPalette.surface) { mutableStateOf(AppThemeManager.colorToHex(currentPalette.surface)) }
    var accentHex by remember(currentPalette.accent) { mutableStateOf(AppThemeManager.colorToHex(currentPalette.accent)) }
    var goldHex by remember(currentPalette.gold) { mutableStateOf(AppThemeManager.colorToHex(currentPalette.gold)) }

    var editingSlot by remember { mutableStateOf<ThemeColorSlot?>(ThemeColorSlot.ACCENT) }
    var hexDraft by remember(editingSlot, bgHex, surfaceHex, accentHex, goldHex) {
        mutableStateOf(
            when (editingSlot) {
                ThemeColorSlot.BG -> bgHex
                ThemeColorSlot.SURFACE -> surfaceHex
                ThemeColorSlot.ACCENT -> accentHex
                ThemeColorSlot.GOLD -> goldHex
                null -> ""
            }
        )
    }

    fun applyAndSave(nextBg: String, nextSurface: String, nextAccent: String, nextGold: String) {
        bgHex = nextBg
        surfaceHex = nextSurface
        accentHex = nextAccent
        goldHex = nextGold
        val updated = AppThemeManager.savePalette(
            context = context,
            bgHex = nextBg,
            surfaceHex = nextSurface,
            accentHex = nextAccent,
            goldHex = nextGold
        )
        onPaletteChanged(updated)
    }

    fun updateSlot(slot: ThemeColorSlot, hex: String) {
        val clean = AppThemeManager.normalizeHex(hex, "#FFFFFF")
        when (slot) {
            ThemeColorSlot.BG -> applyAndSave(clean, surfaceHex, accentHex, goldHex)
            ThemeColorSlot.SURFACE -> applyAndSave(bgHex, clean, accentHex, goldHex)
            ThemeColorSlot.ACCENT -> applyAndSave(bgHex, surfaceHex, clean, goldHex)
            ThemeColorSlot.GOLD -> applyAndSave(bgHex, surfaceHex, accentHex, clean)
        }
    }

    val preview = remember(bgHex, surfaceHex, accentHex, goldHex) {
        AppThemeManager.resolvePalette(bgHex, surfaceHex, accentHex, goldHex)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = preview.surface,
            shape = RoundedCornerShape(26.dp),
            border = BorderStroke(1.dp, Color(0x28FFFFFF)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Header
                Surface(
                    color = preview.surfaceMuted,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(preview.accent),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.Palette,
                                    contentDescription = null,
                                    tint = preview.gold,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Personnaliser les couleurs",
                                    color = preview.textOnSurface,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Adaptez l'apparence en direct",
                                    color = preview.textOnSurface.copy(alpha = 0.72f),
                                    fontSize = 11.sp
                                )
                            }
                        }

                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Fermer",
                                tint = preview.textOnSurface.copy(alpha = 0.8f)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Aperçu en direct
                    Surface(
                        color = preview.bg,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0x28FFFFFF)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                color = preview.surface,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "ANIMESTREAM",
                                        color = preview.gold,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                        fontStyle = FontStyle.Italic
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(preview.gold)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = preview.accent,
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "Découvrir",
                                        color = preview.textOnAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                                Surface(
                                    color = preview.pillInactive,
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "Populaire",
                                        color = preview.textOnSurface.copy(alpha = 0.85f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Surface(
                                    color = preview.accent,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = "Regarder",
                                        color = preview.textOnAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Thèmes prédéfinis (grille 2 colonnes)
                    Text(
                        text = "THÈMES PRÉDÉFINIS",
                        color = preview.textOnSurface.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemeManager.presets.chunked(2).forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowPresets.forEach { preset ->
                                    val isSelected = preview.presetId == preset.id
                                    val cBg = AppThemeManager.parseColor(preset.bgHex, Color.Gray)
                                    val cSurface = AppThemeManager.parseColor(preset.surfaceHex, Color.DarkGray)
                                    val cAccent = AppThemeManager.parseColor(preset.accentHex, Color.Red)
                                    val cGold = AppThemeManager.parseColor(preset.goldHex, Color.Yellow)

                                    Surface(
                                        color = preview.surfaceMuted,
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) preview.gold else Color(0x22FFFFFF)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                applyAndSave(
                                                    preset.bgHex,
                                                    preset.surfaceHex,
                                                    preset.accentHex,
                                                    preset.goldHex
                                                )
                                            }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
                                                    listOf(cBg, cSurface, cAccent, cGold).forEach { dot ->
                                                        Box(
                                                            modifier = Modifier
                                                                .size(16.dp)
                                                                .clip(CircleShape)
                                                                .background(dot)
                                                                .border(1.dp, Color(0x55FFFFFF), CircleShape)
                                                        )
                                                    }
                                                }
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = preview.gold,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = preset.name,
                                                color = preview.textOnSurface,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Couleurs sur mesure
                    Text(
                        text = "COULEURS SUR MESURE",
                        color = preview.textOnSurface.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeColorSlot.entries.forEach { slot ->
                            val currentHex = when (slot) {
                                ThemeColorSlot.BG -> bgHex
                                ThemeColorSlot.SURFACE -> surfaceHex
                                ThemeColorSlot.ACCENT -> accentHex
                                ThemeColorSlot.GOLD -> goldHex
                            }
                            val slotColor = AppThemeManager.parseColor(currentHex, Color.Gray)
                            val isExpanded = editingSlot == slot

                            Surface(
                                color = preview.surfaceMuted,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(
                                    width = if (isExpanded) 1.5.dp else 1.dp,
                                    color = if (isExpanded) preview.gold else Color(0x22FFFFFF)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                editingSlot = if (isExpanded) null else slot
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(slotColor)
                                                .border(1.5.dp, Color(0x55FFFFFF), RoundedCornerShape(8.dp))
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = slot.label,
                                                color = preview.textOnSurface,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = slot.hint,
                                                color = preview.textOnSurface.copy(alpha = 0.65f),
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = currentHex,
                                            color = preview.gold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    if (isExpanded) {
                                        val argb = slotColor.toArgb()
                                        val rVal = ((argb ushr 16) and 0xFF).toFloat()
                                        val gVal = ((argb ushr 8) and 0xFF).toFloat()
                                        val bVal = (argb and 0xFF).toFloat()

                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // Nuancier rapide
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                QUICK_SWATCHES.take(8).forEach { swHex ->
                                                    val swColor = AppThemeManager.parseColor(swHex, Color.Gray)
                                                    Box(
                                                        modifier = Modifier
                                                            .size(26.dp)
                                                            .clip(CircleShape)
                                                            .background(swColor)
                                                            .border(
                                                                width = if (currentHex == swHex) 2.dp else 1.dp,
                                                                color = if (currentHex == swHex) preview.gold else Color(0x44FFFFFF),
                                                                shape = CircleShape
                                                            )
                                                            .clickable {
                                                                updateSlot(slot, swHex)
                                                                hexDraft = swHex
                                                            }
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                QUICK_SWATCHES.drop(8).forEach { swHex ->
                                                    val swColor = AppThemeManager.parseColor(swHex, Color.Gray)
                                                    Box(
                                                        modifier = Modifier
                                                            .size(26.dp)
                                                            .clip(CircleShape)
                                                            .background(swColor)
                                                            .border(
                                                                width = if (currentHex == swHex) 2.dp else 1.dp,
                                                                color = if (currentHex == swHex) preview.gold else Color(0x44FFFFFF),
                                                                shape = CircleShape
                                                            )
                                                            .clickable {
                                                                updateSlot(slot, swHex)
                                                                hexDraft = swHex
                                                            }
                                                    )
                                                }
                                            }

                                            // Curseurs R / V / B
                                            RgbChannelSlider("R", rVal, Color(0xFFEF4444), preview.textOnSurface) { nr ->
                                                val newHex = "#%02X%02X%02X".format(nr.roundToInt(), gVal.roundToInt(), bVal.roundToInt())
                                                updateSlot(slot, newHex)
                                            }
                                            RgbChannelSlider("V", gVal, Color(0xFF22C55E), preview.textOnSurface) { ng ->
                                                val newHex = "#%02X%02X%02X".format(rVal.roundToInt(), ng.roundToInt(), bVal.roundToInt())
                                                updateSlot(slot, newHex)
                                            }
                                            RgbChannelSlider("B", bVal, Color(0xFF3B82F6), preview.textOnSurface) { nb ->
                                                val newHex = "#%02X%02X%02X".format(rVal.roundToInt(), gVal.roundToInt(), nb.roundToInt())
                                                updateSlot(slot, newHex)
                                            }

                                            OutlinedTextField(
                                                value = hexDraft,
                                                onValueChange = { raw ->
                                                    hexDraft = raw.take(7).uppercase()
                                                    val normalized = AppThemeManager.normalizeHex(raw, "")
                                                    if (normalized.isNotBlank()) {
                                                        updateSlot(slot, normalized)
                                                    }
                                                },
                                                singleLine = true,
                                                label = { Text("Code Hex (#RRGGBB)", fontSize = 11.sp) },
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = preview.textOnSurface,
                                                    unfocusedTextColor = preview.textOnSurface,
                                                    focusedBorderColor = preview.gold,
                                                    unfocusedBorderColor = Color(0x33FFFFFF),
                                                    focusedLabelColor = preview.gold,
                                                    unfocusedLabelColor = preview.textOnSurface.copy(alpha = 0.7f)
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Actions pied de page
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                val reset = AppThemeManager.resetPalette(context)
                                bgHex = AppThemeManager.DEFAULT_BG_HEX
                                surfaceHex = AppThemeManager.DEFAULT_SURFACE_HEX
                                accentHex = AppThemeManager.DEFAULT_ACCENT_HEX
                                goldHex = AppThemeManager.DEFAULT_GOLD_HEX
                                onPaletteChanged(reset)
                            },
                            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                            shape = CircleShape
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = preview.textOnSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Réinitialiser",
                                color = preview.textOnSurface,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Button(
                            onClick = onDismiss,
                            colors = ButtonDefaults.buttonColors(containerColor = preview.accent),
                            shape = CircleShape
                        ) {
                            Text(
                                text = "Appliquer",
                                color = preview.textOnAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RgbChannelSlider(
    channel: String,
    value: Float,
    trackColor: Color,
    labelColor: Color,
    onValueChange: (Float) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = channel,
            color = labelColor.copy(alpha = 0.8f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(14.dp)
        )
        Slider(
            value = value.coerceIn(0f, 255f),
            onValueChange = onValueChange,
            valueRange = 0f..255f,
            colors = SliderDefaults.colors(
                thumbColor = trackColor,
                activeTrackColor = trackColor
            ),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value.roundToInt().toString(),
            color = labelColor.copy(alpha = 0.8f),
            fontSize = 11.sp,
            modifier = Modifier.width(28.dp)
        )
    }
}
