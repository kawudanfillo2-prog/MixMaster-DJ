package com.mixmasterdj

import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
        setContent { MixMasterLaunch() }
    }
}

private data class TrackInfo(val title: String, val durationMs: Long)

private fun readTrackInfo(context: android.content.Context, uri: Uri): TrackInfo {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: (uri.lastPathSegment?.substringAfterLast('/') ?: "Loaded audio")
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        TrackInfo(title, duration)
    } catch (_: Exception) {
        TrackInfo(uri.lastPathSegment?.substringAfterLast('/') ?: "Loaded audio", 0L)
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

    MaterialTheme(colorScheme = darkColorScheme(background = Back, surface = Panel, primary = Blue)) {
        Surface(Modifier.fillMaxSize(), color = Back) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Headphones, null, tint = Blue, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("MixMaster DJ", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        Text("DUAL DECK AUDIO • BETA", color = Muted, fontSize = 10.sp)
                        Text(syncMessage, color = Blue, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Icon(Icons.Default.Settings, null, tint = Muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckPanel("DECK A", titleA, bpmA, bpmA * rateA, rateA, gainA, { gainA = it }, analysisStatusA, bpmReadyA, Blue, playingA, positionA, durationA, waveformA, previewSecondsA, gridA,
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
                                    isLoaded = loadedA,
                                    isPlaying = playingA,
                                    beatGrid = gridA
                                ),
                                deckB = DeckSyncSnapshot(
                                    sourceBpm = if (bpmReadyB) bpmB.toDouble() else null,
                                    playbackRate = rateB.toDouble(),
                                    positionSeconds = playerB.currentPosition.coerceAtLeast(0L) / 1000.0,
                                    durationSeconds = if (durationB > 0L) durationB / 1000.0 else Double.POSITIVE_INFINITY,
                                    isLoaded = loadedB,
                                    isPlaying = playingB,
                                    beatGrid = gridB
                                )
                            )
                            if (decision.canApply && decision.playbackRate != null) {
                                activeFollower = DeckSide.A
                                rateA = decision.playbackRate.toFloat()
                                playerA.setPlaybackSpeed(rateA)
                                decision.seekToSeconds?.let {
                                    val targetMs = (it * 1000.0).toLong()
                                    playerA.seekTo(targetMs)
                                    positionA = targetMs
                                }
                            }
                            syncMessage = decision.message
                        },
                        onBpm = {
                            analysisGenerationA += 1
                            bpmA = it
                            bpmReadyA = true
                            gridA = gridA?.copy(bpm = it.toDouble())
                            analysisStatusA = "MANUAL BPM • GRID PHASE RETAINED"
                        },
                        onPitch = { rateA = it; playerA.setPlaybackSpeed(it); if (activeFollower == DeckSide.A) activeFollower = null },
                        modifier = Modifier.weight(1f))
                    DeckPanel("DECK B", titleB, bpmB, bpmB * rateB, rateB, gainB, { gainB = it }, analysisStatusB, bpmReadyB, Red, playingB, positionB, durationB, waveformB, previewSecondsB, gridB,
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
                                    isLoaded = loadedA,
                                    isPlaying = playingA,
                                    beatGrid = gridA
                                ),
                                deckB = DeckSyncSnapshot(
                                    sourceBpm = if (bpmReadyB) bpmB.toDouble() else null,
                                    playbackRate = rateB.toDouble(),
                                    positionSeconds = playerB.currentPosition.coerceAtLeast(0L) / 1000.0,
                                    durationSeconds = if (durationB > 0L) durationB / 1000.0 else Double.POSITIVE_INFINITY,
                                    isLoaded = loadedB,
                                    isPlaying = playingB,
                                    beatGrid = gridB
                                )
                            )
                            if (decision.canApply && decision.playbackRate != null) {
                                activeFollower = DeckSide.B
                                rateB = decision.playbackRate.toFloat()
                                playerB.setPlaybackSpeed(rateB)
                                decision.seekToSeconds?.let {
                                    val targetMs = (it * 1000.0).toLong()
                                    playerB.seekTo(targetMs)
                                    positionB = targetMs
                                }
                            }
                            syncMessage = decision.message
                        },
                        onBpm = {
                            analysisGenerationB += 1
                            bpmB = it
                            bpmReadyB = true
                            gridB = gridB?.copy(bpm = it.toDouble())
                            analysisStatusB = "MANUAL BPM • GRID PHASE RETAINED"
                        },
                        onPitch = { rateB = it; playerB.setPlaybackSpeed(it); if (activeFollower == DeckSide.B) activeFollower = null },
                        modifier = Modifier.weight(1f))
                }
                Card(colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("MASTER MIXER", color = Color.White, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            listOf("GAIN", "HIGH", "MID", "LOW").forEach {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.Tune, null, tint = Blue, modifier = Modifier.size(22.dp))
                                    Text(it, color = Muted, fontSize = 10.sp)
                                }
                            }
                        }
                        Text("CROSSFADER", color = Muted, fontSize = 10.sp)
                        Slider(value = crossfade, onValueChange = { crossfade = it },
                            colors = SliderDefaults.colors(thumbColor = Blue, activeTrackColor = Blue))
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("MUSIC LIBRARY", color = Color.White, fontWeight = FontWeight.Bold)
                        FilledTonalButton(onClick = { activeDeck = 0; pickAudio.launch(arrayOf("audio/*", "video/*")) },
                            modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.FileUpload, null); Text(" IMPORT AUDIO TO DECK A")
                        }
                        FilledTonalButton(onClick = { activeDeck = 1; pickAudio.launch(arrayOf("audio/*", "video/*")) },
                            modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.FileUpload, null); Text(" IMPORT AUDIO TO DECK B")
                        }
                        Text("Imported tracks display their embedded title and duration when available. Use each deck's seek bar to jump through its track.",
                            color = Muted, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Text("Media3 playback • embedded metadata • live position and seek",
                            color = Muted, fontSize = 10.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    NavItem("MIX", Icons.Default.GraphicEq)
                    NavItem("LIBRARY", Icons.Default.LibraryMusic)
                    NavItem("FX", Icons.Default.AutoAwesome)
                    NavItem("RECORD", Icons.Default.FiberManualRecord)
                }
            }
        }
    }
}

