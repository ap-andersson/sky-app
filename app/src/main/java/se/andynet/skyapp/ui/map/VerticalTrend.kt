package se.andynet.skyapp.ui.map

import se.andynet.skyapp.data.adsb.Aircraft

enum class Trend { LEVEL, CLIMB, DESCEND }

/**
 * Whether each aircraft is climbing or descending, for the ↑/↓ after its altitude. Slow on
 * purpose, so small corrections in level flight don't make the arrow come and go:
 *
 * - It takes a vertical rate of [enterFpm] to count as climbing or descending, and the rate has
 *   to fall below [leaveFpm] to count as level again. In between, the aircraft keeps its trend.
 * - A change only shows once it has held for [holdS] seconds.
 *
 * An aircraft seen for the first time gets its trend at once; on the ground it's always level.
 * Pure Kotlin, so it's unit tested.
 */
class TrendTracker(
    private val enterFpm: Int = 400,
    private val leaveFpm: Int = 150,
    private val holdS: Double = 6.0,
) {
    private class State(var shown: Trend, var pending: Trend, var since: Double)

    private val states = HashMap<String, State>()

    /** Updates every aircraft in [list] at time [now] (epoch seconds) and forgets the rest. */
    fun update(list: List<Aircraft>, now: Double): Map<String, Trend> {
        val out = HashMap<String, Trend>(list.size)
        for (a in list) out[a.hex] = update(a.hex, a.verticalRate, a.onGround, now)
        states.keys.retainAll(out.keys)
        return out
    }

    fun update(hex: String, rate: Int?, onGround: Boolean, now: Double): Trend {
        val st = states[hex]
        if (onGround) {
            states[hex] = State(Trend.LEVEL, Trend.LEVEL, now)
            return Trend.LEVEL
        }
        if (st == null) {
            val t = target(Trend.LEVEL, rate)
            states[hex] = State(t, t, now)
            return t
        }
        val t = target(st.shown, rate)
        when {
            t == st.shown -> st.pending = t
            t != st.pending -> { st.pending = t; st.since = now }
            now - st.since >= holdS -> st.shown = t
        }
        return st.shown
    }

    /** What [rate] points to, given what is shown now. */
    private fun target(shown: Trend, rate: Int?): Trend = when {
        rate == null -> shown
        rate >= enterFpm -> Trend.CLIMB
        rate <= -enterFpm -> Trend.DESCEND
        rate > -leaveFpm && rate < leaveFpm -> Trend.LEVEL
        shown == Trend.CLIMB && rate > 0 -> Trend.CLIMB
        shown == Trend.DESCEND && rate < 0 -> Trend.DESCEND
        else -> Trend.LEVEL
    }
}
