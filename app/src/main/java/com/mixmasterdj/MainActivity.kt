package com.mixmasterdj

import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Back = Color(0xFF050914)
private val Panel = Color(0xFF101A2B)
private val Blue = Color(0xFF00B7FF)
private val Red = Color(0xFFFF3155)
private val Muted = Color(0xFF9BAAC2)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MixMasterApp() }
    }
}

private data class TrackInfo(val title: String, val durationMs: Long, val isVideo: Boolean)

private fun readTrackInfo(context: android.content.Context, uri: Uri): TrackInfo {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: (uri.lastPathSegment?.substringAfterLast('/') ?: "Loaded audio")
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        val isVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            ?.equals("yes", ignoreCase = true) == true ||
            context.contentResolver.getType(uri)?.startsWith("video/") == true
        TrackInfo(title, duration, isVideo)
    } catch (_: Exception) {
        TrackInfo(
            uri.lastPathSegment?.substringAfterLast('/') ?: "Loaded media",
            0L,
            context.contentResolver.getType(uri)?.startsWith("video/") == true
        )
    } finally {
        runCatching { retriever.release() }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
fun MixMasterApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val playerA = remember { ExoPlayer.Builder(context).build() }
    val playerB = remember { ExoPlayer.Builder(context).build() }
    var titleA by remember { mutableStateOf("Choose a track") }
    var titleB by remember { mutableStateOf("Choose a track") }
    var durationA by remember { mutableLongStateOf(0L) }
    var durationB by remember { mutableLongStateOf(0L) }
    var positionA by remember { mutableLongStateOf(0L) }
    var positionB by remember { mutableLongStateOf(0L) }
    var playingA by remember { mutableStateOf(false) }
    var playingB by remember { mutableStateOf(false) }
    // The 120 BPM value is only a display/slider placeholder until this deck's own track analysis completes.
    // BEATLOCK always uses the detected or manually confirmed source BPM, never a global preset.
    var bpmA by remember { mutableFloatStateOf(120f) }
    var bpmB by remember { mutableFloatStateOf(120f) }
    var rateA by remember { mutableFloatStateOf(1f) }
    var rateB by remember { mutableFloatStateOf(1f) }
    var loadedA by remember { mutableStateOf(false) }
    var loadedB by remember { mutableStateOf(false) }
    var videoA by remember { mutableStateOf(false) }
    var videoB by remember { mutableStateOf(false) }
    var bpmReadyA by remember { mutableStateOf(false) }
    var bpmReadyB by remember { mutableStateOf(false) }
    var gridA by remember { mutableStateOf<BeatGrid?>(null) }
    var gridB by remember { mutableStateOf<BeatGrid?>(null) }
    var waveformA by remember { mutableStateOf<List<Float>>(emptyList()) }
    var waveformB by remember { mutableStateOf<List<Float>>(emptyList()) }
    var previewSecondsA by remember { mutableFloatStateOf(0f) }
    var previewSecondsB by remember { mutableFloatStateOf(0f) }
    var analysisStatusA by remember { mutableStateOf("NOT ANALYZED") }
    var analysisStatusB by remember { mutableStateOf("NOT ANALYZED") }
    val analysisScope = rememberCoroutineScope()
    var analysisGenerationA by remember { mutableIntStateOf(0) }
    var analysisGenerationB by remember { mutableIntStateOf(0) }
    var syncMessage by remember { mutableStateOf("BEATLOCK READY • LOAD BOTH TRACKS") }
    var activeFollower by remember { mutableStateOf<DeckSide?>(null) }
    var crossfade by remember { mutableFloatStateOf(0.5f) }
    var gainA by remember { mutableFloatStateOf(1f) }
    var gainB by remember { mutableFloatStateOf(1f) }
    var cueA by remember { mutableLongStateOf(0L) }
    var cueB by remember { mutableLongStateOf(0L) }
    var loopStartA by remember { mutableLongStateOf(0L) }
    var loopStartB by remember { mutableLongStateOf(0L) }
    var loopA by remember { mutableStateOf(false) }
    var loopB by remember { mutableStateOf(false) }
    var activeDeck by remember { mutableIntStateOf(0) }

    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            activeFollower = null
            syncMessage = "TRACK CHANGED • PRESS SYNC AGAIN"
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val info = readTrackInfo(context, uri)
            val player = if (activeDeck == 0) playerA else playerB
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            if (activeDeck == 0) {
                analysisGenerationA += 1
                val analysisGeneration = analysisGenerationA
                titleA = info.title
                durationA = info.durationMs
                positionA = 0L
                playingA = false
                loadedA = true
                videoA = info.isVideo
                rateA = 1f
                bpmReadyA = false
                gridA = null
                waveformA = emptyList()
                previewSecondsA = 0f
                analysisStatusA = "ANALYZING AUDIO..."
                playerA.setPlaybackSpeed(1f)
                analysisScope.launch {
                    val result = AudioFileBeatAnalyzer.analyze(context, uri)
                    if (analysisGeneration != analysisGenerationA) return@launch
                    if (result != null) {
                        bpmA = result.bpm.toFloat()
                        gridA = result.grid
                        waveformA = result.waveformPeaks
                        previewSecondsA = result.analyzedDurationSeconds.toFloat()
                        bpmReadyA = true
                        analysisStatusA = "AUTO BPM %.1f • GRID %.0f%%".format(result.bpm, result.confidence * 100.0)
                    } else {
                        analysisStatusA = "NO RELIABLE GRID • SET BPM MANUALLY"
                    }
                }
            } else {
                analysisGenerationB += 1
                val analysisGeneration = analysisGenerationB
                titleB = info.title
                durationB = info.durationMs
                positionB = 0L
                playingB = false
                loadedB = true
                videoB = info.isVideo
                rateB = 1f
                bpmReadyB = false
                gridB = null
                waveformB = emptyList()
                previewSecondsB = 0f
                analysisStatusB = "ANALYZING AUDIO..."
                playerB.setPlaybackSpeed(1f)
                analysisScope.launch {
                    val result = AudioFileBeatAnalyzer.analyze(context, uri)
                    if (analysisGeneration != analysisGenerationB) return@launch
                    if (result != null) {
                        bpmB = result.bpm.toFloat()
                        gridB = result.grid
                        waveformB = result.waveformPeaks
                        previewSecondsB = result.analyzedDurationSeconds.toFloat()
                        bpmReadyB = true
                        analysisStatusB = "AUTO BPM %.1f • GRID %.0f%%".format(result.bpm, result.confidence * 100.0)
                    } else {
                        analysisStatusB = "NO RELIABLE GRID • SET BPM MANUALLY"
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { playerA.release(); playerB.release() }
    }
    // Equal-power crossfade: smoother perceived loudness through the centre.
    LaunchedEffect(crossfade, gainA, gainB) {
        val angle = crossfade.coerceIn(0f, 1f) * (Math.PI.toFloat() / 2f)
        playerA.volume = (kotlin.math.cos(angle) * gainA.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        playerB.volume = (kotlin.math.sin(angle) * gainB.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }
    LaunchedEffect(playerA, playerB) {
        while (true) {
            positionA = playerA.currentPosition.coerceAtLeast(0L)
            positionB = playerB.currentPosition.coerceAtLeast(0L)
            delay(250)
        }
    }
    // Low-rate phase follower loop. It only trims speed when both decks are
    // playing and both analyzed grids meet BEATLOCK's confidence threshold.
    LaunchedEffect(activeFollower) {
        while (activeFollower != null) {
            delay(500)
            if (!playerA.isPlaying || !playerB.isPlaying) continue
            val side = activeFollower ?: break
            val snapA = DeckSyncSnapshot(
                sourceBpm = if (bpmReadyA) bpmA.toDouble() else null,
                playbackRate = rateA.toDouble(),
                positionSeconds = playerA.currentPosition.coerceAtLeast(0L) / 1000.0,
                durationSeconds = if (durationA > 0L) durationA / 1000.0 else Double.POSITIVE_INFINITY,
                isLoaded = loadedA,
                isPlaying = playerA.isPlaying,
                beatGrid = gridA
            )
            val snapB = DeckSyncSnapshot(
                sourceBpm = if (bpmReadyB) bpmB.toDouble() else null,
                playbackRate = rateB.toDouble(),
                positionSeconds = playerB.currentPosition.coerceAtLeast(0L) / 1000.0,
                durationSeconds = if (durationB > 0L) durationB / 1000.0 else Double.POSITIVE_INFINITY,
                isLoaded = loadedB,
                isPlaying = playerB.isPlaying,
                beatGrid = gridB
            )
            val correction = when (side) {
                DeckSide.A -> {
                    val leaderGrid = gridB
                    val followerGrid = gridA
                    if (leaderGrid != null && followerGrid != null) {
                        BeatlockDriftController.correct(snapB, snapA, leaderGrid, followerGrid)
                    } else null
                }
                DeckSide.B -> {
                    val leaderGrid = gridA
                    val followerGrid = gridB
                    if (leaderGrid != null && followerGrid != null) {
                        BeatlockDriftController.correct(snapA, snapB, leaderGrid, followerGrid)
                    } else null
                }
            }
            if (correction != null) {
                when (side) {
                    DeckSide.A -> {
                        rateA = correction.targetPlaybackRate.toFloat()
                        playerA.setPlaybackSpeed(rateA)
                    }
                    DeckSide.B -> {
                        rateB = correction.targetPlaybackRate.toFloat()
                        playerB.setPlaybackSpeed(rateB)
                    }
                }
                syncMessage = "BEATLOCK • ${side.name} PHASE ${if (correction.phaseErrorBeats >= 0) "+" else ""}${"%.3f".format(correction.phaseErrorBeats)} BEATS"
            }
        }
    }
    LaunchedEffect(loopA, positionA) {
        if (loopA && durationA > 0L && positionA >= loopStartA + 4000L) playerA.seekTo(loopStartA)
    }
    LaunchedEffect(loopB, positionB) {
        if (loopB && durationB > 0L && positionB >= loopStartB + 4000L) playerB.seekTo(loopStartB)
    }
    DisposableEffect(playerA) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playingA = isPlaying }
        }
        playerA.addListener(listener)
        onDispose { playerA.removeListener(listener) }
    }
    DisposableEffect(playerB) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playingB = isPlaying }
        }
        playerB.addListener(listener)
        onDispose { playerB.removeListener(listener) }
    }

    var searchText by remember { mutableStateOf("") }
    var selectedLibrary by remember { mutableStateOf("Music Library") }
    var mixerTab by remember { mutableStateOf("MIXER") }
    var samplerTab by remember { mutableStateOf("Sampler") }
    var selectedPad by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var uiNotice by remember { mutableStateOf("READY • LOAD TRACKS ON BOTH DECKS") }

    MaterialTheme(colorScheme = darkColorScheme(background = Back, surface = Panel, primary = Blue)) {
        Surface(Modifier.fillMaxSize(), color = Back) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TopHeader(
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                    onLibrary = { selectedLibrary = "Music Library" },
                    onPlaylist = { selectedLibrary = "Playlists"; uiNotice = "PLAYLIST VIEW SELECTED" },
                    onHistory = { selectedLibrary = "History"; uiNotice = "HISTORY VIEW SELECTED" },
                    onSettings = { mixerTab = "EQ"; uiNotice = "MIXER SETTINGS • EQ CONTROLS" },
                    onAbout = { uiNotice = "MIXMASTER DJ • PROFESSIONAL DUAL-DECK MIXING" }
                )
                DualWaveform(
                    modifier = Modifier.fillMaxWidth().height(34.dp),
                    waveformA = waveformA,
                    waveformB = waveformB,
                    positionA = positionA,
                    positionB = positionB,
                    durationA = durationA,
                    durationB = durationB,
                    gridA = gridA,
                    gridB = gridB,
                    analyzedSecondsA = previewSecondsA,
                    analyzedSecondsB = previewSecondsB,
                    accentA = Blue,
                    accentB = Red
                )
                Row(
                    Modifier.fillMaxWidth().weight(1.52f),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    DeckPanel(
                        "A", titleA, bpmA, bpmA * rateA, rateA, gainA, { gainA = it },
                        analysisStatusA, bpmReadyA, Blue, playingA, positionA, durationA,
                        waveformA, previewSecondsA, gridA,
                        player = playerA, isVideo = videoA,
                        onLoad = { activeDeck = 0; pickAudio.launch(arrayOf("audio/*", "video/*")) },
                        onPlay = { if (playerA.isPlaying) playerA.pause() else playerA.play() },
                        onSeek = { playerA.seekTo(it); positionA = it },
                        onSetCue = { cueA = playerA.currentPosition },
                        onCue = { playerA.seekTo(cueA) },
                        loopActive = loopA,
                        onLoop = { if (loopA) loopA = false else { loopStartA = playerA.currentPosition; loopA = true } },
                        onSync = {
                            val decision = BeatlockSyncEngine.synchronize(
                                requestedFollower = DeckSide.A,
                                deckA = DeckSyncSnapshot(
                                    sourceBpm = if (bpmReadyA) bpmA.toDouble() else null,
                                    playbackRate = rateA.toDouble(),
                                    positionSeconds = playerA.currentPosition.coerceAtLeast(0L) / 1000.0,
                                    durationSeconds = if (durationA > 0L) durationA / 1000.0 else Double.POSITIVE_INFINITY,
                                    isLoaded = loadedA, isPlaying = playingA, beatGrid = gridA
                                ),
                                deckB = DeckSyncSnapshot(
                                    sourceBpm = if (bpmReadyB) bpmB.toDouble() else null,
                                    playbackRate = rateB.toDouble(),
                                    positionSeconds = playerB.currentPosition.coerceAtLeast(0L) / 1000.0,
                                    durationSeconds = if (durationB > 0L) durationB / 1000.0 else Double.POSITIVE_INFINITY,
                                    isLoaded = loadedB, isPlaying = playingB, beatGrid = gridB
                                )
                            )
                            if (decision.canApply && decision.playbackRate != null) {
                                activeFollower = DeckSide.A
                                rateA = decision.playbackRate.toFloat()
                                playerA.setPlaybackSpeed(rateA)
                                decision.seekToSeconds?.let {
                                    val targetMs = (it * 1000.0).toLong()
                                    playerA.seekTo(targetMs); positionA = targetMs
                                }
                            }
                            syncMessage = decision.message
                            uiNotice = decision.message
                        },
                        onBpm = {
                            analysisGenerationA += 1; bpmA = it; bpmReadyA = true
                            gridA = gridA?.copy(bpm = it.toDouble())
                            analysisStatusA = "MANUAL BPM • GRID PHASE RETAINED"
                        },
                        onPitch = { rateA = it; playerA.setPlaybackSpeed(it); if (activeFollower == DeckSide.A) activeFollower = null },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    MixerPanel(
                        modifier = Modifier.weight(0.52f).fillMaxHeight(),
                        crossfade = crossfade,
                        onCrossfade = { crossfade = it },
                        tab = mixerTab,
                        onTab = { mixerTab = it },
                        gainA = gainA,
                        gainB = gainB,
                        onGainA = { gainA = it },
                        onGainB = { gainB = it }
                    )
                    DeckPanel(
                        "B", titleB, bpmB, bpmB * rateB, rateB, gainB, { gainB = it },
                        analysisStatusB, bpmReadyB, Red, playingB, positionB, durationB,
                        waveformB, previewSecondsB, gridB,
                        player = playerB, isVideo = videoB,
                        onLoad = { activeDeck = 1; pickAudio.launch(arrayOf("audio/*", "video/*")) },
                        onPlay = { if (playerB.isPlaying) playerB.pause() else playerB.play() },
                        onSeek = { playerB.seekTo(it); positionB = it },
                        onSetCue = { cueB = playerB.currentPosition },
                        onCue = { playerB.seekTo(cueB) },
                        loopActive = loopB,
                        onLoop = { if (loopB) loopB = false else { loopStartB = playerB.currentPosition; loopB = true } },
                        onSync = {
                            val decision = BeatlockSyncEngine.synchronize(
                                requestedFollower = DeckSide.B,
                                deckA = DeckSyncSnapshot(
                                    sourceBpm = if (bpmReadyA) bpmA.toDouble() else null,
                                    playbackRate = rateA.toDouble(),
                                    positionSeconds = playerA.currentPosition.coerceAtLeast(0L) / 1000.0,
                                    durationSeconds = if (durationA > 0L) durationA / 1000.0 else Double.POSITIVE_INFINITY,
                                    isLoaded = loadedA, isPlaying = playingA, beatGrid = gridA
                                ),
                                deckB = DeckSyncSnapshot(
                                    sourceBpm = if (bpmReadyB) bpmB.toDouble() else null,
                                    playbackRate = rateB.toDouble(),
                                    positionSeconds = playerB.currentPosition.coerceAtLeast(0L) / 1000.0,
                                    durationSeconds = if (durationB > 0L) durationB / 1000.0 else Double.POSITIVE_INFINITY,
                                    isLoaded = loadedB, isPlaying = playingB, beatGrid = gridB
                                )
                            )
                            if (decision.canApply && decision.playbackRate != null) {
                                activeFollower = DeckSide.B
                                rateB = decision.playbackRate.toFloat()
                                playerB.setPlaybackSpeed(rateB)
                                decision.seekToSeconds?.let {
                                    val targetMs = (it * 1000.0).toLong()
                                    playerB.seekTo(targetMs); positionB = targetMs
                                }
                            }
                            syncMessage = decision.message
                            uiNotice = decision.message
                        },
                        onBpm = {
                            analysisGenerationB += 1; bpmB = it; bpmReadyB = true
                            gridB = gridB?.copy(bpm = it.toDouble())
                            analysisStatusB = "MANUAL BPM • GRID PHASE RETAINED"
                        },
                        onPitch = { rateB = it; playerB.setPlaybackSpeed(it); if (activeFollower == DeckSide.B) activeFollower = null },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
                Row(
                    Modifier.fillMaxWidth().weight(0.92f),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    LibrarySidebar(
                        modifier = Modifier.weight(0.78f).fillMaxHeight(),
                        selected = selectedLibrary,
                        onSelect = { selectedLibrary = it; uiNotice = "${it.uppercase()} SELECTED" }
                    )
                    LibraryTable(
                        modifier = Modifier.weight(3.35f).fillMaxHeight(),
                        search = searchText,
                        onSearch = { searchText = it },
                        onImportA = { activeDeck = 0; pickAudio.launch(arrayOf("audio/*", "video/*")) },
                        onImportB = { activeDeck = 1; pickAudio.launch(arrayOf("audio/*", "video/*")) },
                        onRowClick = { track ->
                            activeDeck = if (activeDeck == 0) 0 else 1
                            uiNotice = "CHOOSE A LOCAL FILE FOR DECK ${if (activeDeck == 0) "A" else "B"} • ${track}"
                            pickAudio.launch(arrayOf("audio/*", "video/*"))
                        }
                    )
                    SamplerPanel(
                        modifier = Modifier.weight(1.42f).fillMaxHeight(),
                        activeTab = samplerTab,
                        onTab = { samplerTab = it },
                        selectedPad = selectedPad,
                        onPad = { selectedPad = it; uiNotice = "PAD SELECTED • ${it.uppercase()}" }
                    )
                }
                BottomBar(
                    modifier = Modifier.fillMaxWidth().height(25.dp),
                    notice = uiNotice.ifBlank { syncMessage },
                    recording = recording,
                    onAutoMix = {
                        if (loadedA && loadedB) {
                            playerA.play(); playerB.play(); crossfade = 0.5f
                            uiNotice = "AUTO MIX • BOTH DECKS PLAYING"
                        } else uiNotice = "LOAD A TRACK ON BOTH DECKS FOR AUTO MIX"
                    },
                    onTransition = {
                        if (loadedA && loadedB) {
                            playerA.play(); playerB.play(); crossfade = 1f
                            uiNotice = "TRANSITION • DECK B TAKING OVER"
                        } else uiNotice = "LOAD BOTH DECKS BEFORE TRANSITION"
                    },
                    onRecord = { recording = !recording }
                )
            }
        }
    }
}

