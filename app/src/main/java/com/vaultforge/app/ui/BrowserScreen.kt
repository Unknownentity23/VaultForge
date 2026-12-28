package com.vaultforge.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.vaultforge.app.data.FilterType
import com.vaultforge.app.data.MediaEntry
import com.vaultforge.app.data.VaultPrefs
import com.vaultforge.app.data.WatchProgress
import java.io.File
import java.util.Locale

private val NetflixBlack = Color(0xFF0A0A0D)
private val NetflixSurface = Color(0xFF14151B)
private val NetflixCard = Color(0xFF1B1D26)
private val NetflixRed = Color(0xFFE50914)
private val NetflixGreen = Color(0xFF46D369)

private enum class VaultTab { HOME, LIBRARY }

private data class MediaRail(
    val title: String,
    val entries: List<MediaEntry>,
    val filterType: FilterType? = null,
    val filterValue: String? = null
)

@Composable
fun BrowserScreen(
    entries: List<MediaEntry>,
    isScanning: Boolean,
    prefs: VaultPrefs,
    prefsRevision: Int,
    statusMessage: String?,
    onClearStatus: () -> Unit,
    onRefresh: () -> Unit,
    onPickFolder: () -> Unit,
    onAddManualFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRunNoMediaSweep: () -> Unit,
    onToggleSecureScreen: (Boolean) -> Unit,
    onLockNow: () -> Unit,
    onPrefsMutated: () -> Unit,
    onPlay: (MediaEntry, Boolean) -> Unit
) {
    val context = LocalContext.current
    val imageLoader = remember(context) {
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
    }

    var currentTab by remember { mutableStateOf(VaultTab.HOME) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilterType by remember { mutableStateOf(FilterType.ALL) }
    var activeFilterValue by remember { mutableStateOf<String?>(null) }
    var onlyMyListInLibrary by remember { mutableStateOf(false) }

    var selectedEntry by remember { mutableStateOf<MediaEntry?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var heroOffset by remember { mutableIntStateOf(0) }

    // Reactive snapshots tied to prefsRevision
    val myListSet = remember(prefsRevision) { prefs.myList }
    val progressMap = remember(entries, prefsRevision) {
        entries.associate { it.videoPath to prefs.getWatchProgress(it.videoPath) }
    }

    val continueWatching = remember(entries, progressMap) {
        entries
            .mapNotNull { entry ->
                val p = progressMap[entry.videoPath]
                if (p != null && p.isInProgress) entry to p else null
            }
            .sortedByDescending { it.second.lastWatchedAt }
    }

    val myListEntries = remember(entries, myListSet) {
        entries.filter { it.videoPath in myListSet }
    }

    val heroCandidates = remember(entries) {
        val withArt = entries.filter { it.backdropPath != null || it.posterPath != null }
        if (withArt.isNotEmpty()) withArt else entries
    }
    val heroEntry = remember(heroCandidates, heroOffset) {
        if (heroCandidates.isEmpty()) null else heroCandidates[heroOffset % heroCandidates.size]
    }

    // Auto-generated Netflix rails from .nfo metadata
    val dynamicRails = remember(entries) {
        val rails = mutableListOf<MediaRail>()

        if (entries.isNotEmpty()) {
            rails.add(MediaRail("Recently Added", entries.take(18)))
        }

        val topStudios = entries
            .filter { it.studio.isNotBlank() }
            .groupBy { it.studio }
            .entries
            .sortedByDescending { it.value.size }
            .take(4)

        topStudios.forEach { (studio, list) ->
            if (list.size >= 2) {
                rails.add(MediaRail("Studio • $studio", list.take(18), FilterType.STUDIO, studio))
            }
        }

        val topPerformers = entries
            .flatMap { entry -> entry.performers.map { it to entry } }
            .groupBy({ it.first }, { it.second })
            .entries
            .sortedByDescending { it.value.size }
            .take(4)

        topPerformers.forEach { (performer, list) ->
            if (list.size >= 2) {
                rails.add(MediaRail("Featuring $performer", list.distinctBy { it.id }.take(18), FilterType.PERFORMER, performer))
            }
        }

        val topTags = entries
            .flatMap { entry -> entry.allLabels.map { it to entry } }
            .groupBy({ it.first }, { it.second })
            .entries
            .sortedByDescending { it.value.size }
            .take(4)

        topTags.forEach { (tag, list) ->
            if (list.size >= 2) {
                rails.add(MediaRail(tag, list.distinctBy { it.id }.take(18), FilterType.TAG, tag))
            }
        }

        rails
    }

    fun jumpToLibraryFilter(type: FilterType, value: String?) {
        onlyMyListInLibrary = false
        activeFilterType = type
        activeFilterValue = value
        searchQuery = ""
        currentTab = VaultTab.LIBRARY
    }

    Scaffold(
        containerColor = NetflixBlack,
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xEE0D0E12),
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = currentTab == VaultTab.HOME,
                    onClick = { currentTab = VaultTab.HOME },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home", fontSize = 11.sp) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.White,
                        selectedTextColor = Color.White,
                        unselectedIconColor = Color(0xFF777C8C),
                        unselectedTextColor = Color(0xFF777C8C),
                        indicatorColor = Color(0x33E50914)
                    )
                )
                NavigationBarItem(
                    selected = currentTab == VaultTab.LIBRARY && !onlyMyListInLibrary,
                    onClick = {
                        onlyMyListInLibrary = false
                        currentTab = VaultTab.LIBRARY
                    },
                    icon = { Icon(Icons.Default.Search, contentDescription = "Library") },
                    label = { Text("Search & Library", fontSize = 11.sp) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.White,
                        selectedTextColor = Color.White,
                        unselectedIconColor = Color(0xFF777C8C),
                        unselectedTextColor = Color(0xFF777C8C),
                        indicatorColor = Color(0x33E50914)
                    )
                )
                NavigationBarItem(
                    selected = currentTab == VaultTab.LIBRARY && onlyMyListInLibrary,
                    onClick = {
                        onlyMyListInLibrary = true
                        activeFilterType = FilterType.ALL
                        activeFilterValue = null
                        currentTab = VaultTab.LIBRARY
                    },
                    icon = { Icon(Icons.Default.Bookmark, contentDescription = "My List") },
                    label = { Text("My List (${myListEntries.size})", fontSize = 11.sp) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.White,
                        selectedTextColor = Color.White,
                        unselectedIconColor = Color(0xFF777C8C),
                        unselectedTextColor = Color(0xFF777C8C),
                        indicatorColor = Color(0x33E50914)
                    )
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            when {
                isScanning -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = NetflixRed)
                        Spacer(Modifier.height(14.dp))
                        Text("Building your Vault catalog...", color = Color(0xFFB4B9C9), fontSize = 14.sp)
                    }
                }

                prefs.vaultFolders.isEmpty() -> {
                    EmptyVaultState(
                        onPickFolder = onPickFolder,
                        onOpenSettings = { showSettings = true }
                    )
                }

                currentTab == VaultTab.HOME -> {
                    NetflixHomeContent(
                        heroEntry = heroEntry,
                        continueWatching = continueWatching,
                        myListEntries = myListEntries,
                        rails = dynamicRails,
                        myListSet = myListSet,
                        progressMap = progressMap,
                        imageLoader = imageLoader,
                        decoyEnabled = prefs.decoyEnabled,
                        onShuffleHero = { heroOffset++ },
                        onToggleMyList = { entry ->
                            prefs.toggleMyList(entry.videoPath)
                            onPrefsMutated()
                        },
                        onPlay = { entry -> onPlay(entry, false) },
                        onOpenDetails = { entry -> selectedEntry = entry },
                        onDismissContinue = { entry ->
                            prefs.clearWatchProgress(entry.videoPath)
                            onPrefsMutated()
                        },
                        onRailHeaderClick = { rail ->
                            if (rail.filterType != null && rail.filterValue != null) {
                                jumpToLibraryFilter(rail.filterType, rail.filterValue)
                            } else {
                                currentTab = VaultTab.LIBRARY
                            }
                        },
                        onRefresh = onRefresh,
                        onLockNow = onLockNow,
                        onOpenSettings = { showSettings = true }
                    )
                }

                else -> {
                    StashLibraryContent(
                        entries = entries,
                        progressMap = progressMap,
                        myListSet = myListSet,
                        onlyMyList = onlyMyListInLibrary,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        activeFilterType = activeFilterType,
                        activeFilterValue = activeFilterValue,
                        onFilterChange = { type, value ->
                            activeFilterType = type
                            activeFilterValue = value
                        },
                        imageLoader = imageLoader,
                        decoyEnabled = prefs.decoyEnabled,
                        onRefresh = onRefresh,
                        onLockNow = onLockNow,
                        onOpenSettings = { showSettings = true },
                        onOpenDetails = { selectedEntry = it }
                    )
                }
            }

            if (statusMessage != null) {
                Surface(
                    color = Color(0xEE1F2330),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                        .clickable { onClearStatus() }
                ) {
                    Text(
                        text = statusMessage,
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }

    selectedEntry?.let { entry ->
        val similar = remember(entry, entries) { findSimilarEntries(entry, entries) }
        val watchProgress = progressMap[entry.videoPath]
        NetflixDetailModal(
            entry = entry,
            watchProgress = watchProgress,
            isInMyList = entry.videoPath in myListSet,
            similarEntries = similar,
            imageLoader = imageLoader,
            onDismiss = { selectedEntry = null },
            onPlay = { fromStart ->
                selectedEntry = null
                onPlay(entry, fromStart)
            },
            onToggleMyList = {
                prefs.toggleMyList(entry.videoPath)
                onPrefsMutated()
            },
            onSelectSimilar = { next -> selectedEntry = next },
            onFilterPerformer = { name ->
                selectedEntry = null
                jumpToLibraryFilter(FilterType.PERFORMER, name)
            },
            onFilterStudio = { studio ->
                selectedEntry = null
                jumpToLibraryFilter(FilterType.STUDIO, studio)
            },
            onFilterTag = { tag ->
                selectedEntry = null
                jumpToLibraryFilter(FilterType.TAG, tag)
            }
        )
    }

    if (showSettings) {
        VaultSettingsDialog(
            prefs = prefs,
            onDismiss = { showSettings = false },
            onPickFolder = onPickFolder,
            onAddManualFolder = onAddManualFolder,
            onRemoveFolder = onRemoveFolder,
            onRunNoMediaSweep = onRunNoMediaSweep,
            onToggleSecureScreen = onToggleSecureScreen
        )
    }
}

@Composable
private fun NetflixHomeContent(
    heroEntry: MediaEntry?,
    continueWatching: List<Pair<MediaEntry, WatchProgress>>,
    myListEntries: List<MediaEntry>,
    rails: List<MediaRail>,
    myListSet: Set<String>,
    progressMap: Map<String, WatchProgress>,
    imageLoader: ImageLoader,
    decoyEnabled: Boolean,
    onShuffleHero: () -> Unit,
    onToggleMyList: (MediaEntry) -> Unit,
    onPlay: (MediaEntry) -> Unit,
    onOpenDetails: (MediaEntry) -> Unit,
    onDismissContinue: (MediaEntry) -> Unit,
    onRailHeaderClick: (MediaRail) -> Unit,
    onRefresh: () -> Unit,
    onLockNow: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val listState = rememberLazyListState()
    val topBarAlpha by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 0.94f
            else (listState.firstVisibleItemScrollOffset / 340f).coerceIn(0f, 0.94f)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 28.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (heroEntry != null) {
                item(key = "hero_${heroEntry.id}") {
                    NetflixHeroBillboard(
                        entry = heroEntry,
                        isInMyList = heroEntry.videoPath in myListSet,
                        watchProgress = progressMap[heroEntry.videoPath],
                        imageLoader = imageLoader,
                        onPlay = { onPlay(heroEntry) },
                        onToggleMyList = { onToggleMyList(heroEntry) },
                        onInfo = { onOpenDetails(heroEntry) },
                        onShuffle = onShuffleHero
                    )
                }
            } else {
                item { Spacer(Modifier.statusBarsPadding().height(72.dp)) }
            }

            if (continueWatching.isNotEmpty()) {
                item(key = "continue_watching") {
                    ContinueWatchingRail(
                        items = continueWatching,
                        imageLoader = imageLoader,
                        onPlay = onPlay,
                        onInfo = onOpenDetails,
                        onDismiss = onDismissContinue
                    )
                }
            }

            if (myListEntries.isNotEmpty()) {
                item(key = "my_list_rail") {
                    PosterCarouselRail(
                        title = "My List",
                        entries = myListEntries,
                        progressMap = progressMap,
                        imageLoader = imageLoader,
                        onHeaderClick = null,
                        onCardClick = onOpenDetails
                    )
                }
            }

            items(rails, key = { it.title }) { rail ->
                PosterCarouselRail(
                    title = rail.title,
                    entries = rail.entries,
                    progressMap = progressMap,
                    imageLoader = imageLoader,
                    onHeaderClick = { onRailHeaderClick(rail) },
                    onCardClick = onOpenDetails
                )
            }
        }

        // Floating transparent top bar that smoothly darkens as you scroll
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = (0.72f + topBarAlpha * 0.28f).coerceAtMost(0.96f)),
                            Color.Black.copy(alpha = topBarAlpha * 0.85f)
                        )
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Text(
                text = "V",
                color = NetflixRed,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "VAULTFORGE",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 2.sp
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, "Rescan", tint = Color.White)
            }
            if (decoyEnabled) {
                IconButton(onClick = onLockNow) {
                    Icon(Icons.Default.Lock, "Lock", tint = Color(0xFFFFB74D))
                }
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, "Settings", tint = Color.White)
            }
        }
    }
}