@Composable
private fun DeckPanel(
    label: String, title: String, bpm: Float, effectiveBpm: Float, pitchRate: Float, channelGain: Float, onGain: (Float) -> Unit, analysisStatus: String, bpmReady: Boolean,
    accent: Color, playing: Boolean,
    position: Long, duration: Long,
    waveform: List<Float>, analyzedSeconds: Float, beatGrid: BeatGrid?,
    onLoad: () -> Unit, onPlay: () -> Unit, onSeek: (Long) -> Unit,
    onSetCue: () -> Unit, onCue: () -> Unit, loopActive: Boolean, onLoop: () -> Unit,
    onSync: () -> Unit, onBpm: (Float) -> Unit, onPitch: (Float) -> Unit, modifier: Modifier = Modifier
) {
    Card(modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = accent, fontWeight = FontWeight.Black)
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2)
            val bpmLabel = when {
                bpmReady -> "%.1f BPM".format(effectiveBpm)
                analysisStatus.contains("ANALYZING") -> "ANALYZING BPM..."
                else -> "BPM NOT READY"
            }
            Text(bpmLabel, color = accent, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Text(analysisStatus, color = Muted, fontSize = 8.sp, maxLines = 2)
            Text("WAVEFORM + BEAT GRID • FIRST %.0fs".format(analyzedSeconds), color = Muted, fontSize = 8.sp)
            Canvas(
                Modifier.fillMaxWidth().height(42.dp)
                    .background(Color(0xFF071426), RoundedCornerShape(8.dp))
                    .border(1.dp, accent.copy(alpha = .45f), RoundedCornerShape(8.dp))
            ) {
                val middle = size.height / 2f
                if (waveform.isNotEmpty()) {
                    val slotWidth = size.width / waveform.size
                    waveform.forEachIndexed { index, peak ->
                        val x = (index + 0.5f) * slotWidth
                        val halfHeight = (peak.coerceIn(0f, 1f) * size.height * 0.46f).coerceAtLeast(1.5f)
                        drawLine(
                            color = accent.copy(alpha = 0.82f),
                            start = Offset(x, middle - halfHeight),
                            end = Offset(x, middle + halfHeight),
                            strokeWidth = (slotWidth * 0.62f).coerceAtLeast(1f),
                            cap = StrokeCap.Round
                        )
                    }
                }
                val grid = beatGrid?.takeIf { it.isUsable() && analyzedSeconds > 0f }
                if (grid != null) {
                    var beatTime = grid.firstDownbeatSeconds
                    var beatNumber = 0
                    while (beatTime < analyzedSeconds && beatNumber < 512) {
                        if (beatTime >= 0.0) {
                            val x = (beatTime / analyzedSeconds.toDouble()).toFloat() * size.width
                            val isBarBeat = beatNumber % grid.beatsPerBar == 0
                            drawLine(
                                color = if (isBarBeat) Color.White.copy(alpha = 0.82f) else accent.copy(alpha = 0.38f),
                                start = Offset(x, if (isBarBeat) 1f else size.height * 0.22f),
                                end = Offset(x, if (isBarBeat) size.height - 1f else size.height * 0.78f),
                                strokeWidth = if (isBarBeat) 1.5f else 0.8f
                            )
                        }
                        beatTime += 60.0 / grid.bpm
                        beatNumber++
                    }
                }
                if (analyzedSeconds > 0f && position.toFloat() <= analyzedSeconds * 1000f) {
                    val x = (position.toFloat() / (analyzedSeconds * 1000f)).coerceIn(0f, 1f) * size.width
                    drawLine(
                        color = Color.White,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.5f,
                        cap = StrokeCap.Round
                    )
                }
            }
            // Visual jog platter based on the supplied MixMaster DJ reference.
            // Playback remains controlled by the deck transport; this is the first UI pass.
            Box(Modifier.fillMaxWidth().height(92.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxHeight().aspectRatio(1f)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension * 0.46f
                    drawCircle(Color(0xFF050914), r, c)
                    drawCircle(accent.copy(alpha = 0.95f), r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))
                    drawCircle(Color(0xFF14243A), r * 0.78f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
                    drawCircle(accent.copy(alpha = 0.35f), r * 0.60f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
                    for (tick in 0 until 48) {
                        val angle = tick * (Math.PI / 24.0)
                        val outer = r * 0.91f
                        val inner = if (tick % 4 == 0) r * 0.75f else r * 0.83f
                        val x1 = c.x + kotlin.math.cos(angle).toFloat() * inner
                        val y1 = c.y + kotlin.math.sin(angle).toFloat() * inner
                        val x2 = c.x + kotlin.math.cos(angle).toFloat() * outer
                        val y2 = c.y + kotlin.math.sin(angle).toFloat() * outer
                        drawLine(accent.copy(alpha = if (tick % 4 == 0) 0.95f else 0.45f), Offset(x1, y1), Offset(x2, y2), strokeWidth = if (tick % 4 == 0) 2f else 1f)
                    }
                    drawCircle(Color(0xFF09172A), r * 0.43f, c)
                    drawCircle(accent.copy(alpha = 0.8f), r * 0.43f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
                }
                Text("MM  •  JOG", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black)
            }
            Text("PITCH / TEMPO FADER  •  %.0f%%".format(pitchRate * 100f), color = Muted, fontSize = 9.sp)
            Slider(value = pitchRate.coerceIn(0.5f, 2f), onValueChange = onPitch, valueRange = 0.5f..2f,
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
            Text("CHANNEL GAIN  •  %.0f%%".format(channelGain * 100f), color = Muted, fontSize = 9.sp)
            Slider(value = channelGain.coerceIn(0f, 1f), onValueChange = onGain, valueRange = 0f..1f,
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
            Text("SOURCE BPM • MANUAL OVERRIDE", color = Muted, fontSize = 9.sp)
            Slider(value = bpm.coerceIn(40f, 240f), onValueChange = onBpm, valueRange = 40f..240f,
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
            Text("TRACK POSITION", color = Muted, fontSize = 9.sp)
            val seekMax = duration.coerceAtLeast(1L).toFloat()
            Slider(value = position.coerceIn(0L, seekMax.toLong()).toFloat(),
                onValueChange = { if (duration > 0L) onSeek(it.toLong()) },
                valueRange = 0f..seekMax, enabled = duration > 0L,
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime(position), color = Muted, fontSize = 10.sp)
                Text(formatTime(duration), color = Muted, fontSize = 10.sp)
            }
            Button(onClick = onSync, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = accent)) {
                Icon(Icons.Default.Sync, null); Text("SYNC")
            }
            OutlinedButton(onClick = onLoad, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.FolderOpen, null); Text("LOAD")
            }
            OutlinedButton(onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                Text(if (playing) "PAUSE" else "PLAY")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = onSetCue, modifier = Modifier.weight(1f)) { Text("SET CUE") }
                OutlinedButton(onClick = onCue, modifier = Modifier.weight(1f)) { Text("CUE") }
            }
            OutlinedButton(onClick = onLoop, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = if (loopActive) accent else Muted)) {
                Icon(Icons.Default.Repeat, null)
                Text(if (loopActive) "4s LOOP ON" else "4s LOOP")
            }
        }
    }
}

@Composable
private fun NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Blue)
        Text(label, color = Muted, fontSize = 10.sp)
    }
}