@Composable
private fun TopHeader(
    modifier: Modifier = Modifier,
    onLibrary: () -> Unit,
    onPlaylist: () -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit
) {
    Surface(
        modifier = modifier.border(1.dp, Color(0xFF124C88), RoundedCornerShape(10.dp)),
        color = Color(0xFF030914),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Headphones, null, tint = Color(0xFFB86CFF), modifier = Modifier.size(29.dp))
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1.4f), verticalArrangement = Arrangement.Center) {
                Text("MixMaster DJ", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black, maxLines = 1)
                Text("Mix • Create • Enjoy", color = Muted, fontSize = 7.sp, maxLines = 1)
            }
            HeaderPill("♛  Professional DJ Studio", Color(0xFFB9A4FF), Modifier.weight(1.6f))
            HeaderButton(Icons.Default.FolderOpen, "Library", onLibrary)
            HeaderButton(Icons.Default.PlaylistPlay, "Playlist", onPlaylist)
            HeaderButton(Icons.Default.History, "History", onHistory)
            HeaderButton(Icons.Default.Settings, "Settings", onSettings)
            HeaderButton(Icons.Default.Info, "About", onAbout)
        }
    }
}

@Composable
private fun HeaderPill(text: String, accent: Color, modifier: Modifier = Modifier) {
    Box(modifier.padding(horizontal = 3.dp).border(1.dp, accent, RoundedCornerShape(24.dp)).padding(horizontal = 5.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun HeaderButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.width(37.dp).fillMaxHeight().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = Color(0xFFB7D5F7), modifier = Modifier.size(15.dp))
        Text(label, color = Color.White, fontSize = 6.sp, maxLines = 1)
    }
}

