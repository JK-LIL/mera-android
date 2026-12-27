package io.github.nanomuse.ui.pet

import io.github.nanomuse.care.CareResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeraPetTouchFeedbackTest {
    @Test fun `only the first head pet pays and only an error fails`() {
        assertEquals(MeraPetTouchFeedback.REWARD, meraPetTouchFeedback(CareResult.PETTED))
        assertEquals(MeraPetTouchFeedback.ERROR, meraPetTouchFeedback(CareResult.ERROR))
        for (result in listOf(
            CareResult.BOUGHT,
            CareResult.SERVED,
            CareResult.ALREADY_PETTED,
            CareResult.TOO_POOR,
            CareResult.EMPTY,
            CareResult.STOCK_FULL,
            CareResult.QUOTE_CHANGED,
        )) {
            assertNull("$result must stay silent", meraPetTouchFeedback(result))
        }
    }
}
