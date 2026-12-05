package com.kirtanya.reel.ui.theme

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kirtanya.reel.R

/**
 * "Afterglow" design tokens (docs/DESIGN_STYLE.md). Every colour, size and motion value in
 * Reel comes from here; screens never hard-code.
 */
object Tokens {
    /**
     * Colour roles, read from the live Material 3 scheme ([AccentState.scheme]): they follow the
     * seed (system accent, the user's pick, or the poster on screen) and light / dark.
     * Screens use these names; never hard-code a colour.
     */
    object Colors {
        private val c get() = AccentState.scheme

        // Canvas and surface steps (depth from tonal steps + hairlines; the floating tab bar is the
        // one thing with a shadow, since it hovers over scrolling content).
        val canvas: Color get() = c.surface
        val surface1: Color get() = c.surfaceContainer
        val surface2: Color get() = c.surfaceContainerHigh
        val surface3: Color get() = c.surfaceContainerHighest
        /** Controls sitting on images. */
        val glass: Color get() = c.surfaceContainerHigh.copy(alpha = 0.72f)
        /**
         * The floating tab bar: [glass] made more opaque, because it always sits over moving rows and
         * art (no backdrop blur here, so 72 % would let row titles read through it).
         */
        val barGlass: Color get() = c.surfaceContainerHigh.copy(alpha = 0.9f)
        /** Behind the selected tab's icon: a soft wash of the accent. */
        val barIndicator: Color get() = c.primary.copy(alpha = 0.16f)
        /** The floating bar's soft shadow (Material scrim, i.e. black, faded). */
        val barShadow: Color get() = c.scrim.copy(alpha = 0.32f)
        val hairline: Color get() = c.outlineVariant.copy(alpha = 0.55f)
        val hairlineStrong: Color get() = c.outlineVariant

        val text: Color get() = c.onSurface
        val textSecondary: Color get() = c.onSurfaceVariant
        val textTertiary: Color get() = c.outline

        // Accent = Material primary. "Bright" is primary as text / rings on the canvas.
        val accent: Color get() = c.primary
        val accentBright: Color get() = c.primary
        val accentDeep: Color get() = c.primaryContainer
        val onAccent: Color get() = c.onPrimary
        val tonal: Color get() = c.secondaryContainer
        val onTonal: Color get() = c.onSecondaryContainer
        val ringStart: Color get() = c.primary
        val ringEnd: Color get() = c.tertiary

        private val isDark get() = c.surface.luminance() < 0.5f
        // Status colours, a tone that reads on the current surface (light text-safe in light mode).
        val good: Color get() = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
        val warn: Color get() = if (isDark) Color(0xFFFBBF24) else Color(0xFF9A4507) // light: 4.5:1 on every light surface
        val danger: Color get() = c.error
        val scrim: Color get() = c.surface.copy(alpha = 0.8f)

        // Older names, kept so existing screens map onto the scheme.
        val bg: Color get() = canvas
        val surface: Color get() = surface1
        val surfaceHigh: Color get() = surface2
        val outline: Color get() = hairlineStrong
        val textMuted: Color get() = textSecondary
        val focus: Color get() = accentBright
        val onFocus: Color get() = text
    }

    /** The same roles, always dark (the player's overlays sit on video). */
    object Night {
        private val c get() = AccentState.night
        val canvas: Color get() = c.surface
        val glass: Color get() = c.surfaceContainerHigh.copy(alpha = 0.78f)
        val hairline: Color get() = c.outlineVariant
        val text: Color get() = c.onSurface
        val textSecondary: Color get() = c.onSurfaceVariant
        val accent: Color get() = c.primary
        val onAccent: Color get() = c.onPrimary
        val accentDeep: Color get() = c.primaryContainer
    }

    object Gradients {
        val brand: Brush get() = SolidColor(Colors.accent)
        val ring: Brush get() = Brush.linearGradient(listOf(Colors.ringStart, Colors.ringEnd))
        val progress: Brush get() = SolidColor(Colors.accent)