@Composable
private fun DualWaveform(
    modifier: Modifier = Modifier,
    waveformA: List<Float>,
    waveformB: List<Float>,
    positionA: Long,
    positionB: Long,
    durationA: Long,
    durationB: Long,
    gridA: BeatGrid?,
    gridB: BeatGrid?,
    analyzedSecondsA: Float,
    analyzedSecondsB: Float,
    accentA: Color,
    accentB: Color
) {
    Surface(modifier = modifier.border(1.dp, Color(0xFF174F8A), RoundedCornerShape(8.dp)), color = Color(0xFF020916), shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(positionA), color = accentA, fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp))
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 3.dp)) {
                val half = size.width / 2f
                val mid = size.height / 2f
                fun heightAt(values: List<Float>, i: Int): Float {
                    if (values.isNotEmpty()) return values[i % values.size].coerceIn(0f, 1f)
                    val wave = kotlin.math.abs(kotlin.math.sin(i * 0.59) * kotlin.math.cos(i * 0.19)) * (0.25 + 0.75 * kotlin.math.abs(kotlin.math.sin(i * 0.083)))
                    return wave.toFloat()
                }
                for (i in 0 until 100) {
                    val x = (i + 0.5f) / 100f * half
                    val h = (heightAt(waveformA, i) * size.height * 0.92f).coerceAtLeast(1.5f)
                    drawLine(accentA, Offset(x, mid - h / 2f), Offset(x, mid + h / 2f), 1.6f, StrokeCap.Round)
                }
                for (i in 0 until 100) {
                    val x = half + (i + 0.5f) / 100f * half
                    val h = (heightAt(waveformB, i + 17) * size.height * 0.92f).coerceAtLeast(1.5f)
                    drawLine(accentB, Offset(x, mid - h / 2f), Offset(x, mid + h / 2f), 1.6f, StrokeCap.Round)
                }
                // Beat-grid markers are drawn over the real per-deck waveform.
                fun drawGrid(grid: BeatGrid?, seconds: Float, baseX: Float, width: Float, tint: Color) {
                    if (grid == null || !grid.isUsable() || seconds <= 0f) return
                    var beatTime = grid.firstDownbeatSeconds
                    var beat = 0
                    while (beatTime < seconds && beat < 256) {
                        if (beatTime >= 0.0) {
                            val x = baseX + (beatTime / seconds.toDouble()).toFloat() * width
                            val barBeat = beat % grid.beatsPerBar == 0
                            drawLine(
                                if (barBeat) Color.White.copy(alpha = .92f) else tint.copy(alpha = .5f),
                                Offset(x, if (barBeat) 0f else size.height * .22f),
                                Offset(x, if (barBeat) size.height else size.height * .78f),
                                if (barBeat) 1.4f else .8f
                            )
                        }
                        beatTime += 60.0 / grid.bpm
                        beat++
                    }
                }
                drawGrid(gridA, analyzedSecondsA, 0f, half, accentA)
                drawGrid(gridB, analyzedSecondsB, half, half, accentB)
                drawLine(Color.White, Offset(half, 0f), Offset(half, size.height), 2f)
                if (durationA > 0L) drawLine(accentA, Offset(half * (positionA.toFloat() / durationA).coerceIn(0f, 1f), 0f), Offset(half * (positionA.toFloat() / durationA).coerceIn(0f, 1f), size.height), 1f)
                if (durationB > 0L) {
                    val x = half + half * (positionB.toFloat() / durationB).coerceIn(0f, 1f)
                    drawLine(accentB, Offset(x, 0f), Offset(x, size.height), 1f)
                }
            }
            Text(formatTime(positionB), color = accentB, fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp))
        }
    }
}

