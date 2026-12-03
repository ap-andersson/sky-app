package se.andynet.skyapp.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test

class VerticalTrendTest {
    private fun run(vararg steps: Pair<Int?, Trend>, onGround: Boolean = false) {
        val t = TrendTracker(enterFpm = 400, leaveFpm = 150, holdS = 6.0)
        steps.forEachIndexed { i, (rate, want) ->
            assertEquals("step $i (rate $rate)", want, t.update("abc", rate, onGround, i.toDouble()))
        }
    }

    @Test fun firstSightingShowsAtOnce() = run(1200 to Trend.CLIMB)

    @Test fun smallCorrectionsStayLevel() = run(
        0 to Trend.LEVEL, 256 to Trend.LEVEL, -320 to Trend.LEVEL, 128 to Trend.LEVEL, 384 to Trend.LEVEL,
    )

    @Test fun climbShowsAfterHold() = run(
        0 to Trend.LEVEL,
        800 to Trend.LEVEL, 800 to Trend.LEVEL, 900 to Trend.LEVEL, 1000 to Trend.LEVEL,
        1000 to Trend.LEVEL, 1000 to Trend.LEVEL, 1000 to Trend.CLIMB, // 6 s after it began
    )

    @Test fun shortBurstIsIgnored() = run(
        0 to Trend.LEVEL, 900 to Trend.LEVEL, 900 to Trend.LEVEL, 0 to Trend.LEVEL,
        900 to Trend.LEVEL, 900 to Trend.LEVEL, 900 to Trend.LEVEL, // the hold starts over
    )

    @Test fun slowingClimbKeepsArrowUntilLevel() = run(
        1500 to Trend.CLIMB, 300 to Trend.CLIMB, 200 to Trend.CLIMB, 160 to Trend.CLIMB, // still in the band
        64 to Trend.CLIMB, 0 to Trend.CLIMB, 0 to Trend.CLIMB, 0 to Trend.CLIMB, 0 to Trend.CLIMB,
        0 to Trend.CLIMB, 0 to Trend.LEVEL,
    )

    @Test fun missingRateKeepsTrend() = run(-1500 to Trend.DESCEND, null to Trend.DESCEND, null to Trend.DESCEND)

    @Test fun groundIsLevel() = run(1500 to Trend.LEVEL, onGround = true)

    @Test fun goneAircraftAreForgotten() {
        val t = TrendTracker()
        t.update("abc", 1500, false, 0.0)
        assertEquals(emptyMap<String, Trend>(), t.update(emptyList(), 1.0))
        assertEquals(Trend.LEVEL, t.update("abc", 0, false, 2.0))
    }
}
