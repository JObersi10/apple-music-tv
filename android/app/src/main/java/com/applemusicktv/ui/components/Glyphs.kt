package com.applemusicktv.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.applemusicktv.R

/**
 * UI chrome glyphs. These are Apple's own SF Symbols, exported to SVG and converted to Android
 * vector drawables (res/drawable/ic_*.xml). Rendered white-filled and tinted at draw time via
 * [ColorFilter], so the same asset works in any color. The app avoids emoji/text symbols for chrome
 * (they render inconsistently across Fire TV fonts and can't be tinted or scaled cleanly).
 */
enum class Glyph { PLAY, PAUSE, SHUFFLE, REPEAT, REPEAT_ONE, PLUS, PLAY_NEXT, ARTIST, ALBUM, QUEUE, CHECK, NEXT, PREV, CLOSE, RADIO, MOON, LYRICS, STAR, BACK, GEAR, GEAR_BADGE, QUEUE_ADD, ADD_TO, MUSIC_NOTE, SPARKLES_TV, HEART, HEART_SLASH, INFINITY, MUSIC_NOTE_TV, WAND_RAYS, TRANSLATE, INFO, MIC_SING, PIN, PERSON, KEY_ICLOUD,
    // Quality badges extracted from the official Apple Music APK (vector path data):
    // welcome marks are square logos; product-header/NP wordmarks are wide badges.
    DOLBY_ATMOS, LOSSLESS_LOGO, HIRES_BADGE, DOLBY_ATMOS_NP, LOSSLESS_NP, PRODUCT_LOSSLESS, PRODUCT_ATMOS, WELCOME_CROSSFADE, WELCOME_SEARCH }

@DrawableRes
private fun Glyph.res(): Int = when (this) {
    Glyph.PLAY       -> R.drawable.ic_play_fill
    Glyph.PAUSE      -> R.drawable.ic_pause_fill
    Glyph.SHUFFLE    -> R.drawable.ic_shuffle
    Glyph.REPEAT     -> R.drawable.ic_repeat
    Glyph.REPEAT_ONE -> R.drawable.ic_repeat_1
    Glyph.PLUS       -> R.drawable.ic_plus
    Glyph.PLAY_NEXT  -> R.drawable.ic_text_line_first_and_arrowtriangle_forward
    Glyph.ARTIST     -> R.drawable.ic_microphone_dynamic_on_stand
    Glyph.ALBUM      -> R.drawable.ic_square_stack
    Glyph.QUEUE      -> R.drawable.ic_list_bullet
    Glyph.CHECK      -> R.drawable.ic_checkmark
    Glyph.NEXT       -> R.drawable.ic_forward_fill
    Glyph.PREV       -> R.drawable.ic_backward_fill
    Glyph.CLOSE      -> R.drawable.ic_xmark
    Glyph.RADIO      -> R.drawable.ic_radio_fill
    Glyph.MOON       -> R.drawable.ic_moon_fill
    Glyph.LYRICS     -> R.drawable.ic_quote_bubble
    Glyph.STAR       -> R.drawable.ic_star_fill
    Glyph.BACK       -> R.drawable.ic_chevron_left
    Glyph.GEAR       -> R.drawable.ic_gear
    Glyph.GEAR_BADGE -> R.drawable.ic_gear_badge
    Glyph.QUEUE_ADD  -> R.drawable.ic_text_badge_plus
    Glyph.ADD_TO     -> R.drawable.ic_plus_circle
    Glyph.MUSIC_NOTE -> R.drawable.ic_music_note
    Glyph.SPARKLES_TV -> R.drawable.ic_sparkles_tv
    Glyph.HEART       -> R.drawable.ic_heart_fill
    Glyph.HEART_SLASH -> R.drawable.ic_heart_slash
    Glyph.INFINITY    -> R.drawable.ic_infinity
    Glyph.MUSIC_NOTE_TV -> R.drawable.ic_music_note_tv
    Glyph.WAND_RAYS   -> R.drawable.ic_wand_rays
    Glyph.TRANSLATE   -> R.drawable.ic_translate
    Glyph.INFO        -> R.drawable.ic_info_circle
    Glyph.MIC_SING    -> R.drawable.ic_mic_badge_ellipsis
    Glyph.PIN         -> R.drawable.ic_pin
    Glyph.PERSON      -> R.drawable.ic_person_crop_circle
    Glyph.KEY_ICLOUD  -> R.drawable.ic_key_icloud
    Glyph.DOLBY_ATMOS -> R.drawable.ic_badge_welcome_atmos
    Glyph.LOSSLESS_LOGO -> R.drawable.ic_badge_welcome_lossless
    Glyph.HIRES_BADGE -> R.drawable.ic_badge_hires_lossless
    Glyph.DOLBY_ATMOS_NP -> R.drawable.ic_badge_dolby_atmos
    Glyph.LOSSLESS_NP -> R.drawable.ic_badge_lossless
    Glyph.PRODUCT_LOSSLESS -> R.drawable.ic_badge_product_lossless
    Glyph.PRODUCT_ATMOS -> R.drawable.ic_badge_product_atmos
    Glyph.WELCOME_CROSSFADE -> R.drawable.ic_badge_welcome_crossfade
    Glyph.WELCOME_SEARCH -> R.drawable.ic_badge_welcome_search
}

@Composable
fun Icon(glyph: Glyph, size: Dp = 16.dp, color: Color = Color.White, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(glyph.res()),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(color),
    )
}

/** Wide badge wordmarks (Dolby Atmos / Lossless / Hi-Res) at a fixed height, intrinsic aspect. */
@Composable
fun BadgeImage(glyph: Glyph, height: Dp = 14.dp, color: Color = Color.White, modifier: Modifier = Modifier) {
    val painter = painterResource(glyph.res())
    val intrinsic = painter.intrinsicSize
    val ratio = (if (intrinsic.height > 0f) intrinsic.width / intrinsic.height else 1f).takeIf { it > 0f && it.isFinite() } ?: 1f
    Image(
        painter = painter,
        contentDescription = null,
        // requiredSize: exact size regardless of parent constraints/animations (the collapsing
        // chrome column otherwise made this badge grow/shrink with the pop-up animation).
        modifier = modifier.requiredSize(width = height * ratio, height = height),
        colorFilter = ColorFilter.tint(color),
    )
}
