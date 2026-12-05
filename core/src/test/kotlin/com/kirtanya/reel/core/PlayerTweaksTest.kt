package com.kirtanya.reel.core

import com.kirtanya.reel.core.playback.PictureMode
import com.kirtanya.reel.core.player.PlayerTweaks
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerTweaksTest {
    @Test fun `nothing changed lists nothing`() {
        assertEquals(emptyList(), PlayerTweaks().labels())
    }

    @Test fun `quality comes first and is shown with nothing else changed`() {
        assertEquals(listOf("1080p"), PlayerTweaks(quality = "1080p").labels())
        assertEquals(listOf("4K HDR", "Stretch", "Speed 1.5×"), PlayerTweaks(quality = "4K HDR", picture = PictureMode.STRETCH, speed = 1.5f).labels())
    }

    @Test fun `changes leave the quality out`() {
        assertEquals(emptyList(), PlayerTweaks(quality = "720p").changes())
        assertEquals(listOf("Dialogue boost"), PlayerTweaks(quality = "720p", dialogueBoost = true).changes())
    }

    @Test fun `every change is listed, picture first`() {
        val t = PlayerTweaks(
            picture = PictureMode.STRETCH, cropPercent = 8f, volumeBoost = 2, dialogueBoost = true,
            audioTrack = "Hindi", audioDelayMs = 150, subtitleDelayMs = -1250, speed = 1.25f,
        )
        assertEquals(
            listOf("Stretch", "Crop 8 %", "Volume +6 dB", "Dialogue boost", "Audio: Hindi", "Audio delay +150 ms", "Subtitle delay −1.25 s", "Speed 1.25×"),
            t.labels(),
        )
    }

    @Test fun `fill is short and a forced shape says its ratio`() {
        assertEquals(listOf("Fill"), PlayerTweaks(picture = PictureMode.FILL).labels())
        assertEquals(listOf("21:9"), PlayerTweaks(picture = PictureMode.CINEMA_21_9).labels())
    }
}
