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
    // (not blindly the first row); retry a few frames like GetInfoDialog.
    val rowFocus = remember { GuestLevel.entries.map { FocusRequester() } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            colors = SurfaceDefaults.colors(containerColor = Color(0xFF1B1B1D)),
            modifier = Modifier.width(700.dp),
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    // Left: QR + link (token rotates on open). Kept compact so the right column
                    // gets the room its hints need.
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        GuestQr(url)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            url, fontSize = 10.sp, color = Color(0xFF6E6E70), maxLines = 2,
                            modifier = Modifier.width(188.dp),
                        )
                    }
                    // Right: title + a segmented permission picker. Wider than before so every hint
                    // shows in full (they were being cut off). Selected row = red-tint fill + check,
                    // hairline dividers between rows — Apple-style.
                    Column(Modifier.weight(1f)) {
                        Text(com.applemusicktv.util.tr("Guest Queue", "访客点歌"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            com.applemusicktv.util.tr("Scan with a phone to search and add songs to the queue.", "使用手机扫码即可搜索并添加歌曲到待播清单。"),
                            fontSize = 12.sp, color = Color(0xFF9A9A9C),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            com.applemusicktv.util.tr("GUESTS MAY", "访客权限"),
                            fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF808082),
                            letterSpacing = 0.8.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)),
                        ) {
                            GuestLevel.entries.forEachIndexed { i, l ->
                                val selected = l == level
                                val icon = when (l) {
                                    GuestLevel.OFF -> com.applemusicktv.ui.components.Glyph.CLOSE
                                    GuestLevel.ADD -> com.applemusicktv.ui.components.Glyph.PLUS
                                    GuestLevel.REORDER -> com.applemusicktv.ui.components.Glyph.QUEUE
                                    GuestLevel.TRANSPORT -> com.applemusicktv.ui.components.Glyph.PLAY
                                }
                                if (i > 0) Box(
                                    Modifier.fillMaxWidth().padding(start = 48.dp).height(1.dp).background(Color(0x12FFFFFF)),
                                )
                                AmClickBox(
                                    onClick = { guestPrefs.setLevel(l) },
                                    shape = RoundedCornerShape(if (i == 0) 12.dp else 0.dp),
                                    containerColor = if (selected) Color(0x24FA233B) else Color.Transparent,
                                    focusedColor = if (selected) Color(0x3AFA233B) else Color(0x1FFFFFFF),
                                    modifier = Modifier.fillMaxWidth().focusRequester(rowFocus[i]),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(Modifier.width(30.dp), contentAlignment = Alignment.CenterStart) {
                                            com.applemusicktv.ui.components.Icon(
                                                icon, size = 17.dp,
                                                color = if (selected) Color(0xFFFA233B) else Color(0xFFC0C0C4),
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(l.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
                                            Text(l.hint, fontSize = 11.sp, color = Color(0xFF9A9A9C))
                                        }
                                        if (selected) com.applemusicktv.ui.components.Icon(
                                            com.applemusicktv.ui.components.Glyph.CHECK, size = 15.dp, color = Color(0xFFFA233B))
                                    }
                                }
                            }
                        }
                    }
                }
                AmClickBox(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    containerColor = Color(0xFFFA233B), focusedColor = Color(0xFFFF3B51),
                    focusedScale = 1.03f,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 13.dp), Alignment.Center) {
                        Text(com.applemusicktv.util.tr("Done", "完成"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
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
            Modifier.size(196.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(22.dp),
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