@Composable
private fun DeckPanel(
    label: String, title: String, bpm: Float, effectiveBpm: Float, pitchRate: Float, channelGain: Float, onGain: (Float) -> Unit,
    analysisStatus: String, bpmReady: Boolean, accent: Color, playing: Boolean,
    position: Long, duration: Long, waveform: List<Float>, analyzedSeconds: Float, beatGrid: BeatGrid?,
    player: ExoPlayer, isVideo: Boolean,
    onLoad: () -> Unit, onPlay: () -> Unit, onSeek: (Long) -> Unit,
    onSetCue: () -> Unit, onCue: () -> Unit, loopActive: Boolean, onLoop: () -> Unit,
    onSync: () -> Unit, onBpm: (Float) -> Unit, onPitch: (Float) -> Unit, modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.border(1.4.dp, accent.copy(alpha = 0.95f), RoundedCornerShape(10.dp)),
        color = Color(0xFF071326), shape = RoundedCornerShape(10.dp)
    ) {
        Column(Modifier.fillMaxSize().padding(2.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                Modifier.fillMaxWidth().height(37.dp).background(Color(0xFF0A1930), RoundedCornerShape(6.dp)).clickable(onClick = onLoad).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(30.dp).border(1.dp, accent, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Headphones, null, tint = accent, modifier = Modifier.size(19.dp))
                    Text(label, color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Black, modifier = Modifier.align(Alignment.TopStart).background(accent).padding(horizontal = 2.dp))
                }
                Column(Modifier.weight(1f).padding(start = 4.dp), verticalArrangement = Arrangement.Center) {
                    Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(if (title == "Choose a track") "Load audio / video" else analysisStatus, color = Muted, fontSize = 6.sp, maxLines = 1)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (bpmReady) "%.1f".format(effectiveBpm) else "--.-", color = accent, fontSize = 17.sp, fontWeight = FontWeight.Black, maxLines = 1)
                    Text(if (analysisStatus.contains("ANALYZING")) "ANALYZING" else "BPM", color = Color(0xFF9EDCFF), fontSize = 6.sp)
                }
                Column(Modifier.padding(start = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (beatGrid != null) "4/4" else "—", color = Color(0xFF43E8A5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("KEY / GRID", color = Muted, fontSize = 5.sp)
                }
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(43.dp), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MiniDeckButton("CUE", accent, onCue)
                    MiniDeckButton(if (playing) "Ⅱ" else "▶", accent, onPlay)
                    MiniDeckButton("SYNC", accent, onSync, active = true)
                    MiniDeckButton(if (loopActive) "LOOP ✓" else "LOOP", accent, onLoop)
                    MiniDeckButton("HOT CUES", accent, onSetCue)
                }
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, accent.copy(alpha = .72f), RoundedCornerShape(8.dp))
                        .background(Color(0xFF020611)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isVideo) {
                        AndroidView(
                            factory = { viewContext ->
                                PlayerView(viewContext).apply {
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    setPlayer(player)
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            update = { view -> if (view.player !== player) view.setPlayer(player) }
                        )
                        Text(
                            "VIDEO • DECK $label",
                            color = Color.White,
                            fontSize = 6.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.TopStart)
                                .padding(3.dp)
                                .background(accent.copy(alpha = .82f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    } else {
                        Canvas(Modifier.fillMaxHeight().aspectRatio(1f)) {
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val r = size.minDimension * .46f
                            drawCircle(accent.copy(alpha = .08f), r * 1.12f, c)
                            drawCircle(Color(0xFF020712), r, c)
                            drawCircle(accent.copy(alpha = .98f), r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))
                            drawCircle(Color(0xFF172A44), r * .86f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))
                            drawCircle(accent.copy(alpha = .46f), r * .69f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f))
                            for (i in 0 until 64) {
                                val angle = i * (Math.PI / 32.0)
                                val inner = if (i % 4 == 0) r * .72f else r * .80f
                                val outer = r * .92f
                                drawLine(
                                    accent.copy(alpha = if (i % 4 == 0) .98f else .44f),
                                    Offset(c.x + kotlin.math.cos(angle).toFloat() * inner, c.y + kotlin.math.sin(angle).toFloat() * inner),
                                    Offset(c.x + kotlin.math.cos(angle).toFloat() * outer, c.y + kotlin.math.sin(angle).toFloat() * outer),
                                    if (i % 4 == 0) 1.8f else .8f
                                )
                            }
                            drawCircle(Color(0xFF050B17), r * .42f, c)
                            drawCircle(accent.copy(alpha = .98f), r * .42f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.8f))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Headphones, null, tint = accent, modifier = Modifier.size(23.dp))
                            Text("JOG", color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Column(Modifier.width(34.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("PITCH", color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold)
                    Text("±8%", color = Muted, fontSize = 6.sp)
                    Box(Modifier.width(30.dp).height(76.dp), contentAlignment = Alignment.Center) {
                        Slider(
                            value = pitchRate.coerceIn(.5f, 2f),
                            onValueChange = onPitch,
                            valueRange = .5f..2f,
                            modifier = Modifier.width(72.dp).height(22.dp).graphicsLayer(rotationZ = -90f),
                            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = accent.copy(alpha = .22f))
                        )
                    }
                    Text("%.0f%%".format(pitchRate * 100f), color = accent, fontSize = 6.sp)
                    Text("GAIN", color = Muted, fontSize = 5.sp)
                    Slider(
                        value = channelGain.coerceIn(0f, 1f),
                        onValueChange = onGain,
                        modifier = Modifier.width(30.dp).height(18.dp),
                        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
                    )
                }
            }
            Row(Modifier.fillMaxWidth().height(15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(position), color = Muted, fontSize = 6.sp)
                if (duration > 0L) {
                    Slider(
                        value = position.coerceIn(0L, duration).toFloat(),
                        onValueChange = { onSeek(it.toLong()) },
                        valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
                        modifier = Modifier.weight(1f).height(15.dp).padding(horizontal = 3.dp),
                        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
                    )
                } else Spacer(Modifier.weight(1f))
                Text(formatTime(duration), color = Muted, fontSize = 6.sp)
            }
            Row(Modifier.fillMaxWidth().height(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (bpmReady) "SOURCE BPM" else analysisStatus.take(22), color = Muted, fontSize = 6.sp, maxLines = 1)
                Slider(
                    value = bpm.coerceIn(40f, 240f),
                    onValueChange = onBpm,
                    valueRange = 40f..240f,
                    modifier = Modifier.weight(1f).height(13.dp).padding(horizontal = 3.dp),
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
                )
                Text(if (beatGrid != null) "GRID ✓" else "GRID —", color = if (beatGrid != null) Color(0xFF43E8A5) else Muted, fontSize = 6.sp)
            }
        }
    }
}

