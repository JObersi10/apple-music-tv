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
    // One requester per level row so initial focus can land on the SELECTED level
    // (not blindly the first row); retry a few frames like GetInfoDialog — a single
    // request on first composition can fire before attach and lose focus entirely.
    val rowFocus = remember { GuestLevel.entries.map { FocusRequester() } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = SurfaceDefaults.colors(containerColor = Color(0xFF1C1C1E)),
            modifier = Modifier.width(640.dp),
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    // Left: QR + link (unchanged behaviour — token rotates on open).
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        GuestQr(url)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            url, fontSize = 10.sp, color = Color(0xFF777777), maxLines = 2,
                            modifier = Modifier.width(190.dp),
                        )
                    }
                    // Right: options, styled exactly like the Now Playing \u22ef menu
                    // (NpMenuItem): 26dp icon slot, label + secondary line, red check
                    // on the selected row, \u2014same focused fill. Each level carries its
                    // own hint inline instead of one shared line under the list.
                    Column(Modifier.weight(1f)) {
                        Text("Guest Queue", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(
                            "Scan with a phone to search and add songs to the queue.",
                            fontSize = 12.sp, color = Color(0xFF999999),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Guests may",
                            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF888888),
                        )
                        Spacer(Modifier.height(4.dp))
                        GuestLevel.entries.forEachIndexed { i, l ->
                            val selected = l == level
                            val icon = when (l) {
                                GuestLevel.OFF -> com.applemusicktv.ui.components.Glyph.CLOSE
                                GuestLevel.ADD -> com.applemusicktv.ui.components.Glyph.PLUS
                                GuestLevel.REORDER -> com.applemusicktv.ui.components.Glyph.QUEUE
                                GuestLevel.TRANSPORT -> com.applemusicktv.ui.components.Glyph.PLAY
                            }
                            AmClickBox(
                                onClick = { guestPrefs.setLevel(l) },
                                shape = RoundedCornerShape(8.dp),
                                containerColor = Color.Transparent,
                                focusedColor = Color(0xFF2E2E30),
                                modifier = Modifier.fillMaxWidth().focusRequester(rowFocus[i]),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.width(26.dp), contentAlignment = Alignment.CenterStart) {
                                        com.applemusicktv.ui.components.Icon(
                                            icon, size = 16.dp,
                                            color = if (selected) Color(0xFFFA233B) else Color(0xFFC0C0C4),
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(l.label, fontSize = 14.sp, color = Color.White)
                                        Text(l.hint, fontSize = 10.5.sp, color = Color(0xFF888888), maxLines = 2)
                                    }
                                    if (selected) com.applemusicktv.ui.components.Icon(
                                        com.applemusicktv.ui.components.Glyph.CHECK, size = 14.dp, color = Color(0xFFFA233B))
                                }
                            }
                        }
                    }
                }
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
        LaunchedEffect(Unit) {
            val target = rowFocus[GuestLevel.entries.indexOf(level).coerceIn(0, rowFocus.lastIndex)]
            repeat(20) {
                if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect
                kotlinx.coroutines.delay(16)
            }
        }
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