        // Scrims over full-bleed images (the cinematic hero): text sits on the canvas colour, so it
        // reads in light and dark alike.
        /** Bottom of a hero: clear at the top, solid canvas where the text sits. */
        val heroBottom: Brush get() = Brush.verticalGradient(
            0.30f to Color.Transparent, 0.62f to Colors.canvas.copy(alpha = 0.55f), 0.86f to Colors.canvas.copy(alpha = 0.92f), 1f to Colors.canvas,
        )
        /** TV Home's foot: clear at the top, near-black at the screen's edge. */
        val footFade: Brush get() = Brush.verticalGradient(0f to Color.Transparent, 0.55f to Colors.canvas.copy(alpha = 0.7f), 1f to Colors.canvas)
        /** Top of a hero, behind the status bar and floating buttons. */
        val heroTop: Brush get() = Brush.verticalGradient(0f to Colors.canvas.copy(alpha = 0.72f), 1f to Color.Transparent)
        /** Behind a page heading (grids, person): the picture as a dim wash, so any text reads on it. */
        val backdropDim: Brush get() = Brush.verticalGradient(
            0f to Colors.canvas.copy(alpha = 0.5f), 0.5f to Colors.canvas.copy(alpha = 0.78f), 1f to Colors.canvas,
        )
        /** TV: text sits on the left of the picture. */
        val heroStart: Brush get() = Brush.horizontalGradient(0f to Colors.canvas, 0.38f to Colors.canvas.copy(alpha = 0.82f), 0.72f to Color.Transparent)
    }

    object Space {
        val xxs = 2.dp
        val xs = 4.dp
        val s = 8.dp
        val m = 12.dp
        val l = 16.dp
        val xl = 24.dp
        val xxl = 32.dp
        val xxxl = 48.dp
        /** TV overscan-safe margins (10-foot UI). */
        val tvSafeH = 48.dp
        val tvSafeV = 27.dp
        /** TV: gap between cards in a row (the 5 dp focus ring sits inside it). */
        val tvCardGap = 16.dp
        /** Phone side gutter. */
        val phoneGutter = 16.dp
        /** Gap between the floating tab bar and the gesture / navigation bar under it. */
        val barGap = 12.dp
        /**
         * Room the floating tab bar takes at the bottom (system bar + gap + bar), so the last row
         * can scroll clear of it. Screens add their own breathing space on top.
         */
        val bottomBarClearance: Dp
            @Composable get() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + barGap + Size.barHeight
    }

    /** Material 3 shape scale. */
    object Radius {
        val xs = 4.dp
        val s = 8.dp
        val m = 12.dp
        val media = 12.dp
        val l = 16.dp
        val xl = 28.dp
        val pill = 999.dp
    }

    object Size {
        val touchTarget = 48.dp
        /** Visible size; the touch area stays 48 dp. */
        val iconButton = 40.dp
        val button = 40.dp
        val buttonLarge = 48.dp
        /** TV list rows (Downloads): compact buttons; the remote needs no touch area. */
        val buttonCompact = 24.dp
        val progressBar = 4.dp
        val focusBorder = 2.dp
        /** TV buttons: the gap between a focused button and its ring. */
        val focusGap = 3.dp
        val ring = 2.dp
        val hairline = 1.dp
        /** Floating tab bar (phone): one tab slot (a 48 dp touch height) and the bar's inner padding. */
        val barTabWidth = 56.dp
        val barTabHeight = 48.dp
        val barPadding = 6.dp
        val barHeight = barTabHeight + barPadding * 2
        val barIcon = 24.dp
        val barElevation = 10.dp
    }

    val fontFamily = FontFamily(
        Font(R.font.instrument_sans_regular, FontWeight.Normal),
        Font(R.font.instrument_sans_medium, FontWeight.Medium),
        Font(R.font.instrument_sans_semibold, FontWeight.SemiBold),
        Font(R.font.instrument_sans_semibold, FontWeight.Bold),
    )

    object Type {
        private fun style(size: Int, line: Int, weight: FontWeight, tracking: Float = 0f) =
            TextStyle(fontFamily = fontFamily, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

        // Material 3 type scale, set in Instrument Sans.
        /** TV hero title (headline large). */
        val hero = style(32, 40, FontWeight.SemiBold, -0.4f)
        /** Page titles (headline small). */
        val display = style(24, 32, FontWeight.SemiBold, -0.2f)
        /** Title large. */
        val title = style(20, 28, FontWeight.SemiBold)
        /** Title medium: section and card titles. */
        val heading = style(16, 24, FontWeight.SemiBold, 0.1f)
        /** Body medium. */
        val body = style(14, 20, FontWeight.Normal, 0.2f)
        /** Label large: buttons, row titles. */
        val label = style(14, 20, FontWeight.Medium, 0.1f)
        /** Body small / label medium. */
        val caption = style(12, 16, FontWeight.Medium, 0.3f)
        /** The TV rail's names under its icons: small, so the icons lead. */
        val railLabel = style(10, 14, FontWeight.Medium, 0.3f)
    }