@Composable
private fun MiniDeckButton(text: String, accent: Color, onClick: () -> Unit, active: Boolean = false) {
    Box(
        Modifier.fillMaxWidth().height(17.dp)
            .border(1.dp, accent.copy(alpha = if (active) .95f else .5f), RoundedCornerShape(4.dp))
            .background(if (active) accent.copy(alpha = .34f) else Color(0xFF030B17), RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun MixerPanel(
    modifier: Modifier,
    crossfade: Float,
    onCrossfade: (Float) -> Unit,
    tab: String,
    onTab: (String) -> Unit,
    gainA: Float,
    gainB: Float,
    onGainA: (Float) -> Unit,
    onGainB: (Float) -> Unit
) {
    Surface(modifier.border(1.dp, Color(0xFF235D9B), RoundedCornerShape(10.dp)), color = Color(0xFF081326), shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.fillMaxSize().padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("MIXER", "EQ", "FX").forEach { name ->
                    Box(
                        Modifier.weight(1f).height(19.dp)
                            .background(if (tab == name) Color(0xFF0875EA) else Color(0xFF111D30), RoundedCornerShape(4.dp))
                            .border(1.dp, if (tab == name) Blue else Color(0xFF33445B), RoundedCornerShape(4.dp))
                            .clickable { onTab(name) },
                        contentAlignment = Alignment.Center
                    ) { Text(name, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold) }
                }
            }
            if (tab == "MIXER") {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        MiniKnob("LOW", Blue)
                        MiniKnob("MID", Blue)
                        MiniKnob("HIGH", Blue)
                    }
                    LedMeter(Color(0xFF57ED55), Modifier.weight(1f).fillMaxHeight())
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        MiniKnob("LOW", Red)
                        MiniKnob("MID", Red)
                        MiniKnob("HIGH", Red)
                    }
                }
            } else if (tab == "EQ") {
                Text("CHANNEL LEVEL", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                Text("A", color = Blue, fontSize = 7.sp)
                Slider(value = gainA, onValueChange = onGainA, modifier = Modifier.fillMaxWidth().height(20.dp), colors = SliderDefaults.colors(thumbColor = Blue, activeTrackColor = Blue))
                Text("B", color = Red, fontSize = 7.sp)
                Slider(value = gainB, onValueChange = onGainB, modifier = Modifier.fillMaxWidth().height(20.dp), colors = SliderDefaults.colors(thumbColor = Red, activeTrackColor = Red))
            } else {
                Text("EFFECTS", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                listOf("FILTER", "ECHO", "REVERB").forEach { Text(it, color = Muted, fontSize = 7.sp) }
                Text("Select a pad", color = Blue, fontSize = 6.sp)
            }
            Text("CROSSFADE", color = Muted, fontSize = 6.sp)
            Slider(value = crossfade, onValueChange = onCrossfade, modifier = Modifier.fillMaxWidth().height(20.dp), colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Blue, inactiveTrackColor = Red))
        }
    }
}

