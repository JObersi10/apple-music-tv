package com.applemusicktv.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.*
import com.applemusicktv.data.GuestLevel
import com.applemusicktv.data.GuestQueuePreferences
import com.applemusicktv.ui.components.AmClickBox
import com.applemusicktv.util.QrCode

/**
 * Guest Queue (S6) — scan-to-join QR for a phone browser. The URL carries a token that rotates
 * every time this dialog is shown ([GuestQueuePreferences.rotateToken]), so old screenshots stop
 * working. The permission level stepper here is what InAppWebServer enforces on /guest*.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun GuestQueueDialog(
    guestPrefs: GuestQueuePreferences,
    serverUrl: String,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) { guestPrefs.rotateToken() }
    val level by guestPrefs.level.collectAsState()
    val token by guestPrefs.token.collectAsState()
    val url = remember(serverUrl, token) { "$serverUrl/guest?t=$token" }
    val firstFocus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = Color(0xFF1C1C1E)),
            modifier = Modifier.width(440.dp),
        ) {
            Column(
                Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Guest Queue", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "Scan with a phone to search and add songs to the queue.",
                    fontSize = 12.sp, color = Color(0xFF999999),
                )
                GuestQr(url)
                Text(url, fontSize = 11.sp, color = Color(0xFF777777), maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Guests may:",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                    modifier = Modifier.align(Alignment.Start),
                )
                GuestLevel.entries.forEachIndexed { i, l ->
                    val selected = l == level
                    AmClickBox(
                        onClick = { guestPrefs.setLevel(l) },
                        shape = RoundedCornerShape(8.dp),
                        containerColor = if (selected) Color(0x33FA233B) else Color.Transparent,
                        focusedColor = Color(0xFF2C2C2E),
                        modifier = Modifier.fillMaxWidth()
                            .then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(l.label, fontSize = 14.sp, color = Color.White, modifier = Modifier.weight(1f))
                            if (selected) Text("✓", fontSize = 15.sp, color = Color(0xFFFA233B))
                        }
                    }
                }
                Text(level.hint, fontSize = 11.sp, color = Color(0xFF888888))
                AmClickBox(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(10.dp),
                    containerColor = Color(0xFF2A2A2C), focusedColor = Color(0xFFFA233B),
                    focusedScale = 1.05f,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), Alignment.Center) {
                        Text("Done", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    }
}

/** QR on a white card with a quiet zone (same drawing as the onboarding sign-in QR). */
@Composable
private fun GuestQr(url: String) {
    val matrix = remember(url) { url.takeIf { it.isNotBlank() }?.let { QrCode.encode(it) } }
    if (matrix != null) {
        Box(
            Modifier.size(210.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(24.dp),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val n = matrix.size
                val cell = size.minDimension / n
                for (r in 0 until n) for (c in 0 until n) {
                    if (!matrix[r][c]) continue
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(c * cell, r * cell),
                        size = Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}
