package com.kirtanya.reel.core.design

/** Which edge of the card the options pills sit on; [Inside] = over the card's own bottom-right corner (no caret). */
enum class PillSide { Above, Below, Right, Left, Inside }

/**
 * Where the options pills go. [left] / [top] are the pill stack's corner; [caret] is where the little arrow touches the
 * stack, measured along the edge facing the card (from the stack's left for Above / Below, from its top for Right / Left),
 * or null when there is no arrow (the card is unknown, or the pills sit inside it).
 */
data class PillPlacement(val left: Double, val top: Double, val side: PillSide, val caret: Double?)

/**
 * Long-press options (docs/DESIGN_STYLE.md, prototype `placeNear`): the stack of pills goes ABOVE the card when there
 * is room, else BELOW, else beside it (right, else left), always [safe] inside the screen and [gap] from the card.
 * A card that fills the screen (home's card stack) has no room outside it: the pills sit inside its bottom-right corner,
 * [inset] from the edges. [w] x [h] is the measured stack. All values in one unit (px or dp), origin at the screen's top-left.
 */
object OptionsPlacement {
    fun placeNear(
        screenW: Double, screenH: Double, anchor: Box?, w: Double, h: Double,
        safe: Double = 24.0, gap: Double = 14.0, inset: Double = 24.0, caretMargin: Double = 20.0,
    ): PillPlacement {
        fun clamp(v: Double, lo: Double, hi: Double) = maxOf(lo, minOf(hi, v))
        // Unknown card: centre-right, like a side panel, nothing to point at.
        if (anchor == null) {
            return PillPlacement(clamp(screenW - safe - w, safe, screenW - safe - w), clamp((screenH - h) / 2, safe, screenH - safe - h), PillSide.Inside, null)
        }
        val cx = anchor.left + anchor.width / 2
        val cy = anchor.top + anchor.height / 2
        val roomAbove = anchor.top - gap - h >= safe
        val roomBelow = anchor.bottom + gap + h <= screenH - safe
        val side: PillSide
        val left: Double
        val top: Double
        when {
            roomAbove || roomBelow -> {
                side = if (roomAbove) PillSide.Above else PillSide.Below
                top = if (roomAbove) anchor.top - gap - h else anchor.bottom + gap
                // A card in the screen's right half lines the stack up with its right edge, else with its left edge,
                // so the stack grows towards the middle of the screen.
                left = clamp(if (cx > screenW / 2) anchor.right - w else anchor.left, safe, screenW - safe - w)
            }
            anchor.right + gap + w <= screenW - safe || anchor.left - gap - w >= safe -> {
                side = if (anchor.right + gap + w <= screenW - safe) PillSide.Right else PillSide.Left
                left = if (side == PillSide.Right) anchor.right + gap else anchor.left - gap - w
                top = clamp(anchor.top, safe, screenH - safe - h)
            }
            else -> return PillPlacement(
                clamp(anchor.right - inset - w, safe, screenW - safe - w),
                clamp(anchor.bottom - inset - h, safe, screenH - safe - h),
                PillSide.Inside, null,
            )
        }
        val caret = if (side == PillSide.Above || side == PillSide.Below) clamp(cx - left, caretMargin, w - caretMargin)
        else clamp(cy - top, caretMargin, h - caretMargin)
        return PillPlacement(left, top, side, caret)
    }
}
