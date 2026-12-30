package `in`.devos.browser.ui.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic year-boundary & leap-year tests for HistoryScreenKt date grouping.
 */
@RunWith(AndroidJUnit4::class)
class HistoryGroupingTest {

    private fun ms(year: Int, monthZeroBased: Int, day: Int, hour: Int, min: Int, sec: Int): Long {
        return Calendar.getInstance().apply {
            set(year, monthZeroBased, day, hour, min, sec)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun yearBoundaryClassifiesDec31AsYesterdayOnJan1() {
        val jan1 = ms(2027, Calendar.JANUARY, 1, 0, 0, 5)
        val dec31Late = ms(2026, Calendar.DECEMBER, 31, 23, 59, 59)
        val dec31Early = ms(2026, Calendar.DECEMBER, 31, 0, 0, 0)
        val dec30 = ms(2026, Calendar.DECEMBER, 30, 12, 0, 0)
        val dec25 = ms(2026, Calendar.DECEMBER, 25, 0, 0, 0)
        val dec24 = ms(2026, Calendar.DECEMBER, 24, 23, 59, 59)

        assertEquals("Today", historyBucketAt(jan1, jan1, false))
        assertEquals("आज", historyBucketAt(jan1, jan1, true))
        assertEquals("Yesterday", historyBucketAt(dec31Late, jan1, false))
        assertEquals("कल", historyBucketAt(dec31Late, jan1, true))
        assertEquals("Yesterday", historyBucketAt(dec31Early, jan1, false))
        assertEquals("Last 7 Days", historyBucketAt(dec30, jan1, false))
        assertEquals("Last 7 Days", historyBucketAt(dec25, jan1, false))
        assertEquals("Older", historyBucketAt(dec24, jan1, false))
    }

    @Test
    fun leapYearBoundaryClassifiesFeb29AsYesterdayOnMar1() {
        val mar1 = ms(2024, Calendar.MARCH, 1, 9, 0, 0)
        val feb29 = ms(2024, Calendar.FEBRUARY, 29, 22, 15, 0)
        assertEquals("Yesterday", historyBucketAt(feb29, mar1, false))
    }
}
