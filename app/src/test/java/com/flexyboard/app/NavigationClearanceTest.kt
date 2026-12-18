package com.flexyboard.app

import com.flexyboard.app.ui.EdgeSpace
import com.flexyboard.app.ui.NavigationClearance
import org.junit.Assert.*
import org.junit.Test

class NavigationClearanceTest {
    private fun result(w: Int = 1080, h: Int = 997, nav: EdgeSpace = EdgeSpace(),
        tap: EdgeSpace = EdgeSpace(), top: Int = 0, height: Int = h) =
        NavigationClearance.calculate(w, h, 0, top, w, height, nav, tap)
    @Test fun panelFitsShortWindowAndRestoresRequestedHeight() {
        assertEquals(504, NavigationClearance.panelHeight(630, 997, 493))
        assertEquals(630, NavigationClearance.panelHeight(630, 2400, 493))
    }
    @Test fun panelNeverExtendsPastOccupiedWindow() {
        assertEquals(0, NavigationClearance.panelHeight(630, 300, 493))
        assertEquals(0, NavigationClearance.panelHeight(630, Int.MIN_VALUE, Int.MAX_VALUE))
    }
    @Test fun zeroInsets() { assertEquals(EdgeSpace(), result()) }
    @Test fun unionNotSum() { assertEquals(126, result(nav=EdgeSpace(bottom=63),tap=EdgeSpace(bottom=126)).bottom) }
    @Test fun repeatedAndHiddenShownAreIdempotent() {
        repeat(4) { assertEquals(126, result(nav=EdgeSpace(bottom=126)).bottom) }
    }
    @Test fun parentAlreadyReservesBar() {
        assertEquals(0, result(nav=EdgeSpace(bottom=126),height=871).bottom)
    }
    @Test fun windowResizedAndRootOffset() {
        assertEquals(70, result(h=700,top=200,height=500,nav=EdgeSpace(bottom=70)).bottom)
    }
    @Test fun landscapeSideNavigation() {
        assertEquals(EdgeSpace(right=126), result(w=2400,h=1080,nav=EdgeSpace(right=126)))
    }
    @Test fun pixelsAreNotDensityScaled() {
        for (density in listOf(1f,2.625f,3f)) {
            val panelHeight = (240*density).toInt()
            assertEquals(126, result(h=panelHeight+126,nav=EdgeSpace(bottom=126)).bottom)
        }
    }
    @Test fun bottomKeyBoundaryEndsAtSafeEdge() {
        val pad = result(nav=EdgeSpace(bottom=63),tap=EdgeSpace(bottom=126)).bottom
        val bottom = 997-pad
        assertEquals(871,bottom)
        assertTrue(bottom-1 < 997-126)
        assertFalse(bottom < 997-126)
    }
}
