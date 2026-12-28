package com.vaultforge.app.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerView
import com.vaultforge.app.data.MediaEntry
import com.vaultforge.app.data.StealthManager
import com.vaultforge.app.data.VaultPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@OptIn(UnstableApi::class)
@Composable
fun VaultPlayerScreen(
    entry: MediaEntry,
    prefs: VaultPrefs,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showControls by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var currentPos by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(1L) }

    // A-B Looping state
    var loopA by remember { mutableStateOf<Long?>(null) }
    var loopB by remember { mutableStateOf<Long?>(null) }

    // Playback speed
    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    var speedIndex by remember { mutableIntStateOf(2) }

    // Thumbnail scrubbing state
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val retrieverMutex = remember { Mutex() }
    val retriever = remember(entry.videoPath) {
        MediaMetadataRetriever().apply {
            runCatching { setDataSource(entry.videoPath) }
        }
    }

    val player = remember(entry.videoPath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(entry.videoPath))))
            prepare()
            val savedPos = prefs.getResumePosition(entry.videoPath)
            if (savedPos > 2000L) seekTo(savedPos)
            playWhenReady = true
        }
    }

    DisposableEffect(entry.videoPath) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    duration = player.duration.coerceAtLeast(1L)
                }
            }
        }
        player.addListener(listener)
        onDispose {
            val pos = player.currentPosition
            val dur = player.duration
            prefs.saveResumePosition(entry.videoPath, if (dur > 0 && pos > dur - 5000L) 0L else pos)
            player.removeListener(listener)
            player.release()
            runCatching { retriever.release() }
        }
    }

    // Position ticker + A-B loop enforcement
    LaunchedEffect(player, loopA, loopB) {
        while (true) {
            if (!isScrubbing) {
                val pos = player.currentPosition
                currentPos = pos
                if (player.duration > 0) duration = player.duration

                val a = loopA
                val b = loopB
                if (a != null && b != null && b > a && pos >= b) {
                    player.seekTo(a)
                }
            }
            delay(80L)
        }
    }

    // Debounced thumbnail extraction while scrubbing
    LaunchedEffect(isScrubbing, scrubTargetMs) {
        if (!isScrubbing) {
            previewBitmap = null
            return@LaunchedEffect
        }
        delay(60L)
        val bmp = withContext(Dispatchers.IO) {
            retrieverMutex.withLock {
                runCatching {
                    val timeUs = scrubTargetMs * 1000L
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            320,
                            180
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                }.getOrNull()
            }
        }
        if (isScrubbing) previewBitmap = bmp
    }

    fun stepFrame(direction: Int) {
        player.pause()
        val fps = player.videoFormat?.frameRate?.takeIf { it > 0f } ?: 30f
        val frameMs = (1000f / fps).toLong().coerceIn(16L, 67L)
        player.setSeekParameters(SeekParameters.EXACT)
        val target = (player.currentPosition + direction * frameMs).coerceIn(0L, duration)
        player.seekTo(target)
        currentPos = target
    }

    fun captureScreenshot() {
        val captureMs = player.currentPosition
        scope.launch(Dispatchers.IO) {
            val savedFile = retrieverMutex.withLock {
                runCatching {
                    val frame = retriever.getFrameAtTime(
                        captureMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST
                    ) ?: return@runCatching null

                    val outDir = StealthManager.getPrivateCapturesDir(entry.videoPath)
                    val safeName = entry.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)
                    val file = File(outDir, "${safeName}_${captureMs}ms.png")
                    FileOutputStream(file).use { out ->
                        frame.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    frame.recycle()
                    file
                }.getOrNull()
            }
            withContext(Dispatchers.Main) {
                val msg = if (savedFile != null) {
                    "Saved hidden capture: .vault_captures/${savedFile.name}"
                } else {
                    "Could not capture frame"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { showControls = !showControls }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    keepScreenOn = true
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (showControls) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0xAA000000))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, "Back", tint = Color.White)
                }
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        speedIndex = (speedIndex + 1) % speeds.size
                        player.playbackParameters = PlaybackParameters(speeds[speedIndex])
                    }
                ) {
                    Text("${speeds[speedIndex]}x", color = Color(0xFFFFB74D), fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = { captureScreenshot() }) {
                    Icon(Icons.Default.CameraAlt, "Capture Frame", tint = Color.White)
                }
            }

            // Center transport + frame stepping
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.align(Alignment.Center)
            ) {
                FilledTonalIconButton(
                    onClick = { stepFrame(-1) },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color(0x99181A22))
                ) {
                    Icon(Icons.Default.SkipPrevious, "Step -1 Frame", tint = Color.White)
                }

                FilledTonalIconButton(
                    onClick = {
                        player.setSeekParameters(SeekParameters.DEFAULT)
                        player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color(0x99181A22))
                ) {
                    Icon(Icons.Default.Replay10, "-10s", tint = Color.White)
                }

                FilledIconButton(
                    onClick = {
                        if (player.isPlaying) {
                            player.pause()
                        } else {
                            player.setSeekParameters(SeekParameters.DEFAULT)
                            player.play()
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xDDE50914)),
                    modifier = Modifier.size(64.dp)
                ) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                }

                FilledTonalIconButton(
                    onClick = {
                        player.setSeekParameters(SeekParameters.DEFAULT)
                        player.seekTo((player.currentPosition + 10_000L).coerceAtMost(duration))
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color(0x99181A22))
                ) {
                    Icon(Icons.Default.Forward10, "+10s", tint = Color.White)
                }

                FilledTonalIconButton(
                    onClick = { stepFrame(+1) },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color(0x99181A22))
                ) {
                    Icon(Icons.Default.SkipNext, "Step +1 Frame", tint = Color.White)
                }
            }

            // Bottom scrubber + thumbnail preview + A-B loop controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color(0xBB000000))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                if (isScrubbing) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 8.dp)
                    ) {
                        previewBitmap?.let { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Scrub Preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 180.dp, height = 102.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.5.dp, Color(0xFFE50914), RoundedCornerShape(8.dp))
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = formatMs(scrubTargetMs),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                val sliderPos = if (isScrubbing) scrubTargetMs else currentPos
                Slider(
                    value = sliderPos.toFloat().coerceIn(0f, duration.toFloat()),
                    onValueChange = { value ->
                        isScrubbing = true
                        scrubTargetMs = value.toLong()
                    },
                    onValueChangeFinished = {
                        player.setSeekParameters(SeekParameters.DEFAULT)
                        player.seekTo(scrubTargetMs)
                        currentPos = scrubTargetMs
                        isScrubbing = false
                    },
                    valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFFE50914),
                        activeTrackColor = Color(0xFFE50914),
                        inactiveTrackColor = Color(0xFF4B4F5C)
                    )
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${formatMs(sliderPos)} / ${formatMs(duration)}",
                        color = Color(0xFFD0D4E0),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.weight(1f))

                    // A-B Segment Looping Controls
                    AssistChip(
                        onClick = {
                            loopA = currentPos
                            if (loopB != null && loopB!! <= currentPos) loopB = null
                        },
                        label = { Text(if (loopA != null) "A: ${formatMs(loopA!!)}" else "Set A", fontSize = 11.sp) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (loopA != null) Color(0xFF3E1820) else Color(0xFF1F222C),
                            labelColor = Color.White
                        )
                    )
                    Spacer(Modifier.width(6.dp))
                    AssistChip(
                        onClick = {
                            if (loopA == null) {
                                loopA = 0L
                            }
                            if (currentPos > (loopA ?: 0L)) {
                                loopB = currentPos
                                player.seekTo(loopA!!)
                            }
                        },
                        label = { Text(if (loopB != null) "B: ${formatMs(loopB!!)}" else "Set B", fontSize = 11.sp) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (loopB != null) Color(0xFF3E1820) else Color(0xFF1F222C),
                            labelColor = Color.White
                        )
                    )
                    if (loopA != null || loopB != null) {
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                loopA = null
                                loopB = null
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.Close, "Clear Loop", tint = Color(0xFFFF6B6B), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}
