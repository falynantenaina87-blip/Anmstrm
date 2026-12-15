package com.cineflow.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.cineflow.app.data.FirebaseCommunityClient
import com.cineflow.app.data.local.VisitorIdentity
import com.cineflow.app.data.local.VisitorIdentityManager
import com.cineflow.app.data.model.DownloadQuality
import com.cineflow.app.data.model.GroupedEpisode
import com.cineflow.app.data.model.GroupedWork
import com.cineflow.app.data.model.LangueCode
import com.cineflow.app.data.repository.AnimeRequest
import com.cineflow.app.data.repository.AnimeRequestCategory
import com.cineflow.app.data.repository.AnimeRequestStatus
import com.cineflow.app.data.repository.CommunityRepository
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.data.repository.SocialComment
import com.cineflow.app.data.repository.SocialPost
import com.cineflow.app.data.repository.SocialPostType
import com.cineflow.app.data.repository.SocialRepository
import com.cineflow.app.data.repository.SupabaseCatalogRepository
import com.cineflow.app.ui.components.SupportCreatorDialog
import com.cineflow.app.ui.components.SocialFeedVideoPlayer
import com.cineflow.app.ui.components.SocialVideoUrlHelper
import com.cineflow.app.ui.components.formatCommunityDate
import com.cineflow.app.ui.components.formatRemainingExpiryLabel
import com.cineflow.app.ui.components.rememberHapticTrigger
import com.cineflow.app.ui.icons.CineFlowIcons
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

private fun postTypeAccent(type: SocialPostType): Color = when (type) {
    SocialPostType.ANNOUNCEMENT -> Color(0xFFFBBF24)
    SocialPostType.ANIME_RELEASE -> Color(0xFF38BDF8)
    SocialPostType.POLL -> Color(0xFFA855F7)
    SocialPostType.QUIZ -> Color(0xFFF59E0B)
    SocialPostType.VIDEO -> Color(0xFF10B981)
    SocialPostType.SUGGESTION -> Color(0xFF818CF8)
}