@Composable
private fun MiniKnob(label: String, accent: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Canvas(Modifier.size(22.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(Color(0xFF15243A), size.minDimension * .43f, c)
            drawCircle(accent, size.minDimension * .43f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f))
            drawLine(Color.White, Offset(c.x, c.y), Offset(c.x, size.height * .12f), 1.7f, StrokeCap.Round)
        }
        Text(label, color = Color.White, fontSize = 5.sp)
    }
}

@Composable
private fun LedMeter(color: Color, modifier: Modifier) {
    Canvas(modifier.padding(horizontal = 2.dp)) {
        val columns = 2
        val rows = 10
        val gap = 2.dp.toPx()
        val barWidth = (size.width - gap * (columns - 1)) / columns
        val barHeight = (size.height - gap * (rows - 1)) / rows
        for (c in 0 until columns) for (r in 0 until rows) {
            val x = c * (barWidth + gap)
            val y = size.height - (r + 1) * barHeight - r * gap
            val tint = when {
                r < 6 -> color
                r < 8 -> Color(0xFFFFD84D)
                else -> Color(0xFFFF6A45)
            }
            drawRoundRect(tint.copy(alpha = if (r < 7 || c == 1) .95f else .65f), Offset(x, y), androidx.compose.ui.geometry.Size(barWidth, barHeight), androidx.compose.ui.geometry.CornerRadius(2f, 2f))
        }
    }
}

