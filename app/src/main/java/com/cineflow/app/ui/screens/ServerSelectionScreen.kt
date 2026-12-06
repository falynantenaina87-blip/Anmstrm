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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
fun DownloadQualityDialog(
    title: String,
    subtitle: String? = null,
    initialQuality: DownloadQuality = DownloadQuality.Q480,
    onDismiss: () -> Unit,
    onConfirm: (DownloadQuality) -> Unit
) {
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
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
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
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(pickedQuality) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE11D48)),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Télécharger (${pickedQuality.label})", fontWeight = FontWeight.Bold)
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
    initialQualitiesMap: Map<String, List<String>> = emptyMap(),
    initialLanguage: LangueCode? = null,
    initialQuality: DownloadQuality = DownloadQuality.Q480,
    onQualitiesDetected: (String, List<String>) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onConfirm: (List<GroupedEpisode>, LangueCode?, DownloadQuality) -> Unit
) {
    val context = LocalContext.current
    val sortedEpisodes = remember(episodes) { episodes.sortedBy { it.episode } }
    val undownloaded = remember(sortedEpisodes, downloadedKeys) {
        sortedEpisodes.filter { !downloadedKeys.contains(it.key) }.ifEmpty { sortedEpisodes }
    }
    var fromEpisodeNum by remember(sortedEpisodes) { mutableIntStateOf(undownloaded.firstOrNull()?.episode ?: 1) }
    var toEpisodeNum by remember(sortedEpisodes) { mutableIntStateOf(undownloaded.lastOrNull()?.episode ?: 1) }
    var selectedKeys by remember(sortedEpisodes, downloadedKeys) {
        mutableStateOf(undownloaded.map { it.key }.toSet())
    }
    var selectedLang by remember { mutableStateOf(initialLanguage) }
    var selectedQuality by remember { mutableStateOf(initialQuality) }
    var fromMenuExpanded by remember { mutableStateOf(false) }
    var toMenuExpanded by remember { mutableStateOf(false) }

    val qualityMap = remember { mutableStateMapOf<String, List<String>>() }
    val detectingKeys = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(initialQualitiesMap) {
        initialQualitiesMap.forEach { (k, v) -> qualityMap[k] = v }
    }

    LaunchedEffect(sortedEpisodes) {
        val extractor = WebViewStreamExtractor(context)
        val semaphore = Semaphore(4)
        sortedEpisodes.forEach { ep ->
            if (!qualityMap.containsKey(ep.key) && ep.lecteurs.isNotEmpty()) {
                detectingKeys[ep.key] = true
                launch {
                    semaphore.withPermit {
                        val res = runCatching { extractor.detectAvailableQualities(ep, maxRobots = 8) }.getOrNull()
                        val qs = res?.qualities.orEmpty()
                        qualityMap[ep.key] = qs
                        detectingKeys[ep.key] = false
                        onQualitiesDetected(ep.key, qs)
                    }
                }
            }
        }
    }

    fun applyRange(startNum: Int, endNum: Int) {
        fromEpisodeNum = startNum
        toEpisodeNum = endNum
        val minEp = minOf(startNum, endNum)
        val maxEp = maxOf(startNum, endNum)
        selectedKeys = sortedEpisodes
            .filter { it.episode in minEp..maxEp && !downloadedKeys.contains(it.key) }
            .map { it.key }
            .toSet()
    }

    val availableLangs = remember(sortedEpisodes) {
        sortedEpisodes.flatMap { it.availableLanguages }.distinct()
    }
    val chosenList = remember(sortedEpisodes, selectedKeys) {
        sortedEpisodes.filter { selectedKeys.contains(it.key) }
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

                // Qualités & Langue
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DownloadQuality.entries) { q ->
                        val active = selectedQuality == q
                        FilterChip(
                            selected = active,
                            onClick = { selectedQuality = q },
                            label = { Text(q.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFE11D48),
                                selectedLabelColor = Color.White,
                                containerColor = Color(0xFF08090C),
                                labelColor = Color(0xFF94A3B8)
                            )
                        )
                    }
                }

                if (availableLangs.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = selectedLang == null,
                                onClick = { selectedLang = null },
                                label = { Text("Auto", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFE11D48),
                                    selectedLabelColor = Color.White,
                                    containerColor = Color(0xFF08090C),
                                    labelColor = Color(0xFF94A3B8)
                                )
                            )
                        }
                        items(availableLangs) { lang ->
                            FilterChip(
                                selected = selectedLang == lang,
                                onClick = { selectedLang = lang },
                                label = { Text(lang.label, fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFE11D48),
                                    selectedLabelColor = Color.White,
                                    containerColor = Color(0xFF08090C),
                                    labelColor = Color(0xFF94A3B8)
                                )
                            )
                        }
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
                        val isOffline = downloadedKeys.contains(ep.key)
                        val isChecked = selectedKeys.contains(ep.key)
                        val isDetecting = detectingKeys[ep.key] == true || (!qualityMap.containsKey(ep.key) && ep.lecteurs.isNotEmpty())
                        val qs = qualityMap[ep.key].orEmpty()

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
                                .clickable(enabled = !isOffline) {
                                    selectedKeys = if (isChecked) selectedKeys - ep.key else selectedKeys + ep.key
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked || isOffline,
                                    enabled = !isOffline,
                                    onCheckedChange = {
                                        selectedKeys = if (isChecked) selectedKeys - ep.key else selectedKeys + ep.key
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
                                            color = Color(0xFFF43F5E),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = ep.episodeTitle,
                                            color = Color.White,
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
                                    if (!isDetecting && qs.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            qs.forEach { qLabel ->
                                                Surface(
                                                    color = Color(0xFF181B26),
                                                    shape = RoundedCornerShape(4.dp)
                                                ) {
                                                    Text(
                                                        text = qLabel,
                                                        color = Color(0xFFE4E4E7),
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
                            text = "Télécharger (${chosenList.size} • ${selectedQuality.label})",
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
    isLoadingLecteurs: Boolean = false,
    onRefreshLecteurs: () -> Unit = {},
    onBack: () -> Unit,
    onPlayStream: (ResolvedLecteur) -> Unit,
    onDownloadEpisode: (ResolvedLecteur, DownloadQuality) -> Unit,
    onBatchDownloadSeason: (List<GroupedEpisode>, LangueCode?, DownloadQuality) -> Unit
) {
    var selectedLanguage by remember(episode.key) {
        mutableStateOf<LangueCode?>(null)
    }
    var pendingSingleQualityLecteur by remember { mutableStateOf<ResolvedLecteur?>(null) }
    var showBatchQualityDialog by remember { mutableStateOf(false) }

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
        DownloadQualityDialog(
            title = "Choisir la qualité",
            subtitle = "${episode.titreSerie} • S${episode.saison} Ép.${episode.episode}",
            onDismiss = { pendingSingleQualityLecteur = null },
            onConfirm = { quality ->
                pendingSingleQualityLecteur = null
                onDownloadEpisode(lecteurToDownload, quality)
            }
        )
    }

    if (showBatchQualityDialog) {
        EpisodeDownloadSelectionDialog(
            title = "${episode.titreSerie} • Saison ${episode.saison}",
            episodes = seasonEpisodes,
            initialLanguage = selectedLanguage,
            onDismiss = { showBatchQualityDialog = false },
            onConfirm = { chosenEpisodes, lang, quality ->
                showBatchQualityDialog = false
                onBatchDownloadSeason(chosenEpisodes, lang, quality)
            }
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

                Surface(
                            onClick = { if (isActif) selectedLecteur = lecteur },
                            color = if (isSelected) Color(0xFF171A24) else Color(0xFF11131B),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) Color(0xFFE11D48) else Color(0xFF242938),
                                    shape = RoundedCornerShape(14.dp)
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
                                            color = Color(0xFF242938),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = lecteur.langue.label,
                                                color = Color.White,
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
                    Text("Lire", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { selectedLecteur?.let { pendingSingleQualityLecteur = it } },
                    enabled = selectedLecteur != null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                ) {
                    Icon(CineFlowIcons.Download, contentDescription = null, tint = Color.White)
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