@Composable
fun SocialScreen(
    allWorks: List<GroupedWork>,
    posts: List<SocialPost>,
    requests: List<AnimeRequest>,
    isLoading: Boolean,
    error: String?,
    visitorIdentity: VisitorIdentity,
    monetizationConfig: MonetizationConfig = MonetizationConfig(),
    onIdentityChanged: (VisitorIdentity) -> Unit,
    onRefresh: () -> Unit,
    onPostsMutated: (List<SocialPost>) -> Unit,
    onRequestsMutated: (List<AnimeRequest>) -> Unit,
    onOpenWork: (GroupedWork) -> Unit,
    onDownloadSeason: (GroupedWork, List<GroupedEpisode>, LangueCode, DownloadQuality) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val triggerHaptic = rememberHapticTrigger()
    val catalogRepo = remember { SupabaseCatalogRepository() }

    var subTab by remember { mutableIntStateOf(0) } // 0 = Fil d'actu, 1 = Boîte à idées
    var selectedFilter by remember { mutableStateOf<SocialPostType?>(null) }
    var requestCategoryFilter by remember { mutableStateOf<AnimeRequestCategory?>(null) }

    var likedIds by remember(visitorIdentity.visitorId) {
        mutableStateOf(SocialRepository.getLocalLikedPostIds(context))
    }
    var votedOptions by remember(visitorIdentity.visitorId) {
        mutableStateOf(SocialRepository.getLocalVotedOptions(context))
    }
    var upvotedRequestIds by remember(visitorIdentity.visitorId) {
        mutableStateOf(SocialRepository.getLocalUpvotedRequestIds(context))
    }

    var activeDebatePost by remember { mutableStateOf<SocialPost?>(null) }
    var showPseudoDialog by remember { mutableStateOf(false) }
    var showNewRequestDialog by remember { mutableStateOf(false) }
    var showSupportDialog by remember { mutableStateOf(false) }
    var quickDownloadWork by remember { mutableStateOf<GroupedWork?>(null) }
    var isHydratingDownloadWork by remember { mutableStateOf(false) }

    val worksById = remember(allWorks) {
        allWorks.associateBy { CommunityRepository.sanitizeId(it.id) }
    }

    val filteredPosts = remember(posts, selectedFilter) {
        if (selectedFilter == null) posts else posts.filter { it.postType == selectedFilter }
    }

    val filteredRequests = remember(requests, requestCategoryFilter) {
        if (requestCategoryFilter == null) requests else requests.filter { it.category == requestCategoryFilter }
    }

    val feedListState = rememberLazyListState()
    val activeVideoPostId by remember(filteredPosts) {
        derivedStateOf {
            val layoutInfo = feedListState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) return@derivedStateOf null
            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
            val videoCandidates = visibleItems.mapNotNull { info ->
                val key = info.key as? String ?: return@mapNotNull null
                if (!key.startsWith("sp_")) return@mapNotNull null
                val postId = key.removePrefix("sp_")
                val post = filteredPosts.firstOrNull { it.id == postId }
                if (post == null || post.videoUrl.isBlank()) return@mapNotNull null
                val itemCenter = info.offset + (info.size / 2)
                postId to kotlin.math.abs(itemCenter - viewportCenter)
            }
            videoCandidates.minByOrNull { it.second }?.first
        }
    }

    fun openSafeExternalUrl(rawUrl: String) {
        if (!SocialVideoUrlHelper.isSafeExternalHttpsUrl(rawUrl)) {
            Toast.makeText(context, "Lien externe invalide.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl))
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(context, "Impossible d'ouvrir ce lien.", Toast.LENGTH_SHORT).show()
        }
    }

    fun sharePost(post: SocialPost) {
        val text = buildString {
            append(post.title)
            if (post.content.isNotBlank()) {
                append("\n\n")
                append(post.content.take(400))
            }
            if (post.linkedWorkTitle.isNotBlank()) {
                append("\n\nAnimé : ${post.linkedWorkTitle}")
            }
            append("\n— Animstream Social")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, post.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Partager la publication"))
        }
    }

    fun openQuickDownloadForWork(work: GroupedWork) {
        scope.launch {
            isHydratingDownloadWork = true
            val hydrated = if (work.episodes.isNotEmpty()) {
                work
            } else {
                runCatching { catalogRepo.hydrateWorkEpisodes(work, context) }.getOrDefault(work)
            }
            isHydratingDownloadWork = false
            quickDownloadWork = hydrated
        }
    }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnBg = theme.textOnBg.copy(alpha = 0.80f)
    val subtleOnBg = theme.textOnBg.copy(alpha = 0.65f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.bg)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        // En-tête Social
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Espace Social",
                    color = theme.textOnBg,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.4).sp
                )
                Text(
                    text = "Annonces, sondages, quiz, vidéos & débats",
                    color = mutedOnBg,
                    fontSize = 11.sp
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (monetizationConfig.hasDonateInfo) {
                    Surface(
                        onClick = { showSupportDialog = true },
                        color = theme.accent,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.border(1.dp, theme.gold.copy(alpha = 0.40f), RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Favorite,
                                contentDescription = "Soutenir Animstream",
                                tint = theme.gold,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Soutenir",
                                color = theme.textOnAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Surface(
                    onClick = { showPseudoDialog = true },
                    color = theme.surface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.border(1.dp, borderCol, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = visitorIdentity.visitorLabel,
                            color = theme.textOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 110.dp)
                        )
                        Icon(
                            imageVector = CineFlowIcons.Edit,
                            contentDescription = "Modifier le pseudo",
                            tint = theme.gold,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                Surface(
                    onClick = onRefresh,
                    color = theme.surface,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(36.dp)
                        .border(1.dp, borderCol, CircleShape)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Actualiser",
                            tint = mutedOnSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Sous-onglets Fil d'actu / Boîte à idées
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = {
                    triggerHaptic()
                    subTab = 0
                },
                color = if (subTab == 0) theme.accent else theme.surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .border(
                        1.dp,
                        if (subTab == 0) theme.accent else borderCol,
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Forum,
                        contentDescription = null,
                        tint = if (subTab == 0) theme.textOnAccent else mutedOnSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Fil d'actu (${posts.size})",
                        color = if (subTab == 0) theme.textOnAccent else mutedOnSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Surface(
                onClick = {
                    triggerHaptic()
                    subTab = 1
                },
                color = if (subTab == 1) theme.accent else theme.surface,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .border(
                        1.dp,
                        if (subTab == 1) theme.accent else borderCol,
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = CineFlowIcons.Lightbulb,
                        contentDescription = null,
                        tint = if (subTab == 1) theme.textOnAccent else mutedOnSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Suggestions (${requests.size})",
                        color = if (subTab == 1) theme.textOnAccent else mutedOnSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!FirebaseCommunityClient.isConfigured(context)) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "L'espace Social nécessite Firebase (non configuré dans ce build).",
                    color = mutedOnBg,
                    fontSize = 13.sp
                )
            }
            return@Column
        }

        if (subTab == 0) {
            // Filtres du fil d'actu
            val filterOptions = listOf<Pair<SocialPostType?, String>>(
                null to "Tout",
                SocialPostType.ANNOUNCEMENT to "Annonces",
                SocialPostType.ANIME_RELEASE to "Animés",
                SocialPostType.POLL to "Sondages",
                SocialPostType.QUIZ to "Quiz",
                SocialPostType.VIDEO to "Vidéos",
                SocialPostType.SUGGESTION to "Suggestions"
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                items(filterOptions) { (type, label) ->
                    val selected = selectedFilter == type
                    val accent = if (type != null) postTypeAccent(type) else theme.accent
                    Surface(
                        onClick = { selectedFilter = type },
                        color = if (selected) accent.copy(alpha = 0.22f) else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(
                            1.dp,
                            if (selected) accent else borderCol,
                            RoundedCornerShape(10.dp)
                        )
                    ) {
                        Text(
                            text = label,
                            color = if (selected) theme.textOnBg else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            when {
                isLoading && posts.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = theme.gold)
                    }
                }

                !error.isNullOrBlank() && posts.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(error, color = Color(0xFFFCA5A5), fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = onRefresh,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.accent,
                                    contentColor = theme.textOnAccent
                                )
                            ) {
                                Text("Réessayer", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                filteredPosts.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = CineFlowIcons.Forum,
                                contentDescription = null,
                                tint = subtleOnBg,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Aucune publication dans cette catégorie pour le moment.",
                                color = mutedOnBg,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        state = feedListState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 26.dp)
                    ) {
                        items(filteredPosts, key = { "sp_${it.id}" }) { post ->
                            val linkedWork = post.linkedWorkId.takeIf { it.isNotBlank() }?.let { worksById[it] }
                            SocialPostCard(
                                post = post,
                                linkedWork = linkedWork,
                                isLiked = post.id in likedIds,
                                votedOption = votedOptions[post.id],
                                isActiveVideo = activeVideoPostId == post.id,
                                onToggleLike = {
                                    triggerHaptic()
                                    scope.launch {
                                        runCatching {
                                            SocialRepository.togglePostLike(context, post.id)
                                        }.onSuccess { (liked, count) ->
                                            likedIds = if (liked) likedIds + post.id else likedIds - post.id
                                            onPostsMutated(
                                                posts.map { p ->
                                                    if (p.id == post.id) p.copy(likeCount = count) else p
                                                }
                                            )
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "Impossible d'aimer ce post.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                onVoteOption = { optionIdx ->
                                    triggerHaptic()
                                    scope.launch {
                                        runCatching {
                                            SocialRepository.voteOnPost(context, post.id, optionIdx)
                                        }.onSuccess { (chosen, updatedCounts) ->
                                            votedOptions = votedOptions + (post.id to chosen)
                                            onPostsMutated(
                                                posts.map { p ->
                                                    if (p.id == post.id) p.copy(pollCounts = updatedCounts) else p
                                                }
                                            )
                                        }.onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "Vote impossible.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                onOpenComments = { activeDebatePost = post },
                                onShare = { sharePost(post) },
                                onOpenLinkedWork = { work -> onOpenWork(work) },
                                onDownloadLinkedWork = { work -> openQuickDownloadForWork(work) },
                                onOpenActionUrl = { url -> openSafeExternalUrl(url) }
                            )
                        }
                    }
                }
            }
        } else {
            // Onglet Suggestions & Demandes d'animés
            Button(
                onClick = { showNewRequestDialog = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.textOnAccent
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = CineFlowIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Proposer un animé ou une idée",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val reqFilters = listOf<Pair<AnimeRequestCategory?, String>>(
                null to "Tout",
                AnimeRequestCategory.ANIME to "Animés demandés",
                AnimeRequestCategory.FEATURE to "Idées App",
                AnimeRequestCategory.OTHER to "Autre"
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                items(reqFilters) { (cat, label) ->
                    val selected = requestCategoryFilter == cat
                    Surface(
                        onClick = { requestCategoryFilter = cat },
                        color = if (selected) theme.accent.copy(alpha = 0.22f) else theme.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(
                            1.dp,
                            if (selected) theme.accent else borderCol,
                            RoundedCornerShape(10.dp)
                        )
                    ) {
                        Text(
                            text = label,
                            color = if (selected) theme.textOnBg else mutedOnSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            if (isLoading && requests.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = theme.gold)
                }
            } else if (filteredRequests.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Aucune suggestion pour l'instant. Soyez le premier à en poster une !",
                        color = mutedOnBg,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 26.dp)
                ) {
                    items(filteredRequests, key = { "req_${it.id}" }) { req ->
                        val isUpvoted = req.id in upvotedRequestIds
                        val statusColor = when (req.status) {
                            AnimeRequestStatus.ADDED -> Color(0xFF34D399)
                            AnimeRequestStatus.PLANNED -> Color(0xFF38BDF8)
                            AnimeRequestStatus.REJECTED -> Color(0xFFF87171)
                            AnimeRequestStatus.PENDING -> Color(0xFFFBBF24)
                        }
                        Surface(
                            color = theme.surface,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Surface(
                                    onClick = {
                                        triggerHaptic()
                                        scope.launch {
                                            runCatching {
                                                SocialRepository.toggleRequestUpvote(context, req.id)
                                            }.onSuccess { (upvoted, count) ->
                                                upvotedRequestIds = if (upvoted) {
                                                    upvotedRequestIds + req.id
                                                } else {
                                                    upvotedRequestIds - req.id
                                                }
                                                onRequestsMutated(
                                                    requests.map { item ->
                                                        if (item.id == req.id) item.copy(upvoteCount = count) else item
                                                    }
                                                )
                                            }.onFailure { err ->
                                                Toast.makeText(
                                                    context,
                                                    err.localizedMessage ?: "Vote impossible.",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    },
                                    color = if (isUpvoted) theme.accent.copy(alpha = 0.27f) else theme.surfaceMuted,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.border(
                                        1.dp,
                                        if (isUpvoted) theme.gold else borderCol,
                                        RoundedCornerShape(12.dp)
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = CineFlowIcons.ThumbUp,
                                            contentDescription = "Soutenir",
                                            tint = if (isUpvoted) theme.gold else mutedOnSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = "${req.upvoteCount}",
                                            color = if (isUpvoted) theme.textOnSurface else mutedOnSurface,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            color = theme.surfaceMuted,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = req.category.label,
                                                color = mutedOnSurface,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                        Surface(
                                            color = statusColor.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = req.status.label,
                                                color = statusColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = req.title,
                                        color = theme.textOnSurface,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    if (req.details.isNotBlank()) {
                                        Text(
                                            text = req.details,
                                            color = mutedOnSurface,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    }

                                    if (req.adminNote.isNotBlank()) {
                                        Surface(
                                            color = theme.surfaceMuted,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .border(1.dp, theme.accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                        ) {
                                            Text(
                                                text = "Admin : ${req.adminNote}",
                                                color = theme.gold,
                                                fontSize = 11.sp,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "${req.visitorLabel} · ${formatCommunityDate(req.createdAt)}",
                                        color = subtleOnSurface,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isHydratingDownloadWork) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x88000000)),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = theme.gold)
        }
    }

    activeDebatePost?.let { post ->
        SocialDebateDialog(
            post = post,
            visitorLabel = visitorIdentity.visitorLabel,
            onDismiss = { activeDebatePost = null },
            onCommentPosted = {
                val updatedPosts = posts.map { item ->
                    if (item.id == post.id) item.copy(commentCount = item.commentCount + 1) else item
                }
                onPostsMutated(updatedPosts)
                activeDebatePost = updatedPosts.firstOrNull { it.id == post.id }
            }
        )
    }

    if (showPseudoDialog) {
        EditPseudoDialog(
            currentLabel = visitorIdentity.visitorLabel,
            onDismiss = { showPseudoDialog = false },
            onSaved = { updated ->
                onIdentityChanged(updated)
                showPseudoDialog = false
                Toast.makeText(context, "Pseudo mis à jour : ${updated.visitorLabel}", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showNewRequestDialog) {
        CreateAnimeRequestDialog(
            visitorLabel = visitorIdentity.visitorLabel,
            onDismiss = { showNewRequestDialog = false },
            onCreated = { created ->
                upvotedRequestIds = upvotedRequestIds + created.id
                onRequestsMutated(listOf(created) + requests)
                showNewRequestDialog = false
                Toast.makeText(context, "Suggestion publiée !", Toast.LENGTH_SHORT).show()
            }
        )
    }

    quickDownloadWork?.let { work ->
        QuickDownloadSeasonDialog(
            work = work,
            onDismiss = { quickDownloadWork = null },
            onStartDownload = { episodes, lang, quality ->
                onDownloadSeason(work, episodes, lang, quality)
                quickDownloadWork = null
            }
        )
    }

    if (showSupportDialog) {
        SupportCreatorDialog(
            config = monetizationConfig,
            onDismiss = { showSupportDialog = false }
        )
    }
}

@Composable
private fun SocialPostCard(
    post: SocialPost,
    linkedWork: GroupedWork?,
    isLiked: Boolean,
    votedOption: Int?,
    isActiveVideo: Boolean,
    onToggleLike: () -> Unit,
    onVoteOption: (Int) -> Unit,
    onOpenComments: () -> Unit,
    onShare: () -> Unit,
    onOpenLinkedWork: (GroupedWork) -> Unit,
    onDownloadLinkedWork: (GroupedWork) -> Unit,
    onOpenActionUrl: (String) -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)
    val accent = postTypeAccent(post.postType)
    val typeIcon = when (post.postType) {
        SocialPostType.ANNOUNCEMENT -> CineFlowIcons.Campaign
        SocialPostType.ANIME_RELEASE -> CineFlowIcons.Movie
        SocialPostType.POLL -> CineFlowIcons.Poll
        SocialPostType.QUIZ -> CineFlowIcons.Quiz
        SocialPostType.VIDEO -> CineFlowIcons.Videocam
        SocialPostType.SUGGESTION -> CineFlowIcons.Lightbulb
    }

    Surface(
        color = theme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (post.pinned) accent.copy(alpha = 0.55f) else borderCol,
                RoundedCornerShape(16.dp)
            )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // En-tête badge type + épinglé + auteur + date
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = accent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = typeIcon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = post.postType.label.uppercase(),
                                color = accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }

                    if (post.pinned) {
                        Surface(
                            color = Color(0x28FBBF24),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = CineFlowIcons.PushPin,
                                    contentDescription = "Épinglé",
                                    tint = Color(0xFFFBBF24),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "Épinglé",
                                    color = Color(0xFFFDE68A),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Text(
                    text = formatCommunityDate(post.createdAt),
                    color = subtleOnSurface,
                    fontSize = 10.sp
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = CineFlowIcons.Shield,
                    contentDescription = null,
                    tint = theme.gold,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = post.authorName,
                    color = theme.gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = post.title,
                color = theme.textOnSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 21.sp
            )

            if (post.content.isNotBlank()) {
                Text(
                    text = post.content,
                    color = mutedOnSurface,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            }

            // Vidéo externe auto-play (MP4, Catbox, Streamable, YouTube, Dropbox...)
            if (post.videoUrl.isNotBlank()) {
                val thumb = post.imageUrl.ifBlank { linkedWork?.posterUrl.orEmpty() }
                SocialFeedVideoPlayer(
                    title = post.title,
                    videoUrl = post.videoUrl,
                    thumbnailUrl = thumb,
                    isActiveOnScreen = isActiveVideo
                )
            } else if (post.imageUrl.isNotBlank()) {
                AsyncImage(
                    model = post.imageUrl,
                    contentDescription = post.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 230.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceMuted)
                )
            }

            // Bloc Sondage ou Quiz interactif
            if ((post.postType == SocialPostType.POLL || post.postType == SocialPostType.QUIZ) &&
                post.pollOptions.isNotEmpty()
            ) {
                val isQuiz = post.postType == SocialPostType.QUIZ
                val hasVoted = votedOption != null
                val totalVotes = post.totalVotes.coerceAtLeast(if (hasVoted) 1 else 0)

                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    post.pollOptions.forEachIndexed { idx, optionLabel ->
                        val count = post.pollCounts.getOrElse(idx) { 0 }
                        val ratio = if (hasVoted && totalVotes > 0) count.toFloat() / totalVotes.toFloat() else 0f
                        val animRatio by animateFloatAsState(
                            targetValue = ratio,
                            animationSpec = tween(450),
                            label = "pollBar"
                        )
                        val isChosen = votedOption == idx
                        val isCorrect = isQuiz && post.quizCorrectIndex == idx

                        val borderColor = when {
                            hasVoted && isQuiz && isCorrect -> Color(0xFF10B981)
                            hasVoted && isQuiz && isChosen && !isCorrect -> Color(0xFFEF4444)
                            isChosen -> accent
                            else -> borderCol
                        }
                        val fillColor = when {
                            hasVoted && isQuiz && isCorrect -> Color(0x3310B981)
                            hasVoted && isQuiz && isChosen && !isCorrect -> Color(0x33EF4444)
                            isChosen -> accent.copy(alpha = 0.25f)
                            else -> Color(0x2294A3B8)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(theme.surfaceMuted)
                                .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                                .clickable(enabled = !hasVoted) { onVoteOption(idx) }
                        ) {
                            if (hasVoted && animRatio > 0f) {
                                Box(modifier = Modifier.matchParentSize()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(animRatio)
                                            .background(fillColor)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = buildString {
                                        if (hasVoted && isQuiz && isCorrect) append("✓ ")
                                        else if (hasVoted && isQuiz && isChosen && !isCorrect) append("✕ ")
                                        append(optionLabel)
                                    },
                                    color = theme.textOnSurface,
                                    fontSize = 13.sp,
                                    fontWeight = if (isChosen || (hasVoted && isCorrect)) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                if (hasVoted) {
                                    val pct = (ratio * 100f).toInt()
                                    Text(
                                        text = "$pct% ($count)",
                                        color = if (isChosen || (isQuiz && isCorrect)) theme.textOnSurface else mutedOnSurface,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (hasVoted) {
                                "$totalVotes vote(s)"
                            } else if (isQuiz) {
                                "Touchez une réponse pour découvrir le résultat"
                            } else {
                                "Touchez un choix pour voter (${post.totalVotes} vote(s))"
                            },
                            color = subtleOnSurface,
                            fontSize = 11.sp
                        )
                        if (hasVoted && isQuiz) {
                            val won = votedOption == post.quizCorrectIndex
                            Text(
                                text = if (won) "Bonne réponse !" else "Raté !",
                                color = if (won) Color(0xFF34D399) else Color(0xFFFCA5A5),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }

                    if (hasVoted && isQuiz && post.quizExplanation.isNotBlank()) {
                        Surface(
                            color = theme.surfaceMuted,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, Color(0x44F59E0B), RoundedCornerShape(10.dp))
                        ) {
                            Text(
                                text = post.quizExplanation,
                                color = Color(0xFFFDE68A),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            // Animé lié + Boutons Regarder / Télécharger
            if (linkedWork != null) {
                Surface(
                    color = theme.surfaceMuted,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (linkedWork.posterUrl.isNotBlank()) {
                                AsyncImage(
                                    model = linkedWork.posterUrl,
                                    contentDescription = linkedWork.titreSerie,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 48.dp, height = 66.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(theme.surface)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = linkedWork.titreSerie,
                                    color = theme.textOnSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildList {
                                    if (linkedWork.releaseYear > 1900) add("${linkedWork.releaseYear}")
                                    if (linkedWork.cachedEpisodesCount > 0) add("${linkedWork.cachedEpisodesCount} ép.")
                                }.joinToString(" · ")
                                if (sub.isNotBlank()) {
                                    Text(sub, color = mutedOnSurface, fontSize = 11.sp)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onOpenLinkedWork(linkedWork) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = theme.accent,
                                    contentColor = theme.textOnAccent
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Regarder", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            if (post.allowDownloadButton) {
                                OutlinedButton(
                                    onClick = { onDownloadLinkedWork(linkedWork) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = CineFlowIcons.Download,
                                        contentDescription = null,
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Télécharger",
                                        color = theme.textOnSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (post.linkedWorkTitle.isNotBlank()) {
                Surface(
                    color = theme.surfaceMuted,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                ) {
                    Text(
                        text = "Animé annoncé : ${post.linkedWorkTitle}",
                        color = Color(0xFF38BDF8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Bouton d'action personnalisé (lien externe sécurisé)
            if (post.actionUrl.isNotBlank()) {
                OutlinedButton(
                    onClick = { onOpenActionUrl(post.actionUrl) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = CineFlowIcons.OpenInNew,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = post.actionLabel.ifBlank { "Ouvrir le lien" },
                        color = theme.textOnSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            HorizontalDivider(color = borderCol)

            // Barre d'interactions (Like, Débattre, Partager)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onToggleLike,
                    color = if (isLiked) theme.accent.copy(alpha = 0.24f) else theme.surfaceMuted,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(
                            1.dp,
                            if (isLiked) theme.gold else borderCol,
                            RoundedCornerShape(10.dp)
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isLiked) CineFlowIcons.Favorite else CineFlowIcons.FavoriteBorder,
                            contentDescription = "J'aime",
                            tint = if (isLiked) theme.gold else mutedOnSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "${post.likeCount}",
                            color = if (isLiked) theme.textOnSurface else mutedOnSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    onClick = onOpenComments,
                    color = theme.surfaceMuted,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Comment,
                            contentDescription = "Débattre",
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Débattre (${post.commentCount})",
                            color = theme.textOnSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    onClick = onShare,
                    color = theme.surfaceMuted,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = CineFlowIcons.Share,
                            contentDescription = "Partager",
                            tint = mutedOnSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SocialDebateDialog(
    post: SocialPost,
    visitorLabel: String,
    onDismiss: () -> Unit,
    onCommentPosted: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var comments by remember(post.id) { mutableStateOf<List<SocialComment>>(emptyList()) }
    var isLoading by remember(post.id) { mutableStateOf(true) }
    var draft by remember(post.id) { mutableStateOf("") }
    var replyToLabel by remember(post.id) { mutableStateOf("") }
    var isPosting by remember(post.id) { mutableStateOf(false) }
    var errorMsg by remember(post.id) { mutableStateOf<String?>(null) }
    var showFirstCommentExpiryWarning by remember { mutableStateOf(false) }

    fun submitComment() {
        if (isPosting || draft.trim().isEmpty()) return
        scope.launch {
            isPosting = true
            errorMsg = null
            runCatching {
                SocialRepository.addPostComment(
                    context = context,
                    postId = post.id,
                    content = draft,
                    replyToLabel = replyToLabel
                )
            }.onSuccess { created ->
                comments = listOf(created) + comments
                draft = ""
                replyToLabel = ""
                onCommentPosted()
            }.onFailure { err ->
                errorMsg = err.localizedMessage ?: "Envoi impossible."
            }
            isPosting = false
        }
    }

    LaunchedEffect(post.id) {
        isLoading = true
        errorMsg = null
        runCatching {
            SocialRepository.fetchPostComments(context, post.id)
        }.onSuccess {
            comments = it
        }.onFailure { err ->
            errorMsg = err.localizedMessage ?: "Impossible de charger les commentaires."
        }
        isLoading = false
    }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)
    val subtleOnSurface = theme.textOnSurface.copy(alpha = 0.65f)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .border(1.dp, borderCol, RoundedCornerShape(20.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Débat · ${comments.size} avis",
                            color = theme.textOnSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = post.title,
                            color = mutedOnSurface,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Fermer", tint = mutedOnSurface)
                    }
                }

                Spacer(Modifier.height(10.dp))

                if (replyToLabel.isNotBlank()) {
                    Surface(
                        color = theme.surfaceMuted,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "En réponse à $replyToLabel",
                                color = theme.gold,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Annuler réponse",
                                tint = mutedOnSurface,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { replyToLabel = "" }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 1000) draft = it },
                    enabled = !isPosting,
                    minLines = 2,
                    maxLines = 3,
                    placeholder = {
                        Text("Participer en tant que $visitorLabel…", color = subtleOnSurface, fontSize = 12.sp)
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${draft.length}/1000", color = subtleOnSurface, fontSize = 10.sp)
                    Button(
                        enabled = !isPosting && draft.trim().isNotEmpty(),
                        onClick = {
                            if (!VisitorIdentityManager.hasSeenSocialCommentExpiryNotice(context)) {
                                showFirstCommentExpiryWarning = true
                            } else {
                                submitComment()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        if (isPosting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = theme.textOnAccent
                            )
                        } else {
                            Icon(
                                imageVector = CineFlowIcons.Send,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                        Text("Envoyer", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(errorMsg.orEmpty(), color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }

                Spacer(Modifier.height(10.dp))

                if (isLoading && comments.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = theme.gold, modifier = Modifier.size(22.dp))
                    }
                } else if (comments.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Lancez le débat avec un premier avis !", color = mutedOnSurface, fontSize = 12.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(comments, key = { it.id }) { comment ->
                            Surface(
                                color = theme.surfaceMuted,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                            ) {
                                Column(
                                    modifier = Modifier.padding(11.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = comment.visitorLabel,
                                            color = theme.gold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = listOf(
                                                    formatCommunityDate(comment.createdAt),
                                                    formatRemainingExpiryLabel(comment.createdAt, comment.expiresAt)
                                                ).filter { it.isNotBlank() }.joinToString(" · "),
                                                color = subtleOnSurface,
                                                fontSize = 10.sp
                                            )
                                            Text(
                                                text = "Répondre",
                                                color = Color(0xFF38BDF8),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clickable {
                                                    replyToLabel = comment.visitorLabel
                                                }
                                            )
                                        }
                                    }

                                    if (comment.replyToLabel.isNotBlank()) {
                                        Text(
                                            text = "↳ En réponse à ${comment.replyToLabel}",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 10.sp
                                        )
                                    }

                                    Text(
                                        text = comment.content,
                                        color = theme.textOnSurface,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )

                                    if (comment.adminReply.isNotBlank()) {
                                        Surface(
                                            color = theme.surface,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 4.dp)
                                                .border(1.dp, theme.gold.copy(alpha = 0.40f), RoundedCornerShape(8.dp))
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text(
                                                    text = "Réponse Administrateur",
                                                    color = theme.gold,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = comment.adminReply,
                                                    color = theme.textOnSurface,
                                                    fontSize = 11.sp,
                                                    lineHeight = 16.sp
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
        }
    }

    if (showFirstCommentExpiryWarning) {
        AlertDialog(
            onDismissRequest = { showFirstCommentExpiryWarning = false },
            containerColor = theme.surface,
            titleContentColor = theme.textOnSurface,
            textContentColor = mutedOnSurface,
            title = {
                Text(
                    text = "Commentaires éphémères (10 jours)",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Pour garder l’espace Social fluide sans saturer la base de données, tous les commentaires expirent et sont automatiquement effacés après 10 jours.\n\nCet avertissement ne s’affiche que pour votre premier commentaire dans le Social.",
                    color = mutedOnSurface,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        VisitorIdentityManager.markSocialCommentExpiryNoticeSeen(context)
                        showFirstCommentExpiryWarning = false
                        submitComment()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accent,
                        contentColor = theme.textOnAccent
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Compris, publier", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showFirstCommentExpiryWarning = false }) {
                    Text("Annuler", color = mutedOnSurface)
                }
            }
        )
    }
}

@Composable
private fun EditPseudoDialog(
    currentLabel: String,
    onDismiss: () -> Unit,
    onSaved: (VisitorIdentity) -> Unit
) {
    val context = LocalContext.current
    var draft by remember(currentLabel) { mutableStateOf(currentLabel) }
    var error by remember { mutableStateOf<String?>(null) }
    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.surface,
        titleContentColor = theme.textOnSurface,
        textContentColor = mutedOnSurface,
        title = { Text("Votre pseudo communauté", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Ce nom apparaît dans vos commentaires, débats et suggestions (sans compte requis).",
                    color = mutedOnSurface,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 30) { draft = it; error = null } },
                    singleLine = true,
                    label = { Text("Pseudo (3 à 30 caractères)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!error.isNullOrBlank()) {
                    Text(error.orEmpty(), color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    runCatching {
                        VisitorIdentityManager.updateVisitorLabel(context, draft)
                    }.onSuccess(onSaved).onFailure { err ->
                        error = err.localizedMessage ?: "Pseudo invalide."
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = theme.accent,
                    contentColor = theme.textOnAccent
                )
            ) {
                Text("Enregistrer", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annuler", color = mutedOnSurface)
            }
        }
    )
}

@Composable
private fun CreateAnimeRequestDialog(
    visitorLabel: String,
    onDismiss: () -> Unit,
    onCreated: (AnimeRequest) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(AnimeRequestCategory.ANIME) }
    var details by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)

    Dialog(onDismissRequest = { if (!isSubmitting) onDismiss() }) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, borderCol, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Nouvelle suggestion",
                    color = theme.textOnSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Publiée en tant que $visitorLabel",
                    color = mutedOnSurface,
                    fontSize = 11.sp
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnimeRequestCategory.entries.forEach { cat ->
                        val active = category == cat
                        Surface(
                            onClick = { if (!isSubmitting) category = cat },
                            color = if (active) theme.accent else theme.surfaceMuted,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.border(
                                1.dp,
                                if (active) theme.accent else borderCol,
                                RoundedCornerShape(8.dp)
                            )
                        ) {
                            Text(
                                text = cat.label,
                                color = if (active) theme.textOnAccent else theme.textOnSurface,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 150) title = it },
                    enabled = !isSubmitting,
                    singleLine = true,
                    label = {
                        Text(
                            if (category == AnimeRequestCategory.ANIME) "Nom de l'animé souhaité"
                            else "Titre de l'idée"
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = details,
                    onValueChange = { if (it.length <= 600) details = it },
                    enabled = !isSubmitting,
                    minLines = 2,
                    maxLines = 4,
                    label = { Text("Précisions (VF/VOSTFR, saisons, détails…)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = theme.accent,
                        unfocusedBorderColor = borderCol,
                        focusedTextColor = theme.textOnSurface,
                        unfocusedTextColor = theme.textOnSurface
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg.orEmpty(), color = Color(0xFFFCA5A5), fontSize = 11.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(enabled = !isSubmitting, onClick = onDismiss) {
                        Text("Annuler", color = mutedOnSurface)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !isSubmitting && title.trim().length >= 2,
                        onClick = {
                            scope.launch {
                                isSubmitting = true
                                errorMsg = null
                                runCatching {
                                    SocialRepository.createAnimeRequest(context, title, category, details)
                                }.onSuccess { created ->
                                    isSubmitting = false
                                    onCreated(created)
                                }.onFailure { err ->
                                    isSubmitting = false
                                    errorMsg = err.localizedMessage ?: "Échec de l'envoi."
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        )
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = theme.textOnAccent
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("Publier", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickDownloadSeasonDialog(
    work: GroupedWork,
    onDismiss: () -> Unit,
    onStartDownload: (List<GroupedEpisode>, LangueCode, DownloadQuality) -> Unit
) {
    val seasons = remember(work) { work.episodes.map { it.saison }.distinct().sorted() }
    var selectedSeason by remember(work) { mutableIntStateOf(seasons.firstOrNull() ?: 1) }
    var selectedLang by remember { mutableStateOf(LangueCode.VOSTFR) }
    var selectedQuality by remember { mutableStateOf(DownloadQuality.AUTO) }

    val seasonEpisodes = remember(work, selectedSeason) {
        work.episodes.filter { it.saison == selectedSeason }
    }

    val theme = LocalAnimstreamTheme.current
    val borderCol = theme.textOnSurface.copy(alpha = 0.16f)
    val mutedOnSurface = theme.textOnSurface.copy(alpha = 0.78f)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.surface,
        titleContentColor = theme.textOnSurface,
        textContentColor = mutedOnSurface,
        title = {
            Text(
                text = "Télécharger · ${work.titreSerie}",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (seasonEpisodes.isEmpty()) {
                    Text(
                        text = "Aucun épisode détecté directement. Ouvrez la fiche de l'animé pour choisir un épisode.",
                        color = mutedOnSurface,
                        fontSize = 12.sp
                    )
                } else {
                    Text("Saison :", color = mutedOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(seasons) { s ->
                            val active = selectedSeason == s
                            Surface(
                                onClick = { selectedSeason = s },
                                color = if (active) theme.accent else theme.surfaceMuted,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) theme.accent else borderCol,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = "Saison $s",
                                    color = if (active) theme.textOnAccent else theme.textOnSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Text("Langue :", color = mutedOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(LangueCode.VOSTFR, LangueCode.VF).forEach { lang ->
                            val active = selectedLang == lang
                            Surface(
                                onClick = { selectedLang = lang },
                                color = if (active) theme.accent else theme.surfaceMuted,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) theme.accent else borderCol,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = lang.label,
                                    color = if (active) theme.textOnAccent else theme.textOnSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Text("Qualité :", color = mutedOnSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(DownloadQuality.entries) { q ->
                            val active = selectedQuality == q
                            Surface(
                                onClick = { selectedQuality = q },
                                color = if (active) theme.accent else theme.surfaceMuted,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.border(
                                    1.dp,
                                    if (active) theme.accent else borderCol,
                                    RoundedCornerShape(8.dp)
                                )
                            ) {
                                Text(
                                    text = q.label,
                                    color = if (active) theme.textOnAccent else theme.textOnSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = "${seasonEpisodes.size} épisode(s) dans la Saison $selectedSeason",
                        color = Color(0xFF34D399),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            if (seasonEpisodes.isNotEmpty()) {
                Button(
                    onClick = { onStartDownload(seasonEpisodes, selectedLang, selectedQuality) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = theme.accent,
                        contentColor = theme.textOnAccent
                    )
                ) {
                    Text("Télécharger (${seasonEpisodes.size})", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Fermer", color = mutedOnSurface)
            }
        }
    )
}
