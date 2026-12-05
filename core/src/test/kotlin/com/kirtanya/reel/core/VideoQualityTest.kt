package com.kirtanya.reel.core

import com.kirtanya.reel.core.player.VideoQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VideoQualityTest {
    @Test fun `standard sizes`() {
        assertEquals("4K", VideoQuality.label(3840, 2160))
        assertEquals("1440p", VideoQuality.label(2560, 1440))
        assertEquals("1080p", VideoQuality.label(1920, 1080))
        assertEquals("720p", VideoQuality.label(1280, 720))
        assertEquals("576p", VideoQuality.label(720, 576))
        assertEquals("480p", VideoQuality.label(854, 480))
        assertEquals("SD", VideoQuality.label(640, 360))
    }

    @Test fun `wide films count by width`() {
        assertEquals("1080p", VideoQuality.label(1920, 800))
        assertEquals("720p", VideoQuality.label(1280, 536))
        assertEquals("4K", VideoQuality.label(3840, 1600))
    }

    @Test fun `slightly trimmed encodes keep their size`() {
        assertEquals("1080p", VideoQuality.label(1912, 1036))
        assertEquals("720p", VideoQuality.label(1276, 688))
    }

    @Test fun `portrait video measures the short side`() {
        assertEquals("1080p", VideoQuality.label(1080, 1920))
    }

    @Test fun `hdr and dolby vision`() {
        assertEquals("4K HDR", VideoQuality.label(3840, 2160, VideoQuality.TRANSFER_PQ))
        assertEquals("1080p HDR", VideoQuality.label(1920, 1080, VideoQuality.TRANSFER_HLG))
        assertEquals("4K Dolby Vision", VideoQuality.label(3840, 2160, VideoQuality.TRANSFER_PQ, dolbyVision = true))
        assertEquals("1080p", VideoQuality.label(1920, 1080, 3))
    }

    @Test fun `unknown size has no tag`() {
        assertNull(VideoQuality.label(0, 0))
        assertNull(VideoQuality.label(-1, 720))
    }
}