@Composable
private fun LibrarySidebar(modifier: Modifier, selected: String, onSelect: (String) -> Unit) {
    Surface(modifier.border(1.dp, Color(0xFF1456AA), RoundedCornerShape(8.dp)), color = Color(0xFF07172B), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.fillMaxSize().padding(3.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            val items = listOf(
                "Music Library" to Icons.Default.MusicNote,
                "Video Library" to Icons.Default.VideoLibrary,
                "Playlists" to Icons.Default.PlaylistPlay,
                "Folders" to Icons.Default.FolderOpen,
                "USB Storage" to Icons.Default.Usb,
                "Recordings" to Icons.Default.Mic,
                "Favorites" to Icons.Default.Favorite,
                "Online Music" to Icons.Default.CloudDownload
            )
            items.forEach { (name, icon) ->
                Row(
                    Modifier.fillMaxWidth().weight(1f)
                        .background(if (selected == name) Color(0xFF0759B5) else Color.Transparent, RoundedCornerShape(4.dp))
                        .clickable { onSelect(name) }.padding(horizontal = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(icon, null, tint = if (selected == name) Color.White else Color(0xFFB5C8E3), modifier = Modifier.size(12.dp))
                    Text(name, color = Color.White, fontSize = 6.sp, maxLines = 1, modifier = Modifier.padding(start = 3.dp))
                }
            }
        }
    }
}

private data class LibraryTrack(val title: String, val artist: String, val bpm: String, val key: String, val duration: String)

@Composable
private fun LibraryTable(
    modifier: Modifier,
    search: String,
    onSearch: (String) -> Unit,
    onImportA: () -> Unit,
    onImportB: () -> Unit,
    onRowClick: (String) -> Unit
) {
    val tracks = listOf(
        LibraryTrack("Mai Asali", "Auta MG Boy", "100.0", "G", "03:40"),
        LibraryTrack("Tauraruwa", "Ma Ilou Niger", "120.0", "D", "04:12"),
        LibraryTrack("Dafin So", "Nura M Inuwa", "118.0", "A", "03:58"),
        LibraryTrack("Maryama", "Hamisu Breaker", "115.0", "G", "04:30"),
        LibraryTrack("So Dangin Mutuwa", "Hamisu Breaker", "122.0", "F", "03:45"),
        LibraryTrack("Annabi Ne Sila", "Ma Ilou Niger", "117.0", "A", "04:20")
    )
    val visible = tracks.filter { it.title.contains(search, true) || it.artist.contains(search, true) }
    Surface(modifier.border(1.dp, Color(0xFF1456AA), RoundedCornerShape(8.dp)), color = Color(0xFF050F20), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = Color.White, modifier = Modifier.size(12.dp))
                OutlinedTextField(
                    value = search, onValueChange = onSearch,
                    modifier = Modifier.weight(1f).height(25.dp),
                    singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 8.sp),
                    placeholder = { Text("Search songs, artists...", fontSize = 7.sp, color = Muted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Blue, unfocusedBorderColor = Color(0xFF243C5A),
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        cursorColor = Blue
                    )
                )
                TinyFilter("ALL", true)
                TinyFilter("Audio", false)
                TinyFilter("Video", false)
                TinyFilter("Karaoke", false)
                Box(Modifier.size(18.dp).border(1.dp, Color(0xFF34557A), RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ViewList, null, tint = Color.White, modifier = Modifier.size(11.dp))
                }
            }
            Row(Modifier.fillMaxWidth().height(13.dp).background(Color(0xFF0C1D34)), verticalAlignment = Alignment.CenterVertically) {
                Text("#", color = Muted, fontSize = 6.sp, modifier = Modifier.width(15.dp))
                Text("Title", color = Muted, fontSize = 6.sp, modifier = Modifier.weight(1.45f))
                Text("Artist", color = Muted, fontSize = 6.sp, modifier = Modifier.weight(1.3f))
                Text("BPM", color = Muted, fontSize = 6.sp, modifier = Modifier.width(34.dp))
                Text("Key", color = Muted, fontSize = 6.sp, modifier = Modifier.width(20.dp))
                Text("Duration", color = Muted, fontSize = 6.sp, modifier = Modifier.width(36.dp))
            }
            visible.take(6).forEachIndexed { index, track ->
                Row(
                    Modifier.fillMaxWidth().weight(1f)
                        .background(if (index == 0) Color(0xFF064FA6) else if (index % 2 == 0) Color(0xFF09192D) else Color(0xFF061224), RoundedCornerShape(2.dp))
                        .clickable { onRowClick(track.title) }.padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text((index + 1).toString(), color = Muted, fontSize = 7.sp, modifier = Modifier.width(15.dp))
                    Row(Modifier.weight(1.45f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(15.dp).background(Color(0xFF14375B), RoundedCornerShape(3.dp)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.MusicNote, null, tint = Blue, modifier = Modifier.size(10.dp))
                        }
                        Text(track.title, color = Color.White, fontSize = 7.sp, maxLines = 1, modifier = Modifier.padding(start = 3.dp))
                    }
                    Text(track.artist, color = Color(0xFFD4DFEE), fontSize = 7.sp, maxLines = 1, modifier = Modifier.weight(1.3f))
                    Text(track.bpm, color = Color(0xFF55D8FF), fontSize = 7.sp, modifier = Modifier.width(34.dp))
                    Text(track.key, color = Color.White, fontSize = 7.sp, modifier = Modifier.width(20.dp))
                    Text(track.duration, color = Color.White, fontSize = 7.sp, modifier = Modifier.width(36.dp))
                }
            }
            if (visible.isEmpty()) Text("No matching demo tracks • import audio below", color = Muted, fontSize = 7.sp)
            Row(Modifier.fillMaxWidth().height(19.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onImportA, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(0.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF073D80))) {
                    Text("＋ LOAD TO DECK A", fontSize = 7.sp)
                }
                Button(onClick = onImportB, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(0.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7A1536))) {
                    Text("＋ LOAD TO DECK B", fontSize = 7.sp)
                }
            }
        }
    }
}

