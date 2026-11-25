package com.kirtanya.reel

import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.ui.DownloadsScreen
import com.kirtanya.reel.ui.common.RenderData
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV Downloads: a press that removes the row the remote is on (Delete) keeps the remote in the list. It used to drop
 * focus, and the next key put the remote on the rail.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.TV)
class TvDownloadsFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun deletingTheFocusedRowKeepsTheRemoteInTheList() {
        val rows = mutableStateOf(Fake.directDownloads.take(3))
        // Direct downloads: their Delete goes through the HTTP downloader (a torrent's needs libtorrent, not in unit tests).
        compose.setContent {
            androidx.compose.ui.platform.LocalInputModeManager.current.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            CompositionLocalProvider(
                androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
                com.kirtanya.reel.ui.common.LocalIsTv provides true,
                com.kirtanya.reel.ui.common.LocalRenderData provides RenderData(torrents = rows.value, storage = 1L to 2L),
            ) {
                com.kirtanya.reel.ui.theme.ReelTheme {
                    Row(Modifier.fillMaxSize()) {
                        // Stands in for the rail: where Android puts a lost remote.
                        Box(Modifier.size(48.dp).testTag("rail").focusable())
                        Box(Modifier.fillMaxSize()) { DownloadsScreen(isTv = true, onAdd = {}) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val firstDelete = compose.onAllNodes(hasContentDescription("Delete") and hasClickAction())[0]
        firstDelete.performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        firstDelete.performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        rows.value = rows.value.drop(1)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        compose.onNode(hasTestTag("rail")).assertIsNotFocused()
        assertEquals("the remote is on a button in the list", 1, compose.onAllNodes(isFocused() and hasClickAction()).fetchSemanticsNodes().size)
    }
}
