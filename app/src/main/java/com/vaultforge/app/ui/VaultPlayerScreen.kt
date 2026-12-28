package com.vaultforge.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.TextureView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.*
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.SubtitleView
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class AspectMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    STRETCH("Stretch"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
    RATIO_21_9("21:9")
}

private enum class GestureHudType { BRIGHTNESS, VOLUME }

private data class ExternalSubtitle(
    val uri: Uri,
    val label: String,
    val mimeType: String,
    val language: String
)

private data class TrackOption(
    val group: Tracks.Group,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean
)

@OptIn(UnstableApi::class)
@Composable
fun VaultPlayerScreen(
    entry: MediaEntry,
    prefs: VaultPrefs,
    startFromBeginning: Boolean = false,
    onSuppressAutoLock: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxSystemVolume = remember(audioManager) { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    val scope = rememberCoroutineScope()

    // Core playback UI state
    var showControls by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var currentPos by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(1L) }

    // Video geometry, aspect ratio, zoom & pan
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var videoAspectRatio by remember { mutableFloatStateOf(16f / 9f) }
    var aspectMode by remember { mutableStateOf(AspectMode.FIT) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    // Brightness & Volume HUD
    var brightness by remember { mutableFloatStateOf(readInitialBrightness(context, activity)) }
    var volumeLevel by remember {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxSystemVolume.toFloat())
    }
    var activeHud by remember { mutableStateOf<GestureHudType?>(null) }
    var hudClearToken by remember { mutableIntStateOf(0) }
    var centerBanner by remember { mutableStateOf<String?>(null) }
    var bannerToken by remember { mutableIntStateOf(0) }

    // Subtitles & Audio tracks
    var externalSubs by remember(entry.videoPath) { mutableStateOf(discoverSidecarSubtitles(entry.videoPath)) }
    var currentTracks by remember { mutableStateOf(Tracks.EMPTY) }
    var currentCues by remember { mutableStateOf<List<Cue>>(emptyList()) }
    var subtitlesEnabled by remember(entry.videoPath) { mutableStateOf(externalSubs.isNotEmpty()) }
    var subtitleScale by remember { mutableFloatStateOf(1.0f) }
    var showTracksDialog by remember { mutableStateOf(false) }

    // Voice control state
    var isListeningVoice by remember { mutableStateOf(false) }

    // A-B Looping & playback speed
    var loopA by remember { mutableStateOf<Long?>(null) }
    var loopB by remember { mutableStateOf<Long?>(null) }
    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    var speedIndex by remember { mutableIntStateOf(2) }

    // Thumbnail scrubbing
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val retrieverMutex = remember { Mutex() }
    val retriever = remember(entry.videoPath) {
        MediaMetadataRetriever().apply {
            runCatching { setDataSource(entry.videoPath) }
        }
    }

    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    fun flashBanner(text: String) {
        centerBanner = text
        bannerToken++
    }

    fun applyBrightness(value: Float) {
        val clamped = value.coerceIn(0.01f, 1f)
        brightness = clamped
        activity?.window?.let { win ->
            win.attributes = win.attributes.apply { screenBrightness = clamped }
        }
        activeHud = GestureHudType.BRIGHTNESS
        hudClearToken++
    }

    fun applySystemVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        volumeLevel = clamped
        val targetStep = (clamped * maxSystemVolume).roundToInt().coerceIn(0, maxSystemVolume)
        val currentStep = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (targetStep != currentStep) {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
        }
        activeHud = GestureHudType.VOLUME
        hudClearToken++
    }

    fun buildMediaItemWithSubs(subs: List<ExternalSubtitle>): MediaItem {
        val configs = subs.mapIndexed { idx, sub ->
            MediaItem.SubtitleConfiguration.Builder(sub.uri)
                .setId("ext_sub_$idx")
                .setMimeType(sub.mimeType)
                .setLanguage(sub.language)
                .setLabel(sub.label)
                .setSelectionFlags(if (idx == 0) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        return MediaItem.Builder()
            .setUri(Uri.fromFile(File(entry.videoPath)))
            .setSubtitleConfigurations(configs)
            .build()
    }

    val player = remember(entry.videoPath, startFromBeginning) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(buildMediaItemWithSubs(externalSubs))
            trackSelectionParameters = trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, externalSubs.isEmpty())
                .build()
            prepare()
            if (!startFromBeginning) {
                val savedPos = prefs.getResumePosition(entry.videoPath)
                if (savedPos > 2000L) seekTo(savedPos)
            }
            playWhenReady = true
        }
    }

    fun reloadWithExternalSub(uri: Uri) {
        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "External Subtitle"
        val mime = guessSubtitleMimeType(name)
        val newSub = ExternalSubtitle(uri = uri, label = name, mimeType = mime, language = "und")
        val updatedList = (listOf(newSub) + externalSubs.filterNot { it.uri == uri })
        externalSubs = updatedList
        subtitlesEnabled = true

        val resumePos = player.currentPosition
        val wasPlaying = player.isPlaying
        player.setMediaItem(buildMediaItemWithSubs(updatedList), resumePos)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        player.prepare()
        player.playWhenReady = wasPlaying
        flashBanner("Loaded subtitle: $name")
    }

    val subtitleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            reloadWithExternalSub(uri)
        }
    }

    fun setSubtitlesOn(enabled: Boolean) {
        subtitlesEnabled = enabled
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
        if (!enabled) currentCues = emptyList()
        flashBanner(if (enabled) "Subtitles: ON" else "Subtitles: OFF")
    }

    fun selectTrack(trackType: Int, group: Tracks.Group, trackIndex: Int) {
        if (trackType == C.TRACK_TYPE_TEXT) subtitlesEnabled = true
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(trackType, false)
            .clearOverridesOfType(trackType)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .build()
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
                    "Saved capture: .vault_captures/${savedFile.name}"
                } else {
                    "Could not capture frame"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handleVoiceCommand(rawText: String) {
        val cmd = rawText.lowercase(Locale.US).trim()
        when {
            "pause" in cmd || "stop" in cmd -> {
                player.pause()
                flashBanner("Voice: Paused")
            }
            "play" in cmd || "resume" in cmd -> {
                player.setSeekParameters(SeekParameters.DEFAULT)
                player.play()
                flashBanner("Voice: Playing")
            }
            "forward" in cmd || "skip" in cmd || "ahead" in cmd -> {
                val delta = if ("30" in cmd || "thirty" in cmd) 30_000L else 10_000L
                player.seekTo((player.currentPosition + delta).coerceAtMost(duration))
                flashBanner("Voice: +${delta / 1000}s")
            }
            "back" in cmd || "rewind" in cmd -> {
                val delta = if ("30" in cmd || "thirty" in cmd) 30_000L else 10_000L
                player.seekTo((player.currentPosition - delta).coerceAtLeast(0L))
                flashBanner("Voice: -${delta / 1000}s")
            }
            "unmute" in cmd || "sound on" in cmd -> {
                isMuted = false
                player.volume = 1f
                flashBanner("Voice: Unmuted")
            }
            "mute" in cmd -> {
                isMuted = true
                player.volume = 0f
                flashBanner("Voice: Muted")
            }
            "louder" in cmd || "volume up" in cmd || "increase volume" in cmd -> {
                applySystemVolume(volumeLevel + 0.15f)
                flashBanner("Voice: Volume ${(volumeLevel * 100).roundToInt()}%")
            }
            "quieter" in cmd || "volume down" in cmd || "lower volume" in cmd -> {
                applySystemVolume(volumeLevel - 0.15f)
                flashBanner("Voice: Volume ${(volumeLevel * 100).roundToInt()}%")
            }
            "brighter" in cmd || "brightness up" in cmd -> {
                applyBrightness(brightness + 0.2f)
                flashBanner("Voice: Brightness ${(brightness * 100).roundToInt()}%")
            }
            "dimmer" in cmd || "darker" in cmd || "brightness down" in cmd -> {
                applyBrightness(brightness - 0.2f)
                flashBanner("Voice: Brightness ${(brightness * 100).roundToInt()}%")
            }
            ("subtitle" in cmd || "caption" in cmd) && ("off" in cmd || "hide" in cmd || "disable" in cmd) -> {
                setSubtitlesOn(false)
            }
            "subtitle" in cmd || "caption" in cmd -> {
                setSubtitlesOn(true)
            }
            "reset zoom" in cmd || "normal zoom" in cmd -> {
                zoom = 1f
                panX = 0f
                panY = 0f
                flashBanner("Voice: Zoom 1.0x")
            }
            "zoom in" in cmd -> {
                zoom = (zoom + 0.5f).coerceAtMost(4f)
                flashBanner("Voice: Zoom ${String.format(Locale.US, "%.1fx", zoom)}")
            }
            "zoom out" in cmd -> {
                zoom = (zoom - 0.5f).coerceAtLeast(1f)
                if (zoom <= 1.01f) {
                    zoom = 1f
                    panX = 0f
                    panY = 0f
                }
                flashBanner("Voice: Zoom ${String.format(Locale.US, "%.1fx", zoom)}")
            }
            "aspect" in cmd || "crop" in cmd || "stretch" in cmd || "fit" in cmd -> {
                aspectMode = when {
                    "fill" in cmd || "crop" in cmd -> AspectMode.FILL
                    "stretch" in cmd -> AspectMode.STRETCH
                    "fit" in cmd -> AspectMode.FIT
                    else -> AspectMode.entries[(aspectMode.ordinal + 1) % AspectMode.entries.size]
                }
                flashBanner("Aspect: ${aspectMode.label}")
            }
            "faster" in cmd || "speed up" in cmd -> {
                speedIndex = (speedIndex + 1).coerceAtMost(speeds.lastIndex)
                player.playbackParameters = PlaybackParameters(speeds[speedIndex])
                flashBanner("Speed: ${speeds[speedIndex]}x")
            }
            "slower" in cmd || "slow down" in cmd -> {
                speedIndex = (speedIndex - 1).coerceAtLeast(0)
                player.playbackParameters = PlaybackParameters(speeds[speedIndex])
                flashBanner("Speed: ${speeds[speedIndex]}x")
            }
            "normal speed" in cmd -> {
                speedIndex = 2
                player.playbackParameters = PlaybackParameters(1f)
                flashBanner("Speed: 1.0x")
            }
            "screenshot" in cmd || "capture" in cmd -> {
                captureScreenshot()
            }
            "clear loop" in cmd -> {
                loopA = null
                loopB = null
                flashBanner("Loop cleared")
            }
            "loop a" in cmd || "set a" in cmd -> {
                loopA = player.currentPosition
                flashBanner("Loop A set")
            }
            "loop b" in cmd || "set b" in cmd -> {
                if (loopA == null) loopA = 0L
                if (player.currentPosition > (loopA ?: 0L)) {
                    loopB = player.currentPosition
                    player.seekTo(loopA!!)
                    flashBanner("A-B Loop active")
                }
            }
            else -> flashBanner("Heard: \"$rawText\"")
        }
    }

    // SpeechRecognizer setup (ducked audio while listening)
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    fun startVoiceListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Toast.makeText(context, "Voice recognition service not available on this device", Toast.LENGTH_SHORT).show()
            return
        }
        val prevVol = if (isMuted) 0f else 1f
        player.volume = 0.08f
        isListeningVoice = true
        flashBanner("Listening... say a command")

        val recognizer = speechRecognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            speechRecognizer = it
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                isListeningVoice = false
                player.volume = if (isMuted) 0f else prevVol
            }

            override fun onError(error: Int) {
                isListeningVoice = false
                player.volume = if (isMuted) 0f else prevVol
                flashBanner("Voice didn't catch that")
            }

            override fun onResults(results: Bundle?) {
                isListeningVoice = false
                player.volume = if (isMuted) 0f else prevVol
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!spoken.isNullOrBlank()) handleVoiceCommand(spoken)
            }

            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { recognizer.startListening(intent) }.onFailure {
            isListeningVoice = false
            player.volume = prevVol
            flashBanner("Could not start voice control")
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceListening()
        } else {
            Toast.makeText(context, "Microphone permission required for voice commands", Toast.LENGTH_SHORT).show()
        }
    }

    fun triggerVoiceButton() {
        if (isListeningVoice) {
            speechRecognizer?.stopListening()
            isListeningVoice = false
            player.volume = if (isMuted) 0f else 1f
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceListening()
        } else {
            onSuppressAutoLock()
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Lifecycle & Player listeners
    DisposableEffect(entry.videoPath) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing && player.duration > 0L) {
                    prefs.saveWatchProgress(entry.videoPath, player.currentPosition, player.duration)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && player.duration > 0L) {
                    duration = player.duration
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspectRatio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracks = tracks
            }

            override fun onCues(cueGroup: CueGroup) {
                currentCues = if (subtitlesEnabled) cueGroup.cues else emptyList()
            }
        }
        player.addListener(listener)
        onDispose {
            val dur = player.duration.takeIf { it > 0L } ?: duration
            prefs.saveWatchProgress(entry.videoPath, player.currentPosition, dur)
            player.removeListener(listener)
            textureViewRef?.let { player.clearVideoTextureView(it) }
            player.release()
            runCatching { retriever.release() }
            runCatching { speechRecognizer?.destroy() }
            activity?.window?.let { win ->
                win.attributes = win.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }

    // Auto-hide gesture HUD & banner
    LaunchedEffect(hudClearToken) {
        if (activeHud != null) {
            delay(950L)
            activeHud = null
        }
    }
    LaunchedEffect(bannerToken) {
        if (centerBanner != null && !isListeningVoice) {
            delay(1300L)
            centerBanner = null
        }
    }

    // Position ticker + A-B loop enforcement
    LaunchedEffect(player, loopA, loopB) {
        while (true) {
            if (!isScrubbing) {
                val pos = player.currentPosition
                currentPos = pos
                if (player.duration > 0L) duration = player.duration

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
                        retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                }.getOrNull()
            }
        }
        if (isScrubbing) previewBitmap = bmp
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
            // Tap & Double-tap layer
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { offset ->
                        val w = containerSize.width.toFloat().coerceAtLeast(1f)
                        when {
                            offset.x < w * 0.30f -> {
                                player.setSeekParameters(SeekParameters.DEFAULT)
                                player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                                flashBanner("⏪ -10s")
                            }
                            offset.x > w * 0.70f -> {
                                player.setSeekParameters(SeekParameters.DEFAULT)
                                player.seekTo((player.currentPosition + 10_000L).coerceAtMost(duration))
                                flashBanner("+10s ⏩")
                            }
                            else -> {
                                if (zoom > 1.05f) {
                                    zoom = 1f
                                    panX = 0f
                                    panY = 0f
                                    flashBanner("Zoom: 1.0x")
                                } else {
                                    zoom = 2.0f
                                    flashBanner("Zoom: 2.0x")
                                }
                            }
                        }
                    }
                )
            }
            // Pinch-to-Zoom, Pan, Left-Swipe Brightness & Right-Swipe Volume layer
            .pointerInput(Unit) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val startX = firstDown.position.x
                    val startY = firstDown.position.y
                    val isLeftSide = startX < (containerSize.width / 2f)

                    var mode = 0 // 0=undecided, 1=brightness, 2=volume, 3=pan/zoom
                    var startBrightness = brightness
                    var startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxSystemVolume.toFloat()

                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }

                        if (pressedCount >= 2) {
                            mode = 3
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newZoom = (zoom * zoomChange).coerceIn(1f, 4f)
                            zoom = newZoom
                            if (newZoom <= 1.02f) {
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                            } else {
                                val maxX = ((containerSize.width * (newZoom - 1f)) / 2f).coerceAtLeast(0f)
                                val maxY = ((containerSize.height * (newZoom - 1f)) / 2f).coerceAtLeast(0f)
                                panX = (panX + panChange.x).coerceIn(-maxX, maxX)
                                panY = (panY + panChange.y).coerceIn(-maxY, maxY)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pressedCount == 1) {
                            val change = event.changes.first()
                            val dx = change.position.x - startX
                            val dy = change.position.y - startY

                            if (mode == 0 && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                                mode = when {
                                    zoom > 1.05f -> 3
                                    abs(dy) > abs(dx) -> if (isLeftSide) 1 else 2
                                    else -> 0
                                }
                                startBrightness = brightness
                                startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxSystemVolume.toFloat()
                            }

                            when (mode) {
                                1 -> {
                                    val sensitivity = (containerSize.height * 0.65f).coerceAtLeast(300f)
                                    val delta = (startY - change.position.y) / sensitivity
                                    applyBrightness(startBrightness + delta)
                                    change.consume()
                                }
                                2 -> {
                                    val sensitivity = (containerSize.height * 0.65f).coerceAtLeast(300f)
                                    val delta = (startY - change.position.y) / sensitivity
                                    applySystemVolume(startVolume + delta)
                                    change.consume()
                                }
                                3 -> {
                                    val panDelta = change.position - change.previousPosition
                                    val maxX = ((containerSize.width * (zoom - 1f)) / 2f).coerceAtLeast(0f)
                                    val maxY = ((containerSize.height * (zoom - 1f)) / 2f).coerceAtLeast(0f)
                                    panX = (panX + panDelta.x).coerceIn(-maxX, maxX)
                                    panY = (panY + panDelta.y).coerceIn(-maxY, maxY)
                                    change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        // 1. Video Surface with Aspect Ratio + Pinch-to-Zoom & Pan
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) {
            val screenAspect = (maxWidth / maxHeight).coerceAtLeast(0.1f)
            val effectiveRatio = when (aspectMode) {
                AspectMode.FIT, AspectMode.FILL -> videoAspectRatio.coerceIn(0.25f, 4f)
                AspectMode.STRETCH -> screenAspect
                AspectMode.RATIO_16_9 -> 16f / 9f
                AspectMode.RATIO_4_3 -> 4f / 3f
                AspectMode.RATIO_21_9 -> 21f / 9f
            }

            val (targetW, targetH) = when (aspectMode) {
                AspectMode.STRETCH -> maxWidth to maxHeight
                AspectMode.FILL -> {
                    if (effectiveRatio > screenAspect) {
                        (maxHeight * effectiveRatio) to maxHeight
                    } else {
                        maxWidth to (maxWidth / effectiveRatio)
                    }
                }
                else -> {
                    if (effectiveRatio > screenAspect) {
                        maxWidth to (maxWidth / effectiveRatio)
                    } else {
                        (maxHeight * effectiveRatio) to maxHeight
                    }
                }
            }

            Box(
                modifier = Modifier
                    .requiredSize(targetW, targetH)
                    .graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = panX
                        translationY = panY
                    }
            ) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            keepScreenOn = true
                            textureViewRef = this
                            player.setVideoTextureView(this)
                        }
                    },
                    update = { tv ->
                        if (textureViewRef !== tv) {
                            textureViewRef = tv
                            player.setVideoTextureView(tv)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 2. Crisp Un-Zoomed Subtitle Overlay
        if (subtitlesEnabled) {
            AndroidView(
                factory = { ctx ->
                    SubtitleView(ctx).apply {
                        setUserDefaultStyle()
                        setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleScale)
                    }
                },
                update = { view ->
                    view.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleScale)
                    view.setCues(currentCues)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = if (showControls) 118.dp else 26.dp, start = 16.dp, end = 16.dp)
            )
        }

        // 3. Brightness / Volume Swipe HUD Pill
        activeHud?.let { hudType ->
            val icon = if (hudType == GestureHudType.BRIGHTNESS) Icons.Default.BrightnessHigh else {
                if (volumeLevel <= 0.01f) Icons.Default.VolumeOff else Icons.Default.VolumeUp
            }
            val pct = ((if (hudType == GestureHudType.BRIGHTNESS) brightness else volumeLevel) * 100f).roundToInt()
            val alignment = if (hudType == GestureHudType.BRIGHTNESS) Alignment.CenterEnd else Alignment.CenterStart
            GestureLevelHud(
                icon = icon,
                fraction = if (hudType == GestureHudType.BRIGHTNESS) brightness else volumeLevel,
                label = "$pct%",
                modifier = Modifier
                    .align(alignment)
                    .padding(horizontal = 28.dp)
            )
        }

        // 4. Center Feedback Banner (Aspect, Zoom, Voice, Seek)
        centerBanner?.let { msg ->
            Surface(
                color = if (isListeningVoice) Color(0xDDE50914) else Color(0xCC12141B),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    if (isListeningVoice) {
                        Icon(Icons.Default.Mic, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(msg, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 5. Controls Overlay
        if (showControls) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color(0xB8000000))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, "Back", tint = Color.White)
                }
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                // Zoom reset badge if zoomed in
                if (zoom > 1.05f) {
                    Surface(
                        color = Color(0xFFE50914),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .clickable {
                                zoom = 1f
                                panX = 0f
                                panY = 0f
                                flashBanner("Zoom: 1.0x")
                            }
                    ) {
                        Text(
                            text = "${String.format(Locale.US, "%.1fx", zoom)} ↺",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Voice Command Mic Button
                IconButton(onClick = { triggerVoiceButton() }) {
                    Icon(
                        if (isListeningVoice) Icons.Default.Mic else Icons.Default.MicNone,
                        contentDescription = "Voice Control",
                        tint = if (isListeningVoice) Color(0xFFE50914) else Color.White
                    )
                }

                // Subtitles & Audio Tracks Button
                IconButton(onClick = { showTracksDialog = true }) {
                    Icon(
                        if (subtitlesEnabled) Icons.Default.ClosedCaption else Icons.Default.ClosedCaptionDisabled,
                        contentDescription = "Subtitles & Audio",
                        tint = if (subtitlesEnabled) Color(0xFFFFB74D) else Color.White
                    )
                }

                // Aspect Ratio Button
                IconButton(onClick = {
                    val next = AspectMode.entries[(aspectMode.ordinal + 1) % AspectMode.entries.size]
                    aspectMode = next
                    flashBanner("Aspect: ${next.label}")
                }) {
                    Icon(Icons.Default.AspectRatio, "Aspect Ratio", tint = Color.White)
                }

                // Playback Speed
                TextButton(
                    onClick = {
                        speedIndex = (speedIndex + 1) % speeds.size
                        player.playbackParameters = PlaybackParameters(speeds[speedIndex])
                        flashBanner("Speed: ${speeds[speedIndex]}x")
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text("${speeds[speedIndex]}x", color = Color(0xFFFFB74D), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }

                // Screenshot capture
                IconButton(onClick = { captureScreenshot() }) {
                    Icon(Icons.Default.CameraAlt, "Capture Frame", tint = Color.White)
                }
            }

            // Center transport + frame stepping
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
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

            // Bottom scrubber + thumbnail preview + A-B loop & quick toggles
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(Color(0xC4000000))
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
                            text = formatPlayerMs(scrubTargetMs),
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
                        text = "${formatPlayerMs(sliderPos)} / ${formatPlayerMs(duration)}",
                        color = Color(0xFFD0D4E0),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = aspectMode.label,
                        color = Color(0xFF9EA4B4),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF20232E))
                            .clickable {
                                val next = AspectMode.entries[(aspectMode.ordinal + 1) % AspectMode.entries.size]
                                aspectMode = next
                                flashBanner("Aspect: ${next.label}")
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )

                    Spacer(Modifier.weight(1f))

                    // Mute quick toggle
                    IconButton(
                        onClick = {
                            isMuted = !isMuted
                            player.volume = if (isMuted) 0f else 1f
                            flashBanner(if (isMuted) "Muted" else "Unmuted")
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = "Mute",
                            tint = if (isMuted) Color(0xFFFF6B6B) else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(Modifier.width(6.dp))

                    // A-B Segment Looping Controls
                    AssistChip(
                        onClick = {
                            loopA = currentPos
                            if (loopB != null && loopB!! <= currentPos) loopB = null
                        },
                        label = { Text(if (loopA != null) "A: ${formatPlayerMs(loopA!!)}" else "Set A", fontSize = 11.sp) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (loopA != null) Color(0xFF3E1820) else Color(0xFF1F222C),
                            labelColor = Color.White
                        )
                    )
                    Spacer(Modifier.width(6.dp))
                    AssistChip(
                        onClick = {
                            if (loopA == null) loopA = 0L
                            if (currentPos > (loopA ?: 0L)) {
                                loopB = currentPos
                                player.seekTo(loopA!!)
                            }
                        },
                        label = { Text(if (loopB != null) "B: ${formatPlayerMs(loopB!!)}" else "Set B", fontSize = 11.sp) },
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

    // Subtitles & Audio Tracks Dialog
    if (showTracksDialog) {
        val textTracks = remember(currentTracks) { extractTrackOptions(currentTracks, C.TRACK_TYPE_TEXT) }
        val audioTracks = remember(currentTracks) { extractTrackOptions(currentTracks, C.TRACK_TYPE_AUDIO) }

        AlertDialog(
            onDismissRequest = { showTracksDialog = false },
            containerColor = Color(0xFF151822),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFD0D5E4),
            title = { Text("Subtitles & Audio", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Subtitles", color = Color(0xFFE50914), fontWeight = FontWeight.Bold, fontSize = 13.sp)

                    // Off option
                    TrackSelectionRow(
                        label = "Off",
                        selected = !subtitlesEnabled,
                        onClick = { setSubtitlesOn(false) }
                    )

                    textTracks.forEach { option ->
                        TrackSelectionRow(
                            label = option.label,
                            selected = subtitlesEnabled && option.isSelected,
                            onClick = { selectTrack(C.TRACK_TYPE_TEXT, option.group, option.trackIndex) }
                        )
                    }

                    if (textTracks.isEmpty()) {
                        Text(
                            "No embedded or sidecar (.srt / .vtt / .ass) subtitles found in this folder.",
                            color = Color(0xFF8C92A4),
                            fontSize = 12.sp
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            showTracksDialog = false
                            onSuppressAutoLock()
                            subtitleFilePicker.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Load External Subtitle (.srt / .vtt / .ass)", fontSize = 12.sp)
                    }

                    // Subtitle Size Picker
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Text Size:", fontSize = 12.sp, color = Color(0xFFB4B9C9))
                        listOf(0.8f to "Small", 1.0f to "Medium", 1.35f to "Large").forEach { (scale, name) ->
                            FilterChip(
                                selected = abs(subtitleScale - scale) < 0.05f,
                                onClick = { subtitleScale = scale },
                                label = { Text(name, fontSize = 11.sp) }
                            )
                        }
                    }

                    if (audioTracks.isNotEmpty()) {
                        HorizontalDivider(color = Color(0xFF282C38))
                        Text("Audio Tracks", color = Color(0xFFE50914), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        audioTracks.forEach { option ->
                            TrackSelectionRow(
                                label = option.label,
                                selected = option.isSelected,
                                onClick = { selectTrack(C.TRACK_TYPE_AUDIO, option.group, option.trackIndex) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTracksDialog = false }) {
                    Text("Done", color = Color(0xFFE50914))
                }
            }
        )
    }
}

@Composable
private fun GestureLevelHud(
    icon: ImageVector,
    fraction: Float,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color(0xCC12141B),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp)
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(10.dp))
            Box(
                contentAlignment = Alignment.BottomCenter,
                modifier = Modifier
                    .width(6.dp)
                    .height(120.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3A3E4C))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(fraction.coerceIn(0f, 1f))
                        .clip(CircleShape)
                        .background(Color(0xFFE50914))
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun TrackSelectionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color(0xFF2B1820) else Color(0xFF1D202C))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = Color(0xFFE50914))
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun discoverSidecarSubtitles(videoPath: String): List<ExternalSubtitle> {
    val videoFile = File(videoPath)
    val dir = videoFile.parentFile ?: return emptyList()
    val base = videoFile.nameWithoutExtension.lowercase(Locale.US)
    val subExts = setOf("srt", "vtt", "ass", "ssa")

    val allSubs = dir.listFiles { f ->
        f.isFile && f.extension.lowercase(Locale.US) in subExts
    }?.sortedBy { it.name }.orEmpty()

    val matched = allSubs.filter { sub ->
        val subBase = sub.nameWithoutExtension.lowercase(Locale.US)
        subBase == base || subBase.startsWith("$base.") || subBase.startsWith("${base}_")
    }

    val chosen = if (matched.isNotEmpty()) matched else allSubs.take(5)
    return chosen.map { file ->
        val suffix = file.nameWithoutExtension.removePrefix(videoFile.nameWithoutExtension).trim('.', '_', '-', ' ')
        val label = if (suffix.isNotBlank()) "${file.extension.uppercase(Locale.US)} ($suffix)" else file.name
        ExternalSubtitle(
            uri = Uri.fromFile(file),
            label = label,
            mimeType = guessSubtitleMimeType(file.name),
            language = suffix.take(3).ifBlank { "und" }
        )
    }
}

private fun guessSubtitleMimeType(fileName: String): String {
    return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
        "vtt" -> MimeTypes.TEXT_VTT
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        else -> MimeTypes.APPLICATION_SUBRIP
    }
}

@OptIn(UnstableApi::class)
private fun extractTrackOptions(tracks: Tracks, trackType: Int): List<TrackOption> {
    val list = mutableListOf<TrackOption>()
    var counter = 1
    tracks.groups.forEach { group ->
        if (group.type == trackType) {
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val label = listOfNotNull(
                    fmt.label?.takeIf { it.isNotBlank() },
                    fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(Locale.US)
                ).joinToString(" • ").ifBlank {
                    if (trackType == C.TRACK_TYPE_TEXT) "Subtitle Track $counter" else "Audio Track $counter"
                }
                list.add(
                    TrackOption(
                        group = group,
                        trackIndex = i,
                        label = label,
                        isSelected = group.isTrackSelected(i)
                    )
                )
                counter++
            }
        }
    }
    return list
}

private fun readInitialBrightness(context: Context, activity: Activity?): Float {
    val winBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
    if (winBrightness in 0.01f..1f) return winBrightness
    val sys = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
    }.getOrDefault(0.5f)
    return sys.coerceIn(0.05f, 1f)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun formatPlayerMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}
