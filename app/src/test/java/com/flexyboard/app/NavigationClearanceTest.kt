package com.flexyboard.app

import com.flexyboard.app.ui.NavigationClearance
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationClearanceTest {
    @Test fun panelFitsShortWindowAndRestoresRequestedHeight() {
        assertEquals(504, NavigationClearance.panelHeight(630, 997, 493))
        assertEquals(630, NavigationClearance.panelHeight(630, 2400, 493))
    }
    @Test fun panelNeverExtendsPastOccupiedWindow() {
        assertEquals(0, NavigationClearance.panelHeight(630, 300, 493))
        assertEquals(0, NavigationClearance.panelHeight(630, Int.MIN_VALUE, Int.MAX_VALUE))
    }
}
