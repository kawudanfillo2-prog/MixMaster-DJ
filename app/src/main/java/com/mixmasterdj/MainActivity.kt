package com.mixmasterdj

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

@Composable
fun MixMasterApp() {
    var bpmA by remember { mutableFloatStateOf(100f) }
    var bpmB by remember { mutableFloatStateOf(120f) }
    var playingA by remember { mutableStateOf(false) }
    var playingB by remember { mutableStateOf(false) }
    var crossfade by remember { mutableFloatStateOf(0.5f) }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Back, surface = Panel, primary = Blue
    )) {
        Surface(Modifier.fillMaxSize(), color = Back) {
            Column(
                Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Headphones, null, tint = Blue, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("MixMaster DJ", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
                        Text("MIX • CREATE • ENJOY", color = Muted, fontSize = 10.sp)
                    }
                    Icon(Icons.Default.LibraryMusic, null, tint = Muted)
                    Spacer(Modifier.width(14.dp))
                    Icon(Icons.Default.Settings, null, tint = Muted)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckPanel("DECK A", "Mai Asali", "Auta MG Boy", bpmA, Blue,
                        playingA, onPlay = { playingA = !playingA },
                        onSync = { bpmA = bpmB }, onBpm = { bpmA = it },
                        modifier = Modifier.weight(1f))
                    DeckPanel("DECK B", "Tauraruwa", "Ma Ilou Niger", bpmB, Red,
                        playingB, onPlay = { playingB = !playingB },
                        onSync = { bpmB = bpmA }, onBpm = { bpmB = it },
                        modifier = Modifier.weight(1f))
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("MASTER MIXER", color = Color.White, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            listOf("GAIN", "HIGH", "MID", "LOW").forEach {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.Tune, null, tint = Blue, modifier = Modifier.size(25.dp))
                                    Text(it, color = Muted, fontSize = 10.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("CROSSFADER", color = Muted, fontSize = 10.sp)
                        Slider(value = crossfade, onValueChange = { crossfade = it },
                            colors = SliderDefaults.colors(thumbColor = Blue, activeTrackColor = Blue))
                    }
                }

                Card(colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("MUSIC LIBRARY", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            FilledTonalButton(onClick = { }) { Icon(Icons.Default.FileUpload, null); Text(" Upload") }
                        }
                        OutlinedTextField(value = "", onValueChange = {}, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search tracks…") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                            singleLine = true)
                        TrackRow("Mai Asali", "Auta MG Boy", "100 BPM", Blue)
                        TrackRow("Tauraruwa", "Ma Ilou Niger", "120 BPM", Red)
                        TrackRow("Dafin So", "Nura M Inuwa", "118 BPM", Blue)
                        TrackRow("Maryama", "Hamisu Breaker", "115 BPM", Red)
                        Spacer(Modifier.weight(1f))
                        Text("Prototype interface • Audio engine integration is the next milestone",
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
    label: String, title: String, artist: String, bpm: Float, accent: Color,
    playing: Boolean, onPlay: () -> Unit, onSync: () -> Unit, onBpm: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(label, color = accent, fontWeight = FontWeight.Black)
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(artist, color = Muted, fontSize = 12.sp)
            Text("%.1f BPM".format(bpm), color = accent, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Box(Modifier.fillMaxWidth().height(48.dp).background(Color(0xFF071426), RoundedCornerShape(8.dp))
                .border(1.dp, accent.copy(alpha = .45f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center) {
                Text("〰 〰〰 〰〰〰 〰〰 〰", color = accent, fontSize = 20.sp)
            }
            Text("PITCH", color = Muted, fontSize = 10.sp)
            Slider(value = bpm, onValueChange = onBpm, valueRange = 70f..180f,
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
            Button(onClick = onSync, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = accent)) {
                Icon(Icons.Default.Sync, null); Spacer(Modifier.width(4.dp)); Text("SYNC")
            }
            OutlinedButton(onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                Text(if (playing) "PAUSE" else "PLAY")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = {}) { Text("CUE", color = accent) }
                TextButton(onClick = {}) { Text("LOOP", color = accent) }
            }
        }
    }
}

@Composable
private fun TrackRow(title: String, artist: String, bpm: String, accent: Color) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF0A1425), RoundedCornerShape(8.dp)).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.MusicNote, null, tint = accent)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(artist, color = Muted, fontSize = 11.sp)
        }
        Text(bpm, color = accent, fontSize = 12.sp)
        IconButton(onClick = {}) { Icon(Icons.Default.AddCircle, null, tint = accent) }
    }
}

@Composable
private fun NavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Blue)
        Text(label, color = Muted, fontSize = 10.sp)
    }
}
