package com.cineflow.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import com.cineflow.app.ui.icons.CineFlowIcons
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.model.ResolvedLecteur
import com.cineflow.app.data.model.StatutLecteur
import com.cineflow.app.extractor.WebViewStreamExtractor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.Brush
import com.cineflow.app.ui.components.ReportDialog
import com.cineflow.app.ui.components.tactilePressScale
import com.cineflow.app.worker.DetectedQualityInfo
import com.cineflow.app.worker.HlsParser
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
fun DownloadQualityDialog(
    title: String,
    subtitle: String? = null,
    availableLanguages: List<LangueCode> = LangueCode.DOWNLOAD_LANGUAGES,
    initialLanguage: LangueCode = LangueCode.VF,
    initialQuality: DownloadQuality = DownloadQuality.Q480,
    onDismiss: () -> Unit,
    onConfirm: (LangueCode, DownloadQuality) -> Unit
) {
    val normalizedAvailable = remember(availableLanguages) {
        availableLanguages.mapNotNull { it.toDownloadLanguageOrNull() }.distinct()
    }
    val resolvedDefaultLang = remember(initialLanguage, normalizedAvailable) {
        val initNorm = initialLanguage.toDownloadLanguageOrNull()
        when {
            initNorm != null && (normalizedAvailable.isEmpty() || normalizedAvailable.contains(initNorm)) -> initNorm
            normalizedAvailable.isNotEmpty() -> normalizedAvailable.first()
            else -> LangueCode.VF
        }
    }
    var pickedLanguage by remember(resolvedDefaultLang) { mutableStateOf(resolvedDefaultLang) }
    var pickedQuality by remember { mutableStateOf(initialQuality) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF11131B),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFE4E4E7),
        title = {
            Column {
                Text(
                    text = title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Langue du téléchargement",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LangueCode.DOWNLOAD_LANGUAGES.forEach { lang ->
                        val supported = normalizedAvailable.isEmpty() || normalizedAvailable.contains(lang)
                        val selected = pickedLanguage == lang
                        FilterChip(
                            selected = selected,
                            enabled = supported,
                            onClick = { if (supported) pickedLanguage = lang },
                            label = {
                                Text(
                                    text = if (supported) lang.label else "${lang.label} (indispo)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            modifier = Modifier.weight(1f),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFE11D48),
                                selectedLabelColor = Color.White,
                                containerColor = Color(0xFF08090C),
                                labelColor = Color(0xFF94A3B8),
                                disabledContainerColor = Color(0xFF08090C),
                                disabledLabelColor = Color(0xFF475569)
                            )
                        )
                    }
                }

                Text(
                    text = "Qualité vidéo",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DownloadQuality.entries.forEach { quality ->
                        val selected = pickedQuality == quality
                        Surface(
                            color = if (selected) Color(0xFF171A24) else Color(0xFF08090C),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) Color(0xFFE11D48) else Color(0xFF242938),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { pickedQuality = quality }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = quality.label,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = quality.hint,
                                        color = Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                                RadioButton(
                                    selected = selected,
                                    onClick = { pickedQuality = quality },
                                    colors = RadioButtonDefaults.colors(selectedColor = Color(0xFFE11D48))
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pickedLanguage, pickedQuality) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Télécharger (${pickedLanguage.label} · ${pickedQuality.label})", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler", color = Color(0xFF94A3B8))
            }
        }
    )
}

