package cz.vymak.lampyris.ui.navigation

import cz.vymak.lampyris.domain.model.RepeatFrequency
import cz.vymak.lampyris.ui.history.TODAY
import cz.vymak.lampyris.ui.history.day
import cz.vymak.lampyris.ui.history.entry
import cz.vymak.lampyris.ui.regular.findSeries
import cz.vymak.lampyris.ui.regular.toPrefill
import cz.vymak.lampyris.ui.subscriptions.SubscriptionPrefill
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class SubscriptionEditorRouteTest {

    @Test
    fun `a prefilled editor survives the route`() {
        val prefill = SubscriptionPrefill("Energy", BigDecimal("3450.50"), "CZK", LocalDate.of(2027, 1, 18), RepeatFrequency.QUARTERLY, 1)
        assertEquals(prefill, SubscriptionEditorRoute.forNew(prefill).prefill())
        assertNull(SubscriptionEditorRoute().prefill())
        assertNull(SubscriptionEditorRoute(subscriptionId = "7").prefill())
    }

    @Test
    fun `every two weeks is every second week`() {
        val series = findSeries((0L..5L).map { entry(day("2026-10-08").plusWeeks(2 * it).toString(), "400", "Cleaning") }, TODAY).single()
        val prefill = series.toPrefill()
        assertEquals(RepeatFrequency.WEEKLY to 2, prefill.frequency to prefill.every)
        assertEquals("Cleaning", prefill.name)
        assertEquals(day("2026-12-31"), prefill.date)
    }
}