@Composable
private fun NetflixHeroBillboard(
    entry: MediaEntry,
    isInMyList: Boolean,
    watchProgress: WatchProgress?,
    imageLoader: ImageLoader,
    onPlay: () -> Unit,
    onToggleMyList: () -> Unit,
    onInfo: () -> Unit,
    onShuffle: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(500.dp)
            .clickable { onInfo() }
    ) {
        MediaThumbnailImage(
            imagePath = entry.backdropPath ?: entry.posterPath,
            videoPath = entry.videoPath,
            contentDescription = entry.title,
            imageLoader = imageLoader,
            modifier = Modifier.fillMaxSize()
        )

        // Top subtle scrim
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent))
                )
        )

        // Bottom deep vignette fading cleanly into NetflixBlack
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(310.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.45f to Color(0xBB0A0A0D),
                            0.82f to Color(0xF20A0A0D),
                            1.0f to NetflixBlack
                        )
                    )
                )
        )

        // Subtle shuffle featured pill
        Surface(
            color = Color(0x77000000),
            shape = CircleShape,
            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 56.dp, end = 16.dp)
                .clickable(onClick = onShuffle)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Shuffle, "Next Featured", tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Next Pick", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Bottom centered Netflix info block
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            // Studio / Vault badge line
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("V", color = NetflixRed, fontWeight = FontWeight.Black, fontSize = 14.sp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = (entry.studio.takeIf { it.isNotBlank() } ?: "FEATURED IN VAULT").uppercase(Locale.US),
                    color = Color(0xFFD0D4E0),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.2.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(6.dp))

            Text(
                text = entry.title,
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 32.sp
            )

            Spacer(Modifier.height(8.dp))

            // Classic Netflix dot-separated genre / tag / performer row
            val metaPills = buildList {
                if (entry.year.isNotBlank()) add(entry.year)
                if (entry.rating.isNotBlank()) add("★ ${entry.rating}")
                addAll(entry.performers.take(2))
                addAll(entry.allLabels.take(3))
            }.take(4)

            if (metaPills.isNotEmpty()) {
                Text(
                    text = metaPills.joinToString("  •  "),
                    color = Color(0xFFD6DAE6),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(16.dp))

            // Netflix Hero Action Bar: My List | White Play Button | Info
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleMyList)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Icon(
                        if (isInMyList) Icons.Default.Check else Icons.Default.Add,
                        contentDescription = "My List",
                        tint = if (isInMyList) NetflixGreen else Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text("My List", color = Color(0xFFD0D4E0), fontSize = 11.sp)
                }

                Button(
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 10.dp),
                    modifier = Modifier.height(44.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (watchProgress?.isInProgress == true) "Resume" else "Play",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onInfo)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = "Info",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text("Info", color = Color(0xFFD0D4E0), fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun ContinueWatchingRail(
    items: List<Pair<MediaEntry, WatchProgress>>,
    imageLoader: ImageLoader,
    onPlay: (MediaEntry) -> Unit,
    onInfo: (MediaEntry) -> Unit,
    onDismiss: (MediaEntry) -> Unit
) {
    Column(modifier = Modifier.padding(top = 12.dp)) {
        Text(
            text = "Continue Watching",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items, key = { it.first.id }) { (entry, progress) ->
                Column(
                    modifier = Modifier
                        .width(156.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(NetflixCard)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(104.dp)
                            .clickable { onPlay(entry) }
                    ) {
                        MediaThumbnailImage(
                            imagePath = entry.backdropPath ?: entry.posterPath,
                            videoPath = entry.videoPath,
                            contentDescription = entry.title,
                            imageLoader = imageLoader,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x44000000))
                        )
                        // Center translucent play circle
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .align(Alignment.Center)
                                .clip(CircleShape)
                                .background(Color(0x99000000))
                                .border(1.5.dp, Color.White, CircleShape)
                        ) {
                            Icon(Icons.Default.PlayArrow, "Resume", tint = Color.White, modifier = Modifier.size(26.dp))
                        }

                        // Remaining time label
                        val remainingMs = (progress.durationMs - progress.positionMs).coerceAtLeast(0L)
                        Text(
                            text = "${formatShortDuration(remainingMs)} left",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 6.dp, bottom = 6.dp)
                                .background(Color(0xAA000000), RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }

                    // Signature Netflix red progress bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color(0xFF3A3D4A))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress.fraction)
                                .background(NetflixRed)
                        )
                    }

                    // Bottom control row: Title + Info + Remove
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = entry.title,
                            color = Color(0xFFD6DAE6),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onInfo(entry) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Info, "Details", tint = Color(0xFFB4B9C9), modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { onDismiss(entry) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, "Remove", tint = Color(0xFF7D8292), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterCarouselRail(
    title: String,
    entries: List<MediaEntry>,
    progressMap: Map<String, WatchProgress>,
    imageLoader: ImageLoader,
    onHeaderClick: (() -> Unit)?,
    onCardClick: (MediaEntry) -> Unit
) {
    Column(modifier = Modifier.padding(top = 18.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .let { mod -> if (onHeaderClick != null) mod.clickable(onClick = onHeaderClick) else mod }
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (onHeaderClick != null) {
                Text("Explore", color = Color(0xFF9EA4B4), fontSize = 12.sp)
                Icon(Icons.Default.ChevronRight, null, tint = Color(0xFF9EA4B4), modifier = Modifier.size(18.dp))
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(entries, key = { "${title}_${it.id}" }) { entry ->
                NetflixPosterTile(
                    entry = entry,
                    watchProgress = progressMap[entry.videoPath],
                    imageLoader = imageLoader,
                    width = 116.dp,
                    onClick = { onCardClick(entry) }
                )
            }
        }
    }
}

@Composable
private fun NetflixPosterTile(
    entry: MediaEntry,
    watchProgress: WatchProgress?,
    imageLoader: ImageLoader,
    width: Dp? = null,
    onClick: () -> Unit
) {
    val baseModifier = if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()
    Box(
        modifier = baseModifier
            .aspectRatio(0.68f)
            .clip(RoundedCornerShape(6.dp))
            .background(NetflixCard)
            .clickable(onClick = onClick)
    ) {
        MediaThumbnailImage(
            imagePath = entry.posterPath ?: entry.backdropPath,
            videoPath = entry.videoPath,
            contentDescription = entry.title,
            imageLoader = imageLoader,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle bottom gradient with title for quick scanning
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color(0xE608090C)))
                )
        )

        // Tiny Netflix-style red V emblem in top-left when .nfo metadata is present
        if (entry.nfoPath != null) {
            Text(
                text = "V",
                color = NetflixRed,
                fontWeight = FontWeight.Black,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            Text(
                text = entry.title,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 13.sp
            )
        }

        if (watchProgress?.isInProgress == true) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color(0xAA2B2E38))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(watchProgress.fraction)
                        .background(NetflixRed)
                )
            }
        }
    }
}

