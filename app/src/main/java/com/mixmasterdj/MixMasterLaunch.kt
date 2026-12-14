package com.mixmasterdj

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * First-run home screen. The user selects their exact MixMaster screenshot once;
 * Android persists permission to the original image URI and the app displays it
 * in its native 16:9 ratio without cropping, recoloring, or redrawing.
 */
@Composable
fun MixMasterLaunch() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mixmaster_home", android.content.Context.MODE_PRIVATE) }
    var imageUriText by remember { mutableStateOf(prefs.getString("home_image_uri", null)) }
    var openStudio by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            prefs.edit().putString("home_image_uri", uri.toString()).apply()
            imageUriText = uri.toString()
            openStudio = false
        }
    }

    if (openStudio) {
        MixMasterApp()
        return
    }

    val selectedUri = imageUriText?.let { runCatching { Uri.parse(it) }.getOrNull() }
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(initialValue = null, selectedUri) {
        value = if (selectedUri == null) null else withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(selectedUri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    if (bitmap == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color(0xFF050914)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text("MIXMASTER DJ", color = Color(0xFF00B7FF), fontSize = 30.sp, fontWeight = FontWeight.Black)
                Text(
                    "Zaɓi ainihin hoton fuskar MixMaster DJ da ka kawo. Za a nuna shi cikakke ba tare da yanke shi ba.",
                    color = Color.White, fontSize = 16.sp
                )
                Button(onClick = { imagePicker.launch(arrayOf("image/*")) }) {
                    Text("ZAƁI HOTON DAGA GALLERY")
                }
            }
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val aspect = 16f / 9f
        val screenAspect = maxWidth.value / maxHeight.value
        val imageWidth: Dp = if (screenAspect > aspect) maxHeight * aspect else maxWidth
        val imageHeight: Dp = imageWidth / aspect
        val startX = (maxWidth - imageWidth) / 2
        val startY = (maxHeight - imageHeight) / 2

        Image(
            bitmap = bitmap!!,
            contentDescription = "MixMaster DJ original home-screen image",
            modifier = Modifier.offset(x = startX, y = startY).size(imageWidth, imageHeight),
            contentScale = ContentScale.FillBounds
        )

        // Transparent touch zones are aligned against the original 1536x864 artwork.
        val aPlayX = startX + imageWidth * 0.015f
        val aPlayY = startY + imageHeight * 0.415f
        val bPlayX = startX + imageWidth * 0.625f
        val bPlayY = aPlayY
        val zoneW = imageWidth * 0.061f
        val zoneH = imageHeight * 0.055f
        ClickZone(aPlayX, aPlayY, zoneW, zoneH) { openStudio = true }
        ClickZone(aPlayX, startY + imageHeight * 0.474f, zoneW, zoneH) { openStudio = true }
        ClickZone(bPlayX, bPlayY, zoneW, zoneH) { openStudio = true }
        ClickZone(bPlayX, startY + imageHeight * 0.474f, zoneW, zoneH) { openStudio = true }

        // Library, beat-grid, auto-mix and transition regions enter the functional studio.
        ClickZone(startX + imageWidth * 0.68f, startY, imageWidth * 0.10f, imageHeight * 0.09f) { openStudio = true }
        ClickZone(startX + imageWidth * 0.31f, startY + imageHeight * 0.55f, imageWidth * 0.08f, imageHeight * 0.08f) { openStudio = true }
        ClickZone(startX + imageWidth * 0.92f, startY + imageHeight * 0.55f, imageWidth * 0.075f, imageHeight * 0.08f) { openStudio = true }
        ClickZone(startX + imageWidth * 0.29f, startY + imageHeight * 0.94f, imageWidth * 0.14f, imageHeight * 0.06f) { openStudio = true }
        ClickZone(startX + imageWidth * 0.44f, startY + imageHeight * 0.94f, imageWidth * 0.14f, imageHeight * 0.06f) { openStudio = true }

        // Small, unobtrusive access to real controls; does not alter the screenshot pixels.
        ClickZone(startX + imageWidth * 0.82f, startY + imageHeight * 0.925f, imageWidth * 0.17f, imageHeight * 0.07f) { openStudio = true }
        ClickZone(startX, startY + imageHeight * 0.01f, imageWidth * 0.08f, imageHeight * 0.08f) { imagePicker.launch(arrayOf("image/*")) }
    }
}

@Composable
private fun ClickZone(left: Dp, top: Dp, width: Dp, height: Dp, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .offset(x = left, y = top)
            .size(width, height)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick
            )
    )
}
