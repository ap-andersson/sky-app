package se.andynet.skyapp.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected values are what tar1090 draws: CSS hsl() of its default ColorByAlt. */
class AltitudeColorsTest {
    @Test fun matchesTar1090() {
        assertEquals("#F05A0F", AltitudeColors.hex(0, false)) // hsl(20, 88%, 50%)
        assertEquals("#F05A0F", AltitudeColors.hex(-500, false))
        assertEquals("#24C50D", AltitudeColors.hex(10_000, false)) // hsl(112.5, 88%, 41%), checked with colorsys
        assertEquals("#CE0DCE", AltitudeColors.hex(40_000, false)) // hsl(300, 88%, 43%)
        assertEquals(AltitudeColors.hex(51_000, false), AltitudeColors.hex(60_000, false))
        assertEquals(AltitudeColors.GROUND, AltitudeColors.hex(3000, true))
        assertEquals(AltitudeColors.UNKNOWN, AltitudeColors.hex(null, false))
    }

    @Test fun rateLabel() {
        assertEquals("+1200fpm", Fmt.labelRate(1216))
        assertEquals("-800fpm", Fmt.labelRate(-832))
    }
}
