package com.kirtanya.reel.design

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.kirtanya.reel.ScreenRenders
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Walks every TV screen of [ScreenRenders] with the remote's arrow keys (real key events, so the screens' own key
 * handlers run) and checks how focus moves:
 * - **lost**: after a press nothing has focus (the next press lands wherever Android puts it, often the rail);
 * - **rail**: ▲ / ▼ from the page put the remote on the rail (only ◄ may go there);
 * - **back**: ▲ after ▼ doesn't come back to where ▼ started (the page jumps somewhere else);
 * - **mid-row**: moving ▲ / ▼ into a row after going → along the row before lands in the middle of it, not on its
 *   first card or the card you last left there.
 * Findings go to app/build/nav-walk/<screen>.txt; a screen fails on any finding not in design-baseline/nav-walk.txt.
 *   ./gradlew :app:testDebugUnitTest --tests 'com.kirtanya.reel.design.TvNavigationWalk'
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = ScreenRenders.PHONE)
class TvNavigationWalk(variant: Variant) : ScreenRenders(variant) {
    override val rendersBrand get() = false
    override val tvOnly get() = true
    override fun behaviour() = org.junit.Assume.assumeTrue("Behaviour render: its screen is walked by another render", false)

    private val density get() = RuntimeEnvironment.getApplication().resources.displayMetrics.density

    /** One focused element: its semantics id, what it says, where it is. */
    private data class Spot(val id: Int, val label: String, val box: Rect, val rowId: Int?) {
        override fun toString() = "\"$label\" @${box.left.toInt()},${box.top.toInt()}"
    }

    override fun onScreenReady(name: String, tv: Boolean, windows: Boolean) {
        // Dialogs and sheets: their own windows, walked by hand; the walk is for pages.
        assumeFalse("dialog", windows)
        val findings = ArrayList<String>()
        val start = focused()
        if (start == null) {
            if (focusables().isNotEmpty()) findings += "start | nothing focused when the page opens"
            report(name, findings)
            return
        }

        // ▼ to the bottom, then ▲ the same number of times: each ▲ should retrace the ▼ path.
        val down = ArrayList<Spot>().apply { add(start) }
        for (i in 0 until MAX_STEPS) {
            press(Key.DirectionDown)
            val now = focused()
            if (now == null) { findings += "lost | ▼ from ${down.last()}"; break }
            if (inRail(now)) { findings += "rail | ▼ from ${down.last()} went to the rail"; break }
            if (now.id == down.last().id) break
            down += now
        }
        val upFrom = focused()
        if (upFrom != null && !inRail(upFrom)) {
            var expectIndex = down.indexOfLast { it.id == upFrom.id }.let { if (it < 0) down.lastIndex else it }
            var at = upFrom
            // Capped: a ▲ that lands off the ▼ path resets expectIndex, possibly higher, and a cycle of those never ends
            // (tvSettingsHomeStorage looped for an hour in the design check).
            var steps = 0
            while (expectIndex > 0 && steps++ < MAX_STEPS) {
                press(Key.DirectionUp)
                val now = focused()
                if (now == null) { findings += "lost | ▲ from $at"; break }
                if (inRail(now)) { findings += "rail | ▲ from $at went to the rail"; break }
                val expected = down[expectIndex - 1]
                if (now.id != expected.id && now.label != expected.label) {
                    findings += "back | ▲ from $at went to $now, ▼ had come from $expected"
                    expectIndex = down.indexOfLast { it.id == now.id }.takeIf { it >= 0 } ?: break
                } else expectIndex--
                at = now
            }
        }

        // Zig-zag: → → → along a row, then ▼ into the next; then the same going ▲. Landing mid-row is a finding.
        for (dir in listOf(Key.DirectionDown, Key.DirectionUp)) {
            for (i in 0 until ZIGZAG_ROWS) {
                val before = focused() ?: break
                repeat(3) { press(Key.DirectionRight) }
                val along = focused() ?: run { findings += "lost | → from $before"; return@run null } ?: break
                val remembered = lastInRow.toMap()
                press(dir)
                val now = focused()
                val arrow = if (dir == Key.DirectionDown) "▼" else "▲"
                if (now == null) { findings += "lost | $arrow from $along"; break }
                if (inRail(now)) { findings += "rail | $arrow from $along went to the rail"; break }
                if (now.id == along.id) break
                // Only sideways-scrolling rows: grids and the keyboard rightly keep the column.
                if (now.rowId == null || now.rowId == along.rowId) continue
                // Back to the card you left in that row is right (focusRestorer), as on any TV home screen.
                if (remembered[now.rowId] == now.id) continue
                val row = sameRow(now)
                val first = row.minByOrNull { it.box.left }
                // A row that slides under a fixed start line puts any card at its start: only a card past the row's first
                // visible one, which isn't the row's start line, is mid-row.
                if (row.size > 1 && first != null && first.id != now.id && now.box.left - first.box.left > 8 * density) {
                    findings += "mid-row | $arrow from $along landed on $now, the row starts at $first"
                }
            }
        }
        report(name, findings)
    }

    private fun report(name: String, findings: List<String>) {
        val out = File("build/nav-walk/$name.txt")
        out.parentFile.mkdirs()
        out.writeText(findings.joinToString("\n") + "\n")
        val baseline = javaClass.classLoader?.getResource("design-baseline/nav-walk.txt")?.readText().orEmpty()
            .lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
        // Matched on screen + kind + the label it went from (positions shift with fonts and data).
        fun key(f: String) = "$name | " + f.substringBefore(" | ") + " | " + Regex("\"([^\"]*)\"").find(f)?.groupValues?.get(1).orEmpty()
        val new = findings.filter { key(it) !in baseline }
        assertTrue("TV navigation on $name:\n" + new.joinToString("\n") { "  $it   [${key(it)}]" }, new.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) {
        compose.onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }.performKeyInput { pressKey(key) }
        settle(STEP_MS)
        focused()?.let { f -> f.rowId?.let { lastInRow[it] = f.id } }
    }

    /** The card last focused in each sideways row (by the row's semantics id). */
    private val lastInRow = HashMap<Int, Int>()

    private fun focused(): Spot? = compose.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull()?.spot()

    private fun focusables(): List<Spot> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused)).fetchSemanticsNodes().map { it.spot() }

    /** Focusable elements on screen in [s]'s sideways row. */
    private fun sameRow(s: Spot): List<Spot> {
        val screenW = RuntimeEnvironment.getApplication().resources.displayMetrics.widthPixels
        return focusables().filter { o -> o.rowId == s.rowId && o.box.left >= 0 && o.box.right <= screenW && !inRail(o) }
    }

    /** The rail's icons end ~68 dp in from the left; nothing on a page is that narrow and that far left. */
    private fun inRail(s: Spot) = s.box.right <= RAIL_DP * density

    private fun SemanticsNode.spot(): Spot {
        val c = config
        val label = c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
            ?: c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
            ?: children.firstNotNullOfOrNull { ch -> ch.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } }
            ?: c.getOrNull(SemanticsProperties.TestTag)
            ?: "?"
        var p = parent
        while (p != null && p.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) == null) p = p.parent
        return Spot(id, label.take(40), boundsInRoot, p?.id)
    }

    companion object {
        private const val MAX_STEPS = 14
        private const val ZIGZAG_ROWS = 4
        private const val STEP_MS = 300L
        private const val RAIL_DP = 72

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = listOf(arrayOf<Any>(DEFAULT))
    }
}
