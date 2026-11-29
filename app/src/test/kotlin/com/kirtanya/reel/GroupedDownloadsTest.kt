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

/** TV Downloads: a show's episodes are one row per column that opens into seasons and episodes (docs/WATCH_AND_DOWNLOAD_PLAN.md). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.TV)
class GroupedDownloadsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val episodes = (1..3).map { e -> Fake.torrents[5].copy(infoHash = "ep$e".padEnd(40, '0')) to (if (e < 3) 1 to e else 2 to 1) }
    private val origins = episodes.associate { (t, se) -> t.infoHash to DownloadOrigin("tv", Fake.SHOW_ID, se.first, se.second, "The Night Manager · S${se.first} E${se.second}") }

    private fun show(torrents: List<com.kirtanya.reel.engine.TorrentSnapshot>, origins: Map<String, DownloadOrigin>) {
        compose.setContent {
            CompositionLocalProvider(
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
                com.kirtanya.reel.ui.common.LocalIsTv provides true,
                com.kirtanya.reel.ui.common.LocalRenderData provides RenderData(torrents = torrents, storage = 1L to 2L, origins = origins),
            ) {
                com.kirtanya.reel.ui.theme.ReelTheme { Box(Modifier.fillMaxSize()) { DownloadsScreen(isTv = true, onAdd = {}) } }
            }
        }
        compose.waitForIdle()
    }

    private fun scrollLeftTo(text: String) {
        // The left column's list is the first scrollable one: lazy rows compose only when scrolled to.
        compose.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0].performScrollToNode(hasText(text))
    }

    @Test fun episodesAreOneShowRowThatOpensIntoSeasons() {
        show(listOf(Fake.torrents[0]) + episodes.map { it.first }, Fake.origins + origins)
        compose.onNodeWithText("The Night Manager").assertExists()
        compose.onNodeWithText("2 seasons · 3 episodes").assertExists()
        compose.onAllNodesWithText("Episode 2").assertCountEquals(0)

        compose.onNode(hasText("Show episodes") and hasClickAction()).performClick()
        compose.waitForIdle()
        // Lazy rows: check each header where it is composed (the list is only as tall as the screen).
        scrollLeftTo("Season 1 · 2 episodes")
        compose.onNodeWithText("Season 1 · 2 episodes").assertExists()
        scrollLeftTo("Season 2 · 1 episode")
        compose.onNodeWithText("Season 2 · 1 episode").assertExists()
        scrollLeftTo("Episode 2")
        compose.onNodeWithText("Episode 2").assertExists()

        scrollLeftTo("Hide episodes")
        compose.onNode(hasText("Hide episodes") and hasClickAction()).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Episode 2").assertCountEquals(0)
    }

    /** Each column groups its own episodes: one finished episode beside three in progress is a plain row on the right, not a group. */
    @Test fun aShowSplitBetweenTheColumnsGroupsEachColumnOnItsOwn() {
        val done = Fake.torrents[3].copy(infoHash = "done".padEnd(40, '0'))
        show(
            episodes.map { it.first } + done,
            origins + (done.infoHash to DownloadOrigin("tv", Fake.SHOW_ID, 4, 7, "The Night Manager · S4 E7")),
        )
        compose.onNodeWithText("2 seasons · 3 episodes").assertExists()
        compose.onNodeWithText("The Night Manager · Season 4 · Episode 7").assertExists()
    }
}
