package com.vaultforge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.vaultforge.app.data.FilterType
import com.vaultforge.app.data.MediaEntry
import com.vaultforge.app.data.VaultPrefs
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BrowserScreen(
    entries: List<MediaEntry>,
    isScanning: Boolean,
    prefs: VaultPrefs,
    statusMessage: String?,
    onClearStatus: () -> Unit,
    onRefresh: () -> Unit,
    onPickFolder: () -> Unit,
    onAddManualFolder: (String) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRunNoMediaSweep: () -> Unit,
    onToggleSecureScreen: (Boolean) -> Unit,
    onLockNow: () -> Unit,
    onPlay: (MediaEntry) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var activeFilterType by remember { mutableStateOf(FilterType.ALL) }
    var activeFilterValue by remember { mutableStateOf<String?>(null) }
    var selectedEntry by remember { mutableStateOf<MediaEntry?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    val allPerformers = remember(entries) {
        entries.flatMap { it.performers }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }
    val allStudios = remember(entries) {
        entries.map { it.studio }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }
    val allTags = remember(entries) {
        entries.flatMap { it.allLabels }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }

    val filteredEntries = remember(entries, searchQuery, activeFilterType, activeFilterValue) {
        entries.filter { item ->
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

    Scaffold(
        containerColor = Color(0xFF0C0D10),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF14161D))
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "VAULTFORGE",
                        color = Color(0xFFE50914),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.5.sp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "${filteredEntries.size} items",
                        color = Color(0xFF8C92A4),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, "Rescan", tint = Color.White)
                    }
                    if (prefs.decoyEnabled) {
                        IconButton(onClick = onLockNow) {
                            Icon(Icons.Default.Lock, "Lock Vault", tint = Color(0xFFFFB74D))
                        }
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, "Settings", tint = Color.White)
                    }
                }

                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search title, performer, studio, tag...", color = Color(0xFF7B8090)) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = Color(0xFF7B8090)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, "Clear", tint = Color.White)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFFE50914),
                        unfocusedBorderColor = Color(0xFF282C38),
                        focusedContainerColor = Color(0xFF0E1016),
                        unfocusedContainerColor = Color(0xFF0E1016)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                // Category tabs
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
                                activeFilterType = type
                                if (type == FilterType.ALL) activeFilterValue = null
                            },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFFE50914),
                                selectedLabelColor = Color.White,
                                containerColor = Color(0xFF1E212B),
                                labelColor = Color(0xFFB4B9C9)
                            )
                        )
                    }
                }

                // Value chips for selected category
                val subValues = when (activeFilterType) {
                    FilterType.PERFORMER -> allPerformers
                    FilterType.STUDIO -> allStudios
                    FilterType.TAG -> allTags
                    FilterType.ALL -> emptyList()
                }
                if (subValues.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(subValues.take(40)) { value ->
                            val selected = activeFilterValue == value
                            AssistChip(
                                onClick = {
                                    activeFilterValue = if (selected) null else value
                                },
                                label = { Text(value, maxLines = 1) },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = if (selected) Color(0xFF3D1920) else Color(0xFF181B24),
                                    labelColor = if (selected) Color(0xFFFF6B73) else Color(0xFFD0D4E0)
                                )
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                isScanning -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Color(0xFFE50914))
                        Spacer(Modifier.height(12.dp))
                        Text("Scanning .nfo metadata & artwork...", color = Color(0xFFB0B5C4))
                    }
                }

                prefs.vaultFolders.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = Color(0xFFE50914),
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "No Vault Folders Added",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Point VaultForge to your MediaForge folders. It reads .nfo metadata, posters, and automatically injects .nomedia files.",
                            color = Color(0xFF9EA4B4),
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = onPickFolder,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914))
                        ) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Add Media Folder")
                        }
                    }
                }

                filteredEntries.isEmpty() -> {
                    Text(
                        "No matching videos found.",
                        color = Color(0xFF8C92A4),
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 155.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredEntries, key = { it.id }) { entry ->
                            MediaPosterCard(
                                entry = entry,
                                onClick = { selectedEntry = entry }
                            )
                        }
                    }
                }
            }

            if (statusMessage != null) {
                Surface(
                    color = Color(0xFF1F2330),
                    shape = RoundedCornerShape(12.dp),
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

    // Detail Modal
    selectedEntry?.let { entry ->
        MediaDetailDialog(
            entry = entry,
            onDismiss = { selectedEntry = null },
            onPlay = {
                selectedEntry = null
                onPlay(entry)
            },
            onFilterPerformer = { name ->
                selectedEntry = null
                activeFilterType = FilterType.PERFORMER
                activeFilterValue = name
            },
            onFilterStudio = { studio ->
                selectedEntry = null
                activeFilterType = FilterType.STUDIO
                activeFilterValue = studio
            },
            onFilterTag = { tag ->
                selectedEntry = null
                activeFilterType = FilterType.TAG
                activeFilterValue = tag
            }
        )
    }

    // Settings Dialog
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
private fun MediaPosterCard(
    entry: MediaEntry,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF161821))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .background(Color(0xFF1E222E))
        ) {
            if (entry.posterPath != null) {
                AsyncImage(
                    model = File(entry.posterPath),
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    Icons.Default.Movie,
                    contentDescription = null,
                    tint = Color(0xFF474E63),
                    modifier = Modifier
                        .size(44.dp)
                        .align(Alignment.Center)
                )
            }

            // Bottom gradient + studio/year badge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xDD0B0C10))
                        )
                    )
            )

            if (entry.year.isNotBlank()) {
                Surface(
                    color = Color(0xCC000000),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = entry.year,
                        color = Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                text = entry.title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = listOf(entry.studio, entry.performers.firstOrNull().orEmpty())
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = Color(0xFF8C92A4),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaDetailDialog(
    entry: MediaEntry,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onFilterPerformer: (String) -> Unit,
    onFilterStudio: (String) -> Unit,
    onFilterTag: (String) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF13151C),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f)
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(Color(0xFF1B1E29))
                ) {
                    if (entry.backdropPath != null) {
                        AsyncImage(
                            model = File(entry.backdropPath),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x44000000), Color(0xFF13151C))
                                )
                            )
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Icon(Icons.Default.Close, "Close", tint = Color.White)
                    }
                }

                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(
                        text = entry.title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(6.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (entry.year.isNotBlank()) {
                            Text(entry.year, color = Color(0xFFA0A6B8), fontSize = 13.sp)
                        }
                        if (entry.rating.isNotBlank()) {
                            Text("★ ${entry.rating}", color = Color(0xFFFFC107), fontSize = 13.sp)
                        }
                        if (entry.studio.isNotBlank()) {
                            Surface(
                                color = Color(0xFF232736),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { onFilterStudio(entry.studio) }
                            ) {
                                Text(
                                    text = entry.studio,
                                    color = Color(0xFFE0E4F2),
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Button(
                        onClick = onPlay,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Play Video", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }

                    if (entry.plot.isNotBlank()) {
                        Spacer(Modifier.height(14.dp))
                        Text(entry.plot, color = Color(0xFFC7CCD9), fontSize = 14.sp, lineHeight = 20.sp)
                    }

                    if (entry.performers.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Text("Performers", color = Color(0xFF8C92A4), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            entry.performers.forEach { performer ->
                                AssistChip(
                                    onClick = { onFilterPerformer(performer) },
                                    label = { Text(performer, color = Color.White) },
                                    leadingIcon = { Icon(Icons.Default.Person, null, tint = Color(0xFFE50914), modifier = Modifier.size(16.dp)) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = Color(0xFF1E222E))
                                )
                            }
                        }
                    }

                    if (entry.allLabels.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text("Tags & Genres", color = Color(0xFF8C92A4), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            entry.allLabels.forEach { tag ->
                                AssistChip(
                                    onClick = { onFilterTag(tag) },
                                    label = { Text(tag, color = Color(0xFFD0D5E4)) },
                                    colors = AssistChipDefaults.assistChipColors(containerColor = Color(0xFF1A1D27))
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = entry.videoPath,
                        color = Color(0xFF606678),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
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
                Text("Media Folders", color = Color(0xFFE50914), fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
                Text("Stealth & Privacy", color = Color(0xFFE50914), fontWeight = FontWeight.Bold, fontSize = 13.sp)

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
            TextButton(onClick = onDismiss) { Text("Done", color = Color(0xFFE50914)) }
        }
    )
}
