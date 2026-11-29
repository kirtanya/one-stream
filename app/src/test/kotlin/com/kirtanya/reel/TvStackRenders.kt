package com.kirtanya.reel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.kirtanya.reel.ui.common.LocalCatalog
import com.kirtanya.reel.ui.home.HomeLayout
import com.kirtanya.reel.ui.home.TvHomeStyle
import com.kirtanya.reel.ui.nav.Navigator
import com.kirtanya.reel.ui.theme.AccentState
import com.kirtanya.reel.ui.theme.ReelTheme
import com.kirtanya.reel.ui.theme.ThemeMode
import com.kirtanya.reel.ui.theme.Tokens
import com.kirtanya.reel.ui.tv.TvApp
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV Home in the card-stack layout (TvStackHome), driven by D-pad keys: where you start, a title along, the next
 * shelf, the end-of-shelf note and the hold-OK pills. PNGs land in app/build/screens/tv/stack-*.png.
 * Kept apart from ScreenRenders so the stack can be looked at without touching the design baselines.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.TV)
class TvStackRenders {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as ReelApp

    // Card stack is the default layout: a reset is enough (and checks that it is).
    @Before fun stack() { HomeLayout.init(app); HomeLayout.reset(); check(HomeLayout.tvHomeStyle == TvHomeStyle.Stack) }
    @After fun rows() = HomeLayout.reset()

    @Test fun start() = shot("start")
    @Test fun nextTitle() = shot("next-title") { key(Key.DirectionRight, 2) }
    @Test fun nextShelf() = shot("next-shelf") { key(Key.DirectionDown, 1) }
    @Test fun midSlide() = shot("mid-slide", settleMs = 0) { key(Key.DirectionDown, 1, waitMs = 200) }
    @Test fun endOfShelf() = shot("end-of-shelf") { key(Key.DirectionRight, 30, waitMs = 120) }
    @Test fun endOfShelves() = shot("end-of-shelves") { key(Key.DirectionDown, 12, waitMs = 300) }
    @Test fun railFromFirst() = shot("rail") { key(Key.DirectionLeft, 1) }
    @Test fun options() = shot("options", windows = true) {
        @OptIn(ExperimentalTestApi::class)
        compose.onAllNodes(isRoot())[0].performKeyInput { keyDown(Key.DirectionCenter); advanceEventTime(900); keyUp(Key.DirectionCenter) }
        settle(900)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun key(k: Key, times: Int, waitMs: Long = 600) = repeat(times) {
        compose.onAllNodes(isRoot())[0].performKeyInput { pressKey(k) }
        settle(waitMs)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(name: String, windows: Boolean = false, settleMs: Long = 900, steps: () -> Unit = {}) {
        AccentState.chooseTheme(ThemeMode.Dark)
        SingletonImageLoader.setUnsafe { context -> ImageLoader.Builder(context).components { add(FakeArt) }.build() }
        Fake.clearHistory(app)
        Fake.seedHistory(app)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1f), LocalCatalog provides FakeCatalog()) {
                ReelTheme {
                    Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) {
                        TvApp(incomingMagnet = null, onIncomingHandled = {}, nav = Navigator())
                    }
                }
            }
        }
        settle(1_800)
        steps()
        settle(settleMs)
        val path = "build/screens/tv/stack-$name.png"
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.75))
        if (windows) captureScreenRoboImage(path, options) else compose.onRoot().captureRoboImage(path, options)
    }

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            Thread.sleep(80)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeBy(100)
        }
    }
}
