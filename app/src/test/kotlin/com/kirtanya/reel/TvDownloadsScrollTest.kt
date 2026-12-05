package com.kirtanya.reel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.captureRoboImage
import com.kirtanya.reel.ui.DownloadsScreen
import com.kirtanya.reel.ui.common.RenderData
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV Downloads, a long list: going down and back up must show the top row whole again. Scrolling up used to bring only the
 * focused button strip (at the bottom of the row) to the list's top edge, so the row's picture and title stayed cut off.
 * Renders: build/screens/tv/downloads-scroll-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.TV)
class TvDownloadsScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val first = Fake.torrents[0]
    private val extras = (1..8).map { i ->
        first.copy(infoHash = "%040x".format(0xabc000L + i), name = "Extra.Film.$i.2024.1080p.WEB", progress = 0.1f * i)
    }

    private fun setUp() {
        compose.setContent {
            androidx.compose.ui.platform.LocalInputModeManager.current.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            CompositionLocalProvider(
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
                com.kirtanya.reel.ui.common.LocalIsTv provides true,
                com.kirtanya.reel.ui.common.LocalRenderData provides RenderData(
                    torrents = listOf(first) + extras + Fake.tvTorrents.drop(1), origins = Fake.tvOrigins, storage = 40_000_000_000L to 120_000_000_000L,
                ),
            ) {
                com.kirtanya.reel.ui.theme.ReelTheme {
                    Box(Modifier.fillMaxSize()) { DownloadsScreen(isTv = true, onAdd = {}) }
                }
            }
        }
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
    }

    @OptIn(ExperimentalTestApi::class)
    private fun press(k: Key, times: Int) = repeat(times) {
        compose.onAllNodes(isRoot())[0].performKeyInput { pressKey(k) }
        settle()
    }

    private fun bounds(n: SemanticsNodeInteraction): Rect = n.fetchSemanticsNode().boundsInRoot
    private fun leftList() = bounds(compose.onAllNodes(hasScrollAction())[0])
    private fun firstTitle() = bounds(compose.onNode(hasText("Dune: Part Two"), useUnmergedTree = true))

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/screens/tv/downloads-scroll-$name.png")

    /** Where the first row's title sits against the list's top edge (asserted at the end, so every render gets written). */
    private fun topRow(where: String): String? {
        val list = leftList()
        val title = runCatching { firstTitle() }.getOrNull()
        return if (title != null && title.height > 0f && title.top >= list.top) null
        else "$where: first row's title ($title) is cut off by the list's top edge (${list.top})"
    }

    @Test fun downThenBackUpShowsTheTopRowWhole() {
        setUp()
        shot("0-start")
        val problems = mutableListOf(topRow("at the start"))
        press(Key.DirectionDown, 7)
        shot("1-down")
        // Back to the first row (Resume all sits above it: one press more takes the remote there).
        press(Key.DirectionUp, 6)
        shot("2-first-row")
        problems += topRow("on the first row")
        press(Key.DirectionUp, 1)
        shot("3-resume-all")
        problems += topRow("on Resume all")
        assertTrue(problems.filterNotNull().joinToString("\n"), problems.all { it == null })
    }

    private fun rightList() = bounds(compose.onAllNodes(hasScrollAction())[1])
    private fun focusedLeft(): Float = bounds(compose.onNode(androidx.compose.ui.test.isFocused())).left

    @Test fun rightColumnDownUpAndAcross() {
        setUp()
        press(Key.DirectionDown, 1)
        press(Key.DirectionRight, 4)
        val split = rightList().left
        val crossed = focusedLeft() >= split
        press(Key.DirectionDown, 5)
        shot("4-right-down")
        press(Key.DirectionUp, 5)
        shot("5-right-up")
        val title = runCatching { bounds(compose.onNode(hasText("The Night Manager"), useUnmergedTree = true)) }.getOrNull()
        val whole = title != null && title.height > 0f && title.top >= rightList().top
        press(Key.DirectionLeft, 4)
        shot("6-back-left")
        val back = focusedLeft() < split
        assertTrue("Right moves into the Downloaded column", crossed)
        assertTrue("the right column's top row comes back whole ($title)", whole)
        assertTrue("Left comes back to the Downloading column", back)
    }
}