    object Motion {
        /** "Emphasised decelerate": fast start, long soft landing. Every TV move uses it (docs/SMOOTH_UI_PLAN.md §3). */
        val easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
        /** Focus ring fading in / out on a TV card. */
        const val focusFadeMs = 120
        /** The TV focus ring gliding from one card to the next (grids, up/down between rows). */
        const val focusGlideMs = 200
        /** A row sliding sideways under the fixed focus. */
        const val rowSlideMs = 260
        /** The focused row gliding to its line under the info block. */
        const val columnGlideMs = 300
        /** A held D-pad key: rows and the column shorten their slide so they keep up instead of queueing. */
        const val heldScrollMs = 100
        /** The remote must rest this long on a card before Home's info block changes... */
        const val infoSettleMs = 120
        /** ...and this long before the hero picture changes (then it fades over [heroFadeMs]). */
        const val heroSettleMs = 300
        const val heroFadeMs = 350
        /** A new page's content fading in (opacity only, on the content layer). */
        const val pageEnterMs = 180
        /** The info block's change: opacity + a small lift, at most this long. */
        const val infoInMs = 180
        const val focusMs = 160
        const val stateMs = 220
        const val ambientMs = 600
        /** Screen to screen: a cross-fade with a slight zoom. */
        const val pageMs = 320
        const val pageZoom = 0.96f
        /** Hero images: how long each backdrop stays, and the cross-fade. */
        const val slideMs = 8_000
        const val slideFadeMs = 900
    }

    /** The cinematic layer: heroes, title logos, the meta line. */
    object Cinema {
        /** Poster widths in rows: phone roomy (3 across) / compact (4 across), TV. */
        val posterRoomy = 104.dp
        val posterCompact = 80.dp
        val posterTv = 112.dp
        /** Wide (16:9) cards when Home is set to Wide rows. */
        val wideCardPhone = 200.dp
        val wideCardTv = 240.dp
        /** Phone hero (Home) and title header, as a share of the screen height, with limits. */
        const val heroShare = 0.66f
        val heroMin = 460.dp
        val heroMax = 620.dp
        val titleHeader = 440.dp
        val sourcesHeader = 230.dp
        /** Title logos (TMDB artwork) are fitted inside this box. */
        val logoMaxWidthPhone = 260.dp
        val logoMaxHeightPhone = 96.dp
        val logoMaxWidthTv = 380.dp
        val logoMaxHeightTv = 110.dp
        /** TV title page: room above the header, so the picture shows and the next row peeks below. */
        val tvTitleTop = 64.dp
        /** TV Home: the info block above the rows (badge, logo, meta, two lines of story). */
        val tvInfoHeight = 184.dp
        /** TV Home: the info block and rows sit this much lower, so the backdrop gets the upper half and one row shows. */
        val tvHomeDrop = 72.dp
        /** TV Home: the backdrop's share of the screen, pinned top-right, clear of the rail and the text. */
        const val tvHomeBackdropShare = 0.9f
        /** TV Home: the black fade over the screen's foot, where the next row only peeks in. */
        val tvHomeFootFade = 96.dp
        /** Test tag on a decorative fade drawn over content: the contrast rule skips text that sits wholly inside one. */
        const val SCRIM_TAG = "scrim"
        /** TV row heading: fixed so every row's cards share one top line. */
        val tvRowHeader = 32.dp
        /** TV: a row's cards start this far under the row's top (heading + gaps), see [Space.s] twice. */
        val tvRowCardTop = tvRowHeader + 8.dp + 8.dp
        /** Netflix-style action tiles on the phone title page (icon over a short label). */
        val actionTileHeight = 64.dp
        val thumbWidthPhone = 220.dp
        val thumbWidthTv = 260.dp
    }
}