@Composable
private fun StashLibraryContent(
    entries: List<MediaEntry>,
    progressMap: Map<String, WatchProgress>,
    myListSet: Set<String>,
    onlyMyList: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    activeFilterType: FilterType,
    activeFilterValue: String?,
    onFilterChange: (FilterType, String?) -> Unit,
    imageLoader: ImageLoader,
    decoyEnabled: Boolean,
    onRefresh: () -> Unit,
    onLockNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDetails: (MediaEntry) -> Unit
) {
    val baseEntries = remember(entries, myListSet, onlyMyList) {
        if (onlyMyList) entries.filter { it.videoPath in myListSet } else entries
    }

    val allPerformers = remember(baseEntries) {
        baseEntries.flatMap { it.performers }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }
    val allStudios = remember(baseEntries) {
        baseEntries.map { it.studio }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }
    val allTags = remember(baseEntries) {
        baseEntries.flatMap { it.allLabels }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }

    val filtered = remember(baseEntries, searchQuery, activeFilterType, activeFilterValue) {
        baseEntries.filter { item ->
            val matchesFilter = when {
                activeFilterValue == null || activeFilterType == FilterType.ALL -> true
                activeFilterType == FilterType.PERFORMER -> activeFilterValue in item.performers
                activeFilterType == FilterType.STUDIO -> item.studio.equals(activeFilterValue, ignoreCase = true)
                activeFilterType == FilterType.TAG -> activeFilterValue in item.allLabels
                else -> true
            }
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.studio.lowercase().contains(q) ||
                item.performers.any { it.lowercase().contains(q) } ||
                item.allLabels.any { it.lowercase().contains(q) }

            matchesFilter && matchesQuery
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NetflixSurface)
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (onlyMyList) "MY LIST" else "LIBRARY",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.5.sp
                )
                Spacer(Modifier.width(8.dp))
                Text("${filtered.size} titles", color = Color(0xFF8C92A4), fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, "Rescan", tint = Color.White)
                }
                if (decoyEnabled) {
                    IconButton(onClick = onLockNow) {
                        Icon(Icons.Default.Lock, "Lock", tint = Color(0xFFFFB74D))
                    }
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, "Settings", tint = Color.White)
                }
            }

            Spacer(Modifier.height(6.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search titles, performers, studios, tags...", color = Color(0xFF7B8090), fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Color(0xFF7B8090)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Default.Close, "Clear", tint = Color.White)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = NetflixRed,
                    unfocusedBorderColor = Color(0xFF282C38),
                    focusedContainerColor = Color(0xFF0C0D12),
                    unfocusedContainerColor = Color(0xFF0C0D12)
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tabs = listOf(
                    FilterType.ALL to "All",
                    FilterType.PERFORMER to "Performers (${allPerformers.size})",
                    FilterType.STUDIO to "Studios (${allStudios.size})",
                    FilterType.TAG to "Tags (${allTags.size})"
                )
                items(tabs) { (type, label) ->
                    FilterChip(
                        selected = activeFilterType == type,
                        onClick = {
                            onFilterChange(type, if (type == FilterType.ALL) null else activeFilterValue)
                        },
                        label = { Text(label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NetflixRed,
                            selectedLabelColor = Color.White,
                            containerColor = Color(0xFF1F222C),
                            labelColor = Color(0xFFB4B9C9)
                        )
                    )
                }
            }

            val subValues = when (activeFilterType) {
                FilterType.PERFORMER -> allPerformers
                FilterType.STUDIO -> allStudios
                FilterType.TAG -> allTags
                FilterType.ALL -> emptyList()
            }
            if (subValues.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(subValues.take(50)) { value ->
                        val selected = activeFilterValue == value
                        AssistChip(
                            onClick = { onFilterChange(activeFilterType, if (selected) null else value) },
                            label = { Text(value, maxLines = 1, fontSize = 12.sp) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = if (selected) Color(0xFF471820) else Color(0xFF1A1D26),
                                labelColor = if (selected) Color(0xFFFF7A82) else Color(0xFFD0D4E0)
                            )
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (onlyMyList) "Your list is empty. Tap '+ My List' on any title." else "No matching titles found.",
                    color = Color(0xFF8C92A4),
                    fontSize = 14.sp
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 115.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered, key = { it.id }) { entry ->
                    NetflixPosterTile(
                        entry = entry,
                        watchProgress = progressMap[entry.videoPath],
                        imageLoader = imageLoader,
                        onClick = { onOpenDetails(entry) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetflixDetailModal(
    entry: MediaEntry,
    watchProgress: WatchProgress?,
    isInMyList: Boolean,
    similarEntries: List<MediaEntry>,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    onPlay: (startFromBeginning: Boolean) -> Unit,
    onToggleMyList: () -> Unit,
    onSelectSimilar: (MediaEntry) -> Unit,
    onFilterPerformer: (String) -> Unit,
    onFilterStudio: (String) -> Unit,
    onFilterTag: (String) -> Unit
) {
    val inProgress = watchProgress?.isInProgress == true

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = NetflixSurface,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f)
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                // 16:9 Netflix backdrop hero
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9.5f)
                        .background(Color.Black)
                        .clickable { onPlay(false) }
                ) {
                    MediaThumbnailImage(
                        imagePath = entry.backdropPath ?: entry.posterPath,
                        videoPath = entry.videoPath,
                        contentDescription = entry.title,
                        imageLoader = imageLoader,
                        modifier = Modifier.fillMaxSize()
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x33000000), Color.Transparent, NetflixSurface)
                                )
                            )
                    )

                    // Play circle in center
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(56.dp)
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(Color(0xAA000000))
                            .border(2.dp, Color.White, CircleShape)
                    ) {
                        Icon(Icons.Default.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(34.dp))
                    }

                    // Close button top-right
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0xAA000000))
                    ) {
                        Icon(Icons.Default.Close, "Close", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }

                Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Text(
                        text = entry.title,
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Black,
                        lineHeight = 27.sp
                    )

                    Spacer(Modifier.height(8.dp))

                    // Netflix Metadata Row: Rating | Year | Duration | Size Badge | Studio
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (entry.rating.isNotBlank()) {
                            Text(
                                text = "★ ${entry.rating}",
                                color = NetflixGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (entry.year.isNotBlank()) {
                            Text(entry.year, color = Color(0xFFB4B9C9), fontSize = 13.sp)
                        }
                        if (watchProgress != null && watchProgress.durationMs > 0L) {
                            Text(formatShortDuration(watchProgress.durationMs), color = Color(0xFFB4B9C9), fontSize = 13.sp)
                        }
                        Surface(
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, Color(0xFF555A6C)),
                            shape = RoundedCornerShape(3.dp)
                        ) {
                            Text(
                                text = formatFileSize(entry.fileSizeBytes),
                                color = Color(0xFFD0D4E0),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Primary crisp white Netflix Play / Resume button
                    Button(
                        onClick = { onPlay(false) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (inProgress) "Resume" else "Play",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Progress indicator right beneath Resume button
                    if (inProgress && watchProgress != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0xFF343846))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(watchProgress.fraction)
                                        .background(NetflixRed)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${formatShortDuration(watchProgress.durationMs - watchProgress.positionMs)} remaining",
                                color = Color(0xFF9EA4B4),
                                fontSize = 11.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Secondary Netflix icon action row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable(onClick = onToggleMyList)
                        ) {
                            Icon(
                                if (isInMyList) Icons.Default.Check else Icons.Default.Add,
                                "My List",
                                tint = if (isInMyList) NetflixGreen else Color.White
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (isInMyList) "In My List" else "My List",
                                color = Color(0xFFB4B9C9),
                                fontSize = 11.sp
                            )
                        }

                        if (inProgress) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable { onPlay(true) }
                            ) {
                                Icon(Icons.Default.Replay, "Start Over", tint = Color.White)
                                Spacer(Modifier.height(2.dp))
                                Text("Start Over", color = Color(0xFFB4B9C9), fontSize = 11.sp)
                            }
                        }

                        if (entry.studio.isNotBlank()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable { onFilterStudio(entry.studio) }
                            ) {
                                Icon(Icons.Default.VideoLibrary, "Studio", tint = Color.White)
                                Spacer(Modifier.height(2.dp))
                                Text(entry.studio.take(14), color = Color(0xFFB4B9C9), fontSize = 11.sp)
                            }
                        }
                    }

                    if (entry.plot.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = entry.plot,
                            color = Color(0xFFDCE0EC),
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                    }

                    if (entry.performers.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text("Starring", color = Color(0xFF8C92A4), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            entry.performers.forEach { performer ->
                                AssistChip(
                                    onClick = { onFilterPerformer(performer) },
                                    label = { Text(performer, color = Color.White, fontSize = 12.sp) },
                                    leadingIcon = { Icon(Icons.Default.Person, null, tint = NetflixRed, modifier = Modifier.size(15.dp)) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = Color(0xFF202430))
                                )
                            }
                        }
                    }

                    if (entry.allLabels.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("Tags & Genres", color = Color(0xFF8C92A4), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            entry.allLabels.forEach { tag ->
                                AssistChip(
                                    onClick = { onFilterTag(tag) },
                                    label = { Text(tag, color = Color(0xFFD0D5E4), fontSize = 12.sp) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = Color(0xFF1C1F2B))
                                )
                            }
                        }
                    }

                    // Classic Netflix "More Like This" 3-column poster section
                    if (similarEntries.isNotEmpty()) {
                        Spacer(Modifier.height(20.dp))
                        HorizontalDivider(color = Color(0xFF262A38))
                        Spacer(Modifier.height(14.dp))

                        Box(
                            modifier = Modifier
                                .width(116.dp)
                                .height(3.dp)
                                .background(NetflixRed)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "More Like This",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(12.dp))

                        similarEntries.chunked(3).forEach { rowItems ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                            ) {
                                rowItems.forEach { sim ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        NetflixPosterTile(
                                            entry = sim,
                                            watchProgress = null,
                                            imageLoader = imageLoader,
                                            onClick = { onSelectSimilar(sim) }
                                        )
                                    }
                                }
                                repeat(3 - rowItems.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(entry.videoPath, color = Color(0xFF5A6072), fontSize = 11.sp)
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun MediaThumbnailImage(
    imagePath: String?,
    videoPath: String,
    contentDescription: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val model = remember(imagePath, videoPath) {
        if (imagePath != null) {
            File(imagePath)
        } else {
            ImageRequest.Builder(context)
                .data(File(videoPath))
                .videoFrameMillis(15_000L)
                .build()
        }
    }

    AsyncImage(
        model = model,
        imageLoader = imageLoader,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
    )
}

@Composable
private fun EmptyVaultState(
    onPickFolder: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("V", color = NetflixRed, fontSize = 60.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your Private Theater Awaits",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Add your MediaForge folder to load .nfo metadata, posters, backdrops, and auto-hide files from Android Gallery.",
            color = Color(0xFF9EA4B4),
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onPickFolder,
            colors = ButtonDefaults.buttonColors(containerColor = NetflixRed),
            shape = RoundedCornerShape(6.dp)
        ) {
            Icon(Icons.Default.Add, null)
            Spacer(Modifier.width(8.dp))
            Text("Add Media Folder", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onOpenSettings) {
            Text("Open Stealth Settings", color = Color(0xFFB4B9C9))
        }
    }
}

@Composable
private fun VaultSettingsDialog(
    prefs: VaultPrefs,
    onDismiss: () -> Unit,
    onPickFolder: () -> Unit,
    onAddManualFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRunNoMediaSweep: () -> Unit,
    onToggleSecureScreen: (Boolean) -> Unit
) {
    var folders by remember { mutableStateOf(prefs.vaultFolders.toList()) }
    var manualPath by remember { mutableStateOf("") }
    var decoyEnabled by remember { mutableStateOf(prefs.decoyEnabled) }
    var pinText by remember { mutableStateOf(prefs.decoyPin) }
    var secureEnabled by remember { mutableStateOf(prefs.secureScreenEnabled) }
    var autoNoMedia by remember { mutableStateOf(prefs.autoNoMediaEnabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151822),
        titleContentColor = Color.White,
        textContentColor = Color(0xFFD0D5E4),
        title = { Text("VaultForge Settings", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Media Folders", color = NetflixRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                folders.forEach { path ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1D2130), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(path, fontSize = 12.sp, color = Color.White, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            onRemoveFolder(path)
                            folders = prefs.vaultFolders.toList()
                        }) {
                            Icon(Icons.Default.Delete, "Remove", tint = Color(0xFFFF6B6B))
                        }
                    }
                }

                Button(
                    onClick = {
                        onDismiss()
                        onPickFolder()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF282D3D)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Folder, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Pick Folder via Storage Picker")
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = manualPath,
                        onValueChange = { manualPath = it },
                        placeholder = { Text("/storage/emulated/0/...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (manualPath.isNotBlank()) {
                                onAddManualFolder(manualPath.trim())
                                folders = prefs.vaultFolders.toList()
                                manualPath = ""
                            }
                        }
                    ) { Text("Add") }
                }

                HorizontalDivider(color = Color(0xFF2A2F40))
                Text("Stealth & Privacy", color = NetflixRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Calculator Decoy Lock", color = Color.White, fontSize = 14.sp)
                        Text("Opens as calculator; type PIN + '=' to unlock", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = decoyEnabled, onCheckedChange = {
                        decoyEnabled = it
                        prefs.decoyEnabled = it
                    })
                }

                if (decoyEnabled) {
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = { value ->
                            val digits = value.filter { it.isDigit() }
                            pinText = digits
                            if (digits.isNotEmpty()) prefs.decoyPin = digits
                        },
                        label = { Text("Secret Unlock PIN") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Hide App Recents Preview", color = Color.White, fontSize = 14.sp)
                        Text("Enables FLAG_SECURE to blank task switcher", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = secureEnabled, onCheckedChange = {
                        secureEnabled = it
                        prefs.secureScreenEnabled = it
                        onToggleSecureScreen(it)
                    })
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-Inject .nomedia", color = Color.White, fontSize = 14.sp)
                        Text("Keeps posters & videos out of Android Gallery", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = autoNoMedia, onCheckedChange = {
                        autoNoMedia = it
                        prefs.autoNoMediaEnabled = it
                    })
                }

                OutlinedButton(
                    onClick = onRunNoMediaSweep,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.VisibilityOff, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Run .nomedia Sweep Now")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = NetflixRed) }
        }
    )
}

private fun findSimilarEntries(target: MediaEntry, all: List<MediaEntry>): List<MediaEntry> {
    val performers = target.performers.toSet()
    val labels = target.allLabels.toSet()

    return all
        .asSequence()
        .filter { it.id != target.id }
        .map { candidate ->
            var score = 0
            score += candidate.performers.count { it in performers } * 4
            if (target.studio.isNotBlank() && candidate.studio.equals(target.studio, ignoreCase = true)) {
                score += 3
            }
            score += candidate.allLabels.count { it in labels }
            candidate to score
        }
        .sortedByDescending { it.second }
        .map { it.first }
        .take(6)
        .toList()
}

private fun formatShortDuration(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(1L)
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

private fun formatFileSize(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    return if (gb >= 1.0) {
        String.format(Locale.US, "%.1f GB", gb)
    } else {
        val mb = (bytes / (1024.0 * 1024.0)).coerceAtLeast(1.0)
        String.format(Locale.US, "%.0f MB", mb)
    }
}
