package com.kirtanya.reel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.kirtanya.reel.ui.common.LocalCatalog
import com.kirtanya.reel.ui.common.LocalIsTv
import com.kirtanya.reel.ui.common.PosterOptions
import com.kirtanya.reel.ui.common.focusCard
import com.kirtanya.reel.ui.home.HomeLayout
import com.kirtanya.reel.ui.home.TvCardShape
import com.kirtanya.reel.ui.home.TvCardSize
import com.kirtanya.reel.ui.home.TvHomeStyle
import com.kirtanya.reel.ui.nav.Navigator
import com.kirtanya.reel.ui.theme.AccentState
import com.kirtanya.reel.ui.theme.ReelTheme
import com.kirtanya.reel.ui.theme.ThemeMode
import com.kirtanya.reel.ui.theme.Tokens
import com.kirtanya.reel.ui.tv.TvApp
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The TV's long-press options panel beside the card that was held (cut-out scrim, pills above / below / inside, caret):
 * a poster and a landscape card in Home's rows, a Continue card, and a card that fills the screen. PNGs in
 * app/build/screens/tv/options-*.png. Kept apart from ScreenRenders: the held card is part of the picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.TV)
@OptIn(ExperimentalTestApi::class)
class TvOptionsRenders {
    @get:Rule val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as ReelApp

    @After fun reset() = HomeLayout.reset()

    @Test fun posterInRow() = rows(TvCardShape.Portrait, "poster-row", down = 2)
    @Test fun posterInRowSecondPill() = rows(TvCardShape.Portrait, "poster-row-second", down = 2, panelDown = 1)
    @Test fun landscapeCard() = rows(TvCardShape.Landscape, "landscape-row", down = 2)
    @Test fun continueCard() = rows(TvCardShape.Landscape, "continue", down = 0, panelDown = 0)
    /** A card at the very top of the screen has no room above: the pills go below it. */
    @Test fun topCardGoesBelow() = shot("top-card", history = false, steps = { hold() }, content = {
        val focus = remember { FocusRequester() }
        var open by remember { mutableStateOf(false) }
        val shape = RoundedCornerShape(Tokens.Radius.media)
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.padding(start = 400.dp, top = 28.dp).size(150.dp, 220.dp).focusRequester(focus)
                    .focusCard(shape, outset = true, onLongClick = { open = true }) {}.background(Tokens.Colors.surface2, shape),
            )
        }
        androidx.compose.runtime.LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; focus.requestFocus() }
        if (open) PosterOptions(Fake.details(Fake.film).summary, onOpen = {}, onDismiss = { open = false })
    })

    /** A card as big as the screen (the home card stack): the pills sit inside its bottom-right corner. */
    @Test fun fullScreenCard() = shot("full-card", history = false, steps = { hold() }, content = {
        val focus = remember { FocusRequester() }
        var open by remember { mutableStateOf(false) }
        val shape = RoundedCornerShape(Tokens.Radius.media)
        Box(
            Modifier.fillMaxSize().padding(Tokens.Space.l).focusRequester(focus)
                .focusCard(shape, outset = true, onLongClick = { open = true }) {}.background(Tokens.Colors.surface2, shape),
        )
        androidx.compose.runtime.LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; focus.requestFocus() }
        if (open) PosterOptions(Fake.details(Fake.film).summary, onOpen = {}, onDismiss = { open = false })
    })

    /** The first pill has focus when the panel opens; ▼ moves to the second; ◄► stay put. */
    @Test fun pillFocus() = rows(TvCardShape.Portrait, "pill-focus", down = 2) {
        compose.onNodeWithText("Remove from My list").assertIsFocused()
        key(Key.DirectionRight); key(Key.DirectionLeft)
        compose.onNodeWithText("Remove from My list").assertIsFocused()
        key(Key.DirectionDown)
        compose.onNodeWithText("Trailer").assertIsFocused()
    }

    private fun rows(shape: TvCardShape, name: String, down: Int, panelDown: Int = 0, history: Boolean = true, check: () -> Unit = {}) {
        HomeLayout.init(app); HomeLayout.reset()
        HomeLayout.chooseTvHomeStyle(TvHomeStyle.Rows)
        HomeLayout.chooseTvCardShape(shape)
        HomeLayout.chooseTvCardSize(TvCardSize.Medium)
        shot(name, history = history, content = { TvApp(incomingMagnet = null, onIncomingHandled = {}, nav = Navigator()) }) {
            repeat(down) { key(Key.DirectionDown) }
            hold()
            check()
            repeat(panelDown) { key(Key.DirectionDown) }
        }
    }

    private fun shot(name: String, history: Boolean = true, content: @androidx.compose.runtime.Composable () -> Unit, steps: () -> Unit = {}) {
        AccentState.chooseTheme(ThemeMode.Dark)
        SingletonImageLoader.setUnsafe { context -> ImageLoader.Builder(context).components { add(FakeArt) }.build() }
        Fake.clearHistory(app)
        if (history) Fake.seedHistory(app)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, 1f), LocalCatalog provides FakeCatalog(),
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
                LocalIsTv provides true,
            ) {
                ReelTheme { Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) { content() } }
            }
        }
        settle(1_800)
        steps()
        settle(900)
        save("build/screens/tv/options-$name.png")
    }

    private fun key(k: Key) {
        // The last root is the options dialog while it is open, the screen otherwise.
        compose.onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }.performKeyInput { pressKey(k) }
        settle(600)
    }

    /** Hold OK long enough for a long press. */
    private fun hold() {
        compose.onAllNodes(isRoot())[0].performKeyInput { keyDown(Key.DirectionCenter); advanceEventTime(900); keyUp(Key.DirectionCenter) }
        settle(900)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun save(path: String) {
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.75))
        captureScreenRoboImage(path, options)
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