@Composable
private fun TinyFilter(label: String, selected: Boolean) {
    Box(Modifier.padding(horizontal = 1.dp).background(if (selected) Color(0xFF075BC1) else Color(0xFF101B2C), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 6.sp, maxLines = 1)
    }
}

@Composable
private fun SamplerPanel(
    modifier: Modifier,
    activeTab: String,
    onTab: (String) -> Unit,
    selectedPad: String,
    onPad: (String) -> Unit
) {
    Surface(modifier.border(1.dp, Color(0xFF6A2BA6), RoundedCornerShape(8.dp)), color = Color(0xFF0A1024), shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.fillMaxSize().padding(3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().height(18.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("Sampler", "Effects", "Pad FX").forEach {
                    Box(Modifier.weight(1f).fillMaxHeight().background(if (activeTab == it) Color(0xFF075AC2) else Color(0xFF101B30), RoundedCornerShape(4.dp)).clickable { onTab(it) }, contentAlignment = Alignment.Center) {
                        Text(it, color = Color.White, fontSize = 6.sp, maxLines = 1)
                    }
                }
            }
            val pads = if (activeTab == "Effects") listOf("Echo", "Reverb", "Filter", "Flanger", "Brake", "Roll", "Phaser", "Delay")
                       else if (activeTab == "Pad FX") listOf("Vinyl", "Brake", "Backspin", "Jet", "Roll", "Echo", "Dub", "Gate")
                       else listOf("Air Horn", "Applause", "Laugh", "Explosion", "Kick", "Snare", "Hi-Hat", "Bass")
            val glyphs = if (activeTab == "Sampler") listOf("📣", "👏", "☺", "✹", "◉", "▤", "✦", "▥") else listOf("◉", "✧", "◌", "✦", "↻", "≋", "◍", "◇")
            for (row in 0..1) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (col in 0..3) {
                        val index = row * 4 + col
                        val name = pads[index]
                        val colors = listOf(Color(0xFFFF2D55), Color(0xFFFFD34E), Color(0xFF35E96A), Color(0xFFB34CFF), Blue, Color(0xFF32D95C), Color(0xFFFF972F), Color(0xFFFF36C7))
                        val tint = colors[index]
                        Column(
                            Modifier.weight(1f).fillMaxHeight()
                                .border(1.dp, tint, RoundedCornerShape(5.dp))
                                .background(if (selectedPad == name) tint.copy(alpha = .25f) else Color(0xFF020916), RoundedCornerShape(5.dp))
                                .clickable { onPad(name) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(glyphs[index], color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(name, color = Color.White, fontSize = 6.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(
    modifier: Modifier,
    notice: String,
    recording: Boolean,
    onAutoMix: () -> Unit,
    onTransition: () -> Unit,
    onRecord: () -> Unit
) {
    Surface(modifier.border(1.dp, Color(0xFF1A58AA), RoundedCornerShape(8.dp)), color = Color(0xFF050B18), shape = RoundedCornerShape(8.dp)) {
        Row(Modifier.fillMaxSize().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("▮▮▮▮", color = Color(0xFFCA4CFF), fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("CPU 24%  ●", color = Color(0xFF77EA88), fontSize = 7.sp, maxLines = 1)
            Text(notice, color = Color(0xFFB7C8DE), fontSize = 6.sp, maxLines = 1, modifier = Modifier.weight(1f))
            FooterButton("▶  AUTO MIX", Color(0xFF24D36F), onAutoMix)
            FooterButton("»  TRANSITION", Blue, onTransition)
            FooterButton("●  ${if (recording) "STOP" else "REC"}", if (recording) Color(0xFFFFAA44) else Red, onRecord)
            Text("14:37:25", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Icon(Icons.Default.Fullscreen, null, tint = Muted, modifier = Modifier.size(13.dp))
        }
    }
}

@Composable
private fun FooterButton(label: String, accent: Color, onClick: () -> Unit) {
    Box(Modifier.border(1.dp, accent, RoundedCornerShape(6.dp)).background(Color(0xFF0B1526), RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