@Composable
fun EpisodeDownloadSelectionDialog(
    title: String,
    episodes: List<GroupedEpisode>,
    downloadedKeys: Set<String> = emptySet(),
    downloadedLanguageMap: Map<String, LangueCode> = emptyMap(),
    initialQualitiesMap: Map<String, List<String>> = emptyMap(),
    initialQualityDetailsMap: Map<String, List<DetectedQualityInfo>> = emptyMap(),
    initialLanguage: LangueCode? = null,
    initialQuality: DownloadQuality = DownloadQuality.Q480,
    onQualitiesDetected: (String, List<String>) -> Unit = { _, _ -> },
    onQualityDetailsDetected: (String, List<DetectedQualityInfo>) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onConfirm: (List<GroupedEpisode>, LangueCode, DownloadQuality) -> Unit
) {
    val context = LocalContext.current
    val sortedEpisodes = remember(episodes) { episodes.sortedBy { it.episode } }

    val episodeLangSupport = remember(sortedEpisodes) {
        sortedEpisodes.associate { ep ->
            val supported = LangueCode.DOWNLOAD_LANGUAGES.filter { dl ->
                ep.lecteurs.any { it.langue.matchesDownloadLanguage(dl) } ||
                    ep.availableLanguages.any { it.matchesDownloadLanguage(dl) }
            }
            ep.key to supported
        }
    }
    val availableDownloadLangs = remember(episodeLangSupport) {
        LangueCode.DOWNLOAD_LANGUAGES.filter { dl ->
            episodeLangSupport.values.any { dl in it }
        }.ifEmpty { LangueCode.DOWNLOAD_LANGUAGES }
    }
    val defaultLang = remember(initialLanguage, availableDownloadLangs) {
        val norm = initialLanguage?.toDownloadLanguageOrNull()
        if (norm != null && availableDownloadLangs.contains(norm)) norm else availableDownloadLangs.first()
    }

    var selectedLang by remember(defaultLang) { mutableStateOf(defaultLang) }
    var selectedQuality by remember { mutableStateOf(initialQuality) }
    var userPickedQuality by remember { mutableStateOf(false) }

    fun isSameLangOffline(epKey: String, lang: LangueCode): Boolean {
        if (!downloadedKeys.contains(epKey)) return false
        val dlLang = downloadedLanguageMap[epKey]?.toDownloadLanguageOrNull()
        return dlLang == null || dlLang == lang
    }

    fun isSupportedInLang(ep: GroupedEpisode, lang: LangueCode): Boolean {
        val supported = episodeLangSupport[ep.key].orEmpty()
        return supported.isEmpty() || supported.contains(lang)
    }

    val eligibleInitial = remember(sortedEpisodes, downloadedKeys, downloadedLanguageMap, selectedLang) {
        sortedEpisodes.filter { ep ->
            isSupportedInLang(ep, selectedLang) && !isSameLangOffline(ep.key, selectedLang)
        }
    }
    var fromEpisodeNum by remember(sortedEpisodes) {
        mutableIntStateOf(eligibleInitial.firstOrNull()?.episode ?: sortedEpisodes.firstOrNull()?.episode ?: 1)
    }
    var toEpisodeNum by remember(sortedEpisodes) {
        mutableIntStateOf(eligibleInitial.lastOrNull()?.episode ?: sortedEpisodes.lastOrNull()?.episode ?: 1)
    }
    var selectedKeys by remember(sortedEpisodes, downloadedKeys, downloadedLanguageMap, selectedLang) {
        val minEp = minOf(fromEpisodeNum, toEpisodeNum)
        val maxEp = maxOf(fromEpisodeNum, toEpisodeNum)
        mutableStateOf(
            sortedEpisodes
                .filter { ep ->
                    ep.episode in minEp..maxEp &&
                        isSupportedInLang(ep, selectedLang) &&
                        !isSameLangOffline(ep.key, selectedLang)
                }
                .map { it.key }
                .toSet()
        )
    }
    var fromMenuExpanded by remember { mutableStateOf(false) }
    var toMenuExpanded by remember { mutableStateOf(false) }

    val qualityMap = remember { mutableStateMapOf<String, List<String>>() }
    val qualityDetailsMap = remember { mutableStateMapOf<String, List<DetectedQualityInfo>>() }
    val detectingKeys = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(sortedEpisodes, selectedLang) {
        val extractor = WebViewStreamExtractor(context)
        val semaphore = Semaphore(3)
        sortedEpisodes.forEach { ep ->
            val cacheKey = "${selectedLang.name}::${ep.key}"
            if (!qualityMap.containsKey(cacheKey) && ep.lecteurs.any { it.langue.matchesDownloadLanguage(selectedLang) }) {
                detectingKeys[cacheKey] = true
                launch {
                    semaphore.withPermit {
                        val res = runCatching {
                            extractor.detectAvailableQualities(
                                episode = ep,
                                maxRobots = 8,
                                languageFilter = selectedLang
                            )
                        }.getOrNull()
                        val qs = res?.qualities.orEmpty()
                        val details = res?.qualityDetails.orEmpty()
                        qualityMap[cacheKey] = qs
                        qualityDetailsMap[cacheKey] = details
                        detectingKeys[cacheKey] = false
                        onQualitiesDetected(ep.key, qs)
                        onQualityDetailsDetected(ep.key, details)
                    }
                }
            }
        }
    }

    val supportedWithLecteurs = remember(sortedEpisodes, selectedLang) {
        sortedEpisodes.filter { ep ->
            isSupportedInLang(ep, selectedLang) &&
                ep.lecteurs.any { it.langue.matchesDownloadLanguage(selectedLang) }
        }
    }
    val anyDetecting = supportedWithLecteurs.any { ep ->
        val cacheKey = "${selectedLang.name}::${ep.key}"
        detectingKeys[cacheKey] == true || !qualityMap.containsKey(cacheKey)
    }
    val detectedLabelSet = remember(sortedEpisodes, selectedLang, qualityMap.toMap(), initialQualitiesMap) {
        val set = linkedSetOf<String>()
        sortedEpisodes.forEach { ep ->
            if (!isSupportedInLang(ep, selectedLang)) return@forEach
            val cacheKey = "${selectedLang.name}::${ep.key}"
            val qs = qualityMap[cacheKey] ?: initialQualitiesMap[ep.key].orEmpty()
            set.addAll(qs)
        }
        set.toSet()
    }
    val avgEstimatedBytesByLabel = remember(sortedEpisodes, selectedLang, qualityDetailsMap.toMap(), initialQualityDetailsMap) {
        val buckets = linkedMapOf<String, MutableList<Long>>()
        sortedEpisodes.forEach { ep ->
            if (!isSupportedInLang(ep, selectedLang)) return@forEach
            val cacheKey = "${selectedLang.name}::${ep.key}"
            val details = qualityDetailsMap[cacheKey] ?: initialQualityDetailsMap[ep.key].orEmpty()
            details.forEach { d ->
                if (d.estimatedSizeBytes > 0L) {
                    buckets.getOrPut(d.label) { mutableListOf() }.add(d.estimatedSizeBytes)
                }
            }
        }
        buckets.mapValues { (_, list) -> if (list.isNotEmpty()) list.average().toLong() else 0L }
    }
    val selectableQualities = remember(anyDetecting, detectedLabelSet, selectedQuality) {
        if (anyDetecting || detectedLabelSet.isEmpty()) {
            DownloadQuality.entries
        } else {
            val matching = DownloadQuality.entries.filter { q ->
                q == DownloadQuality.AUTO ||
                    detectedLabelSet.contains(q.label) ||
                    (userPickedQuality && q == selectedQuality)
            }
            if (matching.size > 1) matching else DownloadQuality.entries
        }
    }

    LaunchedEffect(anyDetecting, detectedLabelSet) {
        if (!anyDetecting && detectedLabelSet.isNotEmpty() && !userPickedQuality) {
            if (selectedQuality != DownloadQuality.AUTO && !detectedLabelSet.contains(selectedQuality.label)) {
                val availableHeights = DownloadQuality.entries
                    .filter { it != DownloadQuality.AUTO && detectedLabelSet.contains(it.label) }
                selectedQuality = availableHeights
                    .minByOrNull { kotlin.math.abs(it.maxHeight - selectedQuality.maxHeight) }
                    ?: DownloadQuality.AUTO
            }
        }
    }

    fun applyRange(startNum: Int, endNum: Int) {
        fromEpisodeNum = startNum
        toEpisodeNum = endNum
        val minEp = minOf(startNum, endNum)
        val maxEp = maxOf(startNum, endNum)
        selectedKeys = sortedEpisodes
            .filter { ep ->
                ep.episode in minEp..maxEp &&
                    isSupportedInLang(ep, selectedLang) &&
                    !isSameLangOffline(ep.key, selectedLang)
            }
            .map { it.key }
            .toSet()
    }

    val chosenList = remember(sortedEpisodes, selectedKeys, selectedLang) {
        sortedEpisodes.filter { ep ->
            selectedKeys.contains(ep.key) &&
                isSupportedInLang(ep, selectedLang) &&
                !isSameLangOffline(ep.key, selectedLang)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color(0xFF11131B),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .border(1.dp, Color(0xFF242938), RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Sélection d’épisodes à télécharger",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Plage De X à Y + Tout / Aucun
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        OutlinedButton(
                            onClick = { fromMenuExpanded = true },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("De Ép. $fromEpisodeNum", color = Color.White, fontSize = 12.sp)
                        }
                        DropdownMenu(
                            expanded = fromMenuExpanded,
                            onDismissRequest = { fromMenuExpanded = false }
                        ) {
                            sortedEpisodes.forEach { ep ->
                                DropdownMenuItem(
                                    text = { Text("Ép. ${ep.episode}") },
                                    onClick = {
                                        fromMenuExpanded = false
                                        applyRange(ep.episode, toEpisodeNum)
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        OutlinedButton(
                            onClick = { toMenuExpanded = true },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("à Ép. $toEpisodeNum", color = Color.White, fontSize = 12.sp)
                        }
                        DropdownMenu(
                            expanded = toMenuExpanded,
                            onDismissRequest = { toMenuExpanded = false }
                        ) {
                            sortedEpisodes.forEach { ep ->
                                DropdownMenuItem(
                                    text = { Text("Ép. ${ep.episode}") },
                                    onClick = {
                                        toMenuExpanded = false
                                        applyRange(fromEpisodeNum, ep.episode)
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    TextButton(
                        onClick = {
                            val first = sortedEpisodes.firstOrNull()?.episode ?: 1
                            val last = sortedEpisodes.lastOrNull()?.episode ?: 1
                            applyRange(first, last)
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("Tout", color = Color(0xFFF43F5E), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = { selectedKeys = emptySet() },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) {
                        Text("Aucun", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                }

                // Qualités réellement détectées (Auto + résolutions détectées avec taille estimée)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(selectableQualities) { q ->
                        val active = selectedQuality == q
                        val isDetected = q == DownloadQuality.AUTO || detectedLabelSet.contains(q.label)
                        val avgBytes = avgEstimatedBytesByLabel[q.label] ?: 0L
                        val estText = if (avgBytes > 0L) " · ${HlsParser.formatEstimatedSize(avgBytes)}" else ""
                        FilterChip(
                            selected = active,
                            enabled = isDetected || anyDetecting || detectedLabelSet.isEmpty(),
                            onClick = {
                                userPickedQuality = true
                                selectedQuality = q
                            },
                            label = {
                                Text(
                                    text = "${q.label}$estText",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFE11D48),
                                selectedLabelColor = Color.White,
                                containerColor = Color(0xFF08090C),
                                labelColor = if (isDetected) Color(0xFFE4E4E7) else Color(0xFF64748B)
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LangueCode.DOWNLOAD_LANGUAGES.forEach { lang ->
                        val supported = availableDownloadLangs.contains(lang)
                        FilterChip(
                            selected = selectedLang == lang,
                            enabled = supported,
                            onClick = { if (supported) selectedLang = lang },
                            label = {
                                Text(
                                    text = if (supported) lang.label else "${lang.label} (indispo)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFE11D48),
                                selectedLabelColor = Color.White,
                                containerColor = Color(0xFF08090C),
                                labelColor = Color(0xFF94A3B8),
                                disabledContainerColor = Color(0xFF08090C),
                                disabledLabelColor = Color(0xFF475569)
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Liste d'épisodes avec badges de qualité / icône de détection
                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(max = 270.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(sortedEpisodes, key = { it.key }) { ep ->
                        val isSameOffline = isSameLangOffline(ep.key, selectedLang)
                        val existingOtherLang = if (downloadedKeys.contains(ep.key) && !isSameOffline) {
                            downloadedLanguageMap[ep.key]?.label
                        } else null
                        val isSupported = isSupportedInLang(ep, selectedLang)
                        val canToggle = !isSameOffline && isSupported
                        val isChecked = canToggle && selectedKeys.contains(ep.key)
                        val cacheKey = "${selectedLang.name}::${ep.key}"
                        val hasLangLecteurs = ep.lecteurs.any { it.langue.matchesDownloadLanguage(selectedLang) }
                        val isDetecting = isSupported &&
                            (detectingKeys[cacheKey] == true || (!qualityMap.containsKey(cacheKey) && hasLangLecteurs))
                        val qs = qualityMap[cacheKey] ?: if (isSupported) initialQualitiesMap[ep.key].orEmpty() else emptyList()
                        val details = qualityDetailsMap[cacheKey] ?: if (isSupported) initialQualityDetailsMap[ep.key].orEmpty() else emptyList()
                        val badgeItems = if (details.isNotEmpty()) {
                            details.map { d ->
                                d.label to (if (d.sizeLabel.isNotBlank()) "${d.label} (${d.sizeLabel})" else d.label)
                            }
                        } else {
                            qs.map { q -> q to q }
                        }

                        Surface(
                            color = if (isChecked) Color(0xFF1F1420) else Color(0xFF08090C),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = 1.dp,
                                    color = if (isChecked) Color(0xFFE11D48) else Color(0xFF242938),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable(enabled = canToggle) {
                                    selectedKeys = if (isChecked) selectedKeys - ep.key else selectedKeys + ep.key
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked || isSameOffline,
                                    enabled = canToggle,
                                    onCheckedChange = {
                                        if (canToggle) {
                                            selectedKeys = if (isChecked) selectedKeys - ep.key else selectedKeys + ep.key
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = Color(0xFFE11D48),
                                        uncheckedColor = Color(0xFF64748B)
                                    )
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = ep.codeEpisode ?: "Ép. ${ep.episode}",
                                            color = if (isSupported) Color(0xFFF43F5E) else Color(0xFF64748B),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = ep.episodeTitle,
                                            color = if (isSupported) Color.White else Color(0xFF64748B),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isDetecting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(12.dp),
                                                strokeWidth = 1.6.dp,
                                                color = Color(0xFFFBBF24)
                                            )
                                        }
                                    }
                                    if (!isSupported) {
                                        Text(
                                            text = "Non dispo en ${selectedLang.label}",
                                            color = Color(0xFF64748B),
                                            fontSize = 10.sp
                                        )
                                    } else if (existingOtherLang != null) {
                                        Text(
                                            text = "Remplacera $existingOtherLang → ${selectedLang.label}",
                                            color = Color(0xFFFBBF24),
                                            fontSize = 10.sp
                                        )
                                    } else if (isSameOffline) {
                                        Text(
                                            text = "Déjà hors-ligne (${selectedLang.label})",
                                            color = Color(0xFF34D399),
                                            fontSize = 10.sp
                                        )
                                    }
                                    if (!isDetecting && badgeItems.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            items(badgeItems) { (rawLabel, displayLabel) ->
                                                val isPicked = selectedQuality != DownloadQuality.AUTO &&
                                                    rawLabel.equals(selectedQuality.label, ignoreCase = true)
                                                Surface(
                                                    color = if (isPicked) Color(0xFF3B1322) else Color(0xFF181B26),
                                                    shape = RoundedCornerShape(4.dp),
                                                    modifier = if (isPicked) {
                                                        Modifier.border(0.8.dp, Color(0xFFE11D48), RoundedCornerShape(4.dp))
                                                    } else {
                                                        Modifier
                                                    }
                                                ) {
                                                    Text(
                                                        text = displayLabel,
                                                        color = if (isPicked) Color.White else Color(0xFFE4E4E7),
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Annuler", color = Color(0xFF94A3B8))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = chosenList.isNotEmpty(),
                        onClick = { onConfirm(chosenList, selectedLang, selectedQuality) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Télécharger (${chosenList.size} · ${selectedLang.label} · ${selectedQuality.label})",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSelectionScreen(
    episode: GroupedEpisode,
    seasonEpisodes: List<GroupedEpisode>,
    workId: String = episode.titreSerie,
    downloadedKeys: Set<String> = emptySet(),
    downloadedLanguageMap: Map<String, LangueCode> = emptyMap(),
    isLoadingLecteurs: Boolean = false,
    onRefreshLecteurs: () -> Unit = {},
    onBack: () -> Unit,
    onPlayStream: (ResolvedLecteur) -> Unit,
    onDownloadEpisode: (ResolvedLecteur, LangueCode, DownloadQuality) -> Unit,
    onBatchDownloadSeason: (List<GroupedEpisode>, LangueCode, DownloadQuality) -> Unit
) {
    var selectedLanguage by remember(episode.key) {
        mutableStateOf<LangueCode?>(null)
    }
    var pendingSingleQualityLecteur by remember { mutableStateOf<ResolvedLecteur?>(null) }
    var showBatchQualityDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }

    val filteredLecteurs = remember(episode, selectedLanguage) {
        if (selectedLanguage == null) episode.lecteurs
        else episode.lecteurs.filter { it.langue == selectedLanguage }
    }

    var selectedLecteur by remember(filteredLecteurs) {
        mutableStateOf(
            filteredLecteurs.firstOrNull { it.statut == StatutLecteur.ACTIF }
                ?: filteredLecteurs.firstOrNull()
        )
    }

    pendingSingleQualityLecteur?.let { lecteurToDownload ->
        val epDownloadLangs = remember(episode) {
            LangueCode.DOWNLOAD_LANGUAGES.filter { dl ->
                episode.lecteurs.any { it.langue.matchesDownloadLanguage(dl) } ||
                    episode.availableLanguages.any { it.matchesDownloadLanguage(dl) }
            }.ifEmpty { LangueCode.DOWNLOAD_LANGUAGES }
        }
        val initialDlLang = lecteurToDownload.langue.toDownloadLanguageOrNull()
            ?: selectedLanguage?.toDownloadLanguageOrNull()
            ?: epDownloadLangs.first()

        DownloadQualityDialog(
            title = "Langue et qualité",
            subtitle = "${episode.titreSerie} • S${episode.saison} Ép.${episode.episode}",
            availableLanguages = epDownloadLangs,
            initialLanguage = initialDlLang,
            onDismiss = { pendingSingleQualityLecteur = null },
            onConfirm = { chosenLang, quality ->
                pendingSingleQualityLecteur = null
                val targetLecteur = if (lecteurToDownload.langue.matchesDownloadLanguage(chosenLang)) {
                    lecteurToDownload
                } else {
                    episode.lecteurs.firstOrNull {
                        it.statut == StatutLecteur.ACTIF && it.langue.matchesDownloadLanguage(chosenLang)
                    } ?: episode.lecteurs.firstOrNull {
                        it.langue.matchesDownloadLanguage(chosenLang)
                    } ?: lecteurToDownload
                }
                onDownloadEpisode(targetLecteur, chosenLang, quality)
            }
        )
    }

    if (showBatchQualityDialog) {
        EpisodeDownloadSelectionDialog(
            title = "${episode.titreSerie} • Saison ${episode.saison}",
            episodes = seasonEpisodes,
            downloadedKeys = downloadedKeys,
            downloadedLanguageMap = downloadedLanguageMap,
            initialLanguage = selectedLanguage,
            onDismiss = { showBatchQualityDialog = false },
            onConfirm = { chosenEpisodes, lang, quality ->
                showBatchQualityDialog = false
                onBatchDownloadSeason(chosenEpisodes, lang, quality)
            }
        )
    }

    if (showReportDialog) {
        ReportDialog(
            workId = workId,
            workTitle = episode.titreSerie,
            initialEpisodeLabel = "S${episode.saison} Ép.${episode.episode}",
            onDismiss = { showReportDialog = false }
        )
    }

    Scaffold(
        containerColor = Color(0xFF08090C),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF08090C)),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Retour",
                            tint = Color.White
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "${episode.titreSerie} • S${episode.saison} Ép.${episode.episode}",
                            color = Color(0xFFF43F5E),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = episode.episodeTitle,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showReportDialog = true }) {
                        Icon(
                            imageVector = CineFlowIcons.Flag,
                            contentDescription = "Signaler un problème",
                            tint = Color(0xFFFBBF24)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
        ) {
            Text(
                text = "Choisir la langue",
                color = Color(0xFF94A3B8),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedLanguage == null,
                        onClick = { selectedLanguage = null },
                        label = { Text("Toutes") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFE11D48),
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFF11131B),
                            labelColor = Color(0xFF94A3B8)
                        )
                    )
                }
                items(episode.availableLanguages) { lang ->
                    FilterChip(
                        selected = selectedLanguage == lang,
                        onClick = { selectedLanguage = lang },
                        label = { Text(lang.label, fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFE11D48),
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFF11131B),
                            labelColor = Color(0xFF94A3B8)
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Source de lecture (${filteredLecteurs.size})",
                    color = Color(0xFFA1A1AA),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onRefreshLecteurs) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = Color(0xFFEF4444),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Actualiser", color = Color(0xFFEF4444), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            if (isLoadingLecteurs && filteredLecteurs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color(0xFFDC2626))
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Recherche des lecteurs disponibles…",
                            color = Color(0xFFA1A1AA),
                            fontSize = 13.sp
                        )
                    }
                }
            } else if (filteredLecteurs.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "Aucun lecteur trouvé pour cet épisode.",
                            color = Color(0xFFA1A1AA),
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(onClick = onRefreshLecteurs) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Recharger les lecteurs", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(filteredLecteurs, key = { idx, item -> "${item.id}_${idx}" }) { _, lecteur ->
                        val isSelected = selectedLecteur?.id == lecteur.id
                        val isActif = lecteur.statut == StatutLecteur.ACTIF
                        val cardInteraction = remember { MutableInteractionSource() }

                        Surface(
                            onClick = { if (isActif) selectedLecteur = lecteur },
                            interactionSource = cardInteraction,
                            color = if (isSelected) Color(0xFF171A26) else Color(0xFF11131B),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactilePressScale(cardInteraction, pressedScale = 0.98f)
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    brush = if (isSelected) {
                                        Brush.horizontalGradient(
                                            colors = listOf(Color(0xFFE11D48), Color(0xFFF43F5E), Color(0xFFA855F7))
                                        )
                                    } else {
                                        Brush.horizontalGradient(
                                            colors = listOf(Color(0xFF242938), Color(0xFF242938))
                                        )
                                    },
                                    shape = RoundedCornerShape(16.dp)
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = lecteur.nomServeur,
                                            color = if (isActif) Color.White else Color(0xFF64748B),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        Surface(
                                            color = if (isSelected) Color(0x33E11D48) else Color(0xFF242938),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = lecteur.langue.label,
                                                color = if (isSelected) Color(0xFFFDA4AF) else Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = if (isActif) "Disponible · ${lecteur.qualite}" else "Indisponible actuellement",
                                        color = if (isActif) Color(0xFF34D399) else Color(0xFFF87171),
                                        fontSize = 12.sp
                                    )
                                }

                                RadioButton(
                                    selected = isSelected,
                                    enabled = isActif,
                                    onClick = { if (isActif) selectedLecteur = lecteur },
                                    colors = RadioButtonDefaults.colors(selectedColor = Color(0xFFE11D48))
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { selectedLecteur?.let(onPlayStream) },
                    enabled = selectedLecteur != null,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Lire", fontWeight = FontWeight.ExtraBold)
                }

                OutlinedButton(
                    onClick = { selectedLecteur?.let { pendingSingleQualityLecteur = it } },
                    enabled = selectedLecteur != null,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0x1EE11D48)
                    ),
                    border = BorderStroke(1.dp, Color(0x66F43F5E)),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Icon(CineFlowIcons.Download, contentDescription = null, tint = Color(0xFFF43F5E))
                    Spacer(Modifier.width(6.dp))
                    Text("Télécharger", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }

            if (seasonEpisodes.size > 1) {
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(
                    onClick = { showBatchQualityDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Download,
                        contentDescription = null,
                        tint = Color(0xFFF43F5E),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Télécharger des épisodes / la saison (${seasonEpisodes.size})",
                        color = Color(0xFFE4E4E7),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
