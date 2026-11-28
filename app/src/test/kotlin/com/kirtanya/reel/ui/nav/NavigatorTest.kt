package com.kirtanya.reel.ui.nav

import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.core.tmdb.TitleRef
import org.junit.Assert.assertEquals
import org.junit.Test

/** Back from the player lands on the title page: the Sources page gives way, and the stack survives the app being killed. */
class NavigatorTest {
    private val show = TitleRef(MediaType.TV, 1399)

    @Test fun playingFromSourcesAboveItsTitleLeavesTheTitle() {
        val nav = Navigator()
        nav.open(Dest.Title(show))
        val sources = Dest.Sources(show, 2, 3)
        nav.open(sources)
        nav.leaveForTitle(sources)
        assertEquals(listOf<Dest>(Dest.Title(show)), nav.stack.toList())
    }

    @Test fun playingFromSourcesWithNoTitleBelowPutsTheTitleThere() {
        val nav = Navigator()
        val sources = Dest.Sources(show, 2, 3)
        nav.open(sources)
        nav.leaveForTitle(sources)
        assertEquals(listOf<Dest>(Dest.Title(show, 2)), nav.stack.toList())
    }

    @Test fun theTabAndPagesSurviveSavedState() {
        val nav = Navigator().apply {
            select(Tab.Downloads)
            open(Dest.Title(show, 2))
            open(Dest.Person(17, "Kit | Harington"))
            open(Dest.Collection("Popular"))
            open(Dest.Sources(TitleRef(MediaType.MOVIE, 550), download = true, replacing = "abc"))
        }
        val saved = with(NavSaver) { androidx.compose.runtime.saveable.SaverScope { true }.save(nav) }!!
        val back = NavSaver.restore(saved)!!
        assertEquals(Tab.Downloads, back.tab)
        assertEquals(
            listOf(Dest.Title(show, 2), Dest.Person(17, "Kit   Harington"), Dest.Sources(TitleRef(MediaType.MOVIE, 550), download = true, replacing = "abc")),
            back.stack.toList(),
        )
    }
}
