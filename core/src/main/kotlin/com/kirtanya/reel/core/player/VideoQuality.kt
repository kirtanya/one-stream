package com.kirtanya.reel.core.player

import kotlin.math.max

/**
 * The playing video's quality as one short tag ("1080p", "4K HDR"), from the decoded stream itself (width, height,
 * colour transfer), never from the source's name: a "1080p" release can be a 720p encode.
 */
object VideoQuality {
    /** ExoPlayer's C.COLOR_TRANSFER_ST2084 (PQ, HDR10) and C.COLOR_TRANSFER_HLG; copied so :core stays free of media3. */
    const val TRANSFER_PQ = 6
    const val TRANSFER_HLG = 7

    /**
     * Wide films are cropped in height (1920×800 is a 1080p film), so the line count is the larger of the height and
     * the height a 16:9 frame of this width would have. Thresholds sit between the standard sizes so a slightly
     * trimmed encode (1912×1036) still reads as the size it was made at.
     */
    fun label(width: Int, height: Int, colorTransfer: Int? = null, dolbyVision: Boolean = false): String? {
        if (width <= 0 || height <= 0) return null
        // Portrait video (a phone clip) has its lines across: measure the short side the same way.
        val long = max(width, height)
        val short = minOf(width, height)
        val p = max(short, long * 9 / 16)
        val size = when {
            p >= 1800 -> "4K"
            p >= 1260 -> "1440p"
            p >= 900 -> "1080p"
            p >= 600 -> "720p"
            p >= 560 -> "576p"
            p >= 420 -> "480p"
            else -> "SD"
        }
        val range = when {
            dolbyVision -> "Dolby Vision"
            colorTransfer == TRANSFER_PQ || colorTransfer == TRANSFER_HLG -> "HDR"
            else -> null
        }
        return listOfNotNull(size, range).joinToString(" ")
    }
}
