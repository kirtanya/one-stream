package com.kirtanya.reel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.kirtanya.reel.core.library.DownloadOrigin
import com.kirtanya.reel.ui.DownloadsScreen
import com.kirtanya.reel.ui.common.RenderData
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Downloads: a show's episodes are one row that opens into seasons and episodes (docs/WATCH_AND_DOWNLOAD_PLAN.md). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.TV)
class GroupedDownloadsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val episodes = (1..3).map { e -> Fake.torrents[5].copy(infoHash = "ep$e".padEnd(40, '0')) to (if (e < 3) 1 to e else 2 to 1) }
    private val origins = episodes.associate { (t, se) -> t.infoHash to DownloadOrigin("tv", Fake.SHOW_ID, se.first, se.second, "The Night Manager · S${se.first} E${se.second}") }

    @Test fun episodesAreOneShowRowThatOpensIntoSeasons() {
        compose.setContent {
            CompositionLocalProvider(
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
                com.kirtanya.reel.ui.common.LocalIsTv provides true,
                com.kirtanya.reel.ui.common.LocalRenderData provides RenderData(
                    torrents = listOf(Fake.torrents[0]) + episodes.map { it.first }, storage = 1L to 2L, origins = Fake.origins + origins,
                ),
            ) {
                com.kirtanya.reel.ui.theme.ReelTheme { Box(Modifier.fillMaxSize()) { DownloadsScreen(isTv = true, onAdd = {}) } }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("The Night Manager").assertExists()
        compose.onNodeWithText("2 seasons · 3 episodes", substring = true).assertExists()
        compose.onAllNodesWithText("The Night Manager · S1 E1").assertCountEquals(0)

        compose.onNode(hasText("Show episodes") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Season 1 · 2 episodes").assertExists()
        compose.onNodeWithText("Season 2 · 1 episode").assertExists()
        compose.onNodeWithText("The Night Manager · S1 E1").assertExists()
        // The last episode sits below the fold of the 540 dp TV screen: lazy rows compose only when scrolled to.
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasText("The Night Manager · S2 E1"))
        compose.onNodeWithText("The Night Manager · S2 E1").assertExists()

        compose.onNode(hasText("Hide episodes") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("The Night Manager · S1 E1").assertCountEquals(0)
    }
}
