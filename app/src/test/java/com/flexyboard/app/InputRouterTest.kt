package com.flexyboard.app

import com.flexyboard.app.engine.*
import com.flexyboard.app.input.*
import org.junit.Assert.*
import org.junit.Test

class InputRouterTest {
    private fun fixture(consumed: Boolean = false): Pair<TestDriver, InputRouter> {
        val driver = TestDriver().apply { this.consumed = consumed }
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US"); driver.calls.clear()
        return driver to InputRouter(session, {}, {}, {})
    }
    private fun gesture(type: GestureType, key: KeyShape, end: Point = Point(0f, 50f)) =
        Gesture(type, Touch(Point(80f, 50f), key), Touch(end, key), 37)
    @Test fun tapPreservesRawCoordinatesAndDuration() {
        val (driver, router) = fixture()
        val input = gesture(GestureType.TAP, driver.letter, Point(76f, 55f))
        router.dispatch(input)
        assertEquals(input.press(), driver.lastPress)
        assertEquals(listOf("tap"), driver.calls)
    }
    @Test fun virtualKeyActivationSendsOneNativeTapAtItsCenter() {
        val (driver, router) = fixture()
        val key = driver.letter
        val center = Point(key.x, key.y)
        assertTrue(router.activateKey(key))
        assertEquals(PressPosition(center, center, 0L, center, key.width, key.height), driver.lastPress)
        assertEquals(listOf("tap"), driver.calls)
    }
    @Test fun virtualKeyCannotActivateAfterNativeLayoutChanges() {
        val (driver, router) = fixture()
        assertFalse(router.activateKey(driver.letter.copy(keyboard = 13)))
        assertTrue(driver.calls.isEmpty())
    }
    @Test fun virtualShiftLongActionUsesNativeCapsLockOnlyForCurrentShift() {
        val driver = object : TestDriver() {
            override fun nearest(point: Point) = letter.copy(type = 22)
        }
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US")
        driver.calls.clear()
        val router = InputRouter(session, {}, {}, {})
        assertFalse(router.activateCapsLock(driver.letter))
        assertTrue(router.activateCapsLock(driver.letter.copy(type = 22)))
        assertEquals(listOf("caps:2"), driver.calls)
    }
    @Test fun emojiSlotsUseHostActionForTapAndAccessibilityWithoutNativeTap() {
        for ((keyboard, type) in listOf(0 to 13, 1 to 13, 2 to 20, 3 to 20)) {
            val driver = object : TestDriver() {
                override fun nearest(point: Point) = letter.copy(keyboard = keyboard, type = type)
            }
            val key = driver.nearest(Point(50f, 50f))
            val session = EngineSession(::prepared) { _, _ -> driver }
            session.switchLanguage("en-US")
            driver.calls.clear()
            var opened = 0
            var available = true
            val router = InputRouter(session, {}, {}, {}, emojiAvailable = { available }, openEmoji = { opened++ })
            router.dispatch(gesture(GestureType.DOWN, key))
            assertTrue(router.dispatch(gesture(GestureType.TAP, key)))
            assertTrue(router.activateKey(key))
            available = false
            assertFalse(router.activateKey(key))
            assertEquals(2, opened)
            assertTrue(driver.calls.isEmpty())
        }
    }

    @Test fun consumedNativeSwipeNeverRunsFallback() {
        val (driver, router) = fixture(true)
        router.dispatch(gesture(GestureType.LEFT, driver.letter))
        assertEquals(listOf("swipe"), driver.calls)
    }
    @Test fun fallbackFollowsNativeAndPreservesDistanceAndAngle() {
        val (driver, router) = fixture()
        router.dispatch(gesture(GestureType.LEFT, driver.letter))
        assertEquals(listOf("swipe", "delete:80.0"), driver.calls)
        assertEquals((Math.PI / 2).toFloat(), driver.lastAngle, .00001f)
    }
    @Test fun verticalGesturesCycleNativeSuggestions() {
        val (driver, router) = fixture()
        router.dispatch(gesture(GestureType.UP_SWIPE, driver.letter))
        router.dispatch(gesture(GestureType.DOWN_SWIPE, driver.letter))
        assertEquals(listOf("swipe", "previous", "swipe", "next"), driver.calls)
        driver.calls.clear()
        driver.consumed = true
        router.dispatch(gesture(GestureType.UP_SWIPE, driver.letter))
        router.dispatch(gesture(GestureType.DOWN_SWIPE, driver.letter))
        assertEquals(listOf("swipe", "swipe"), driver.calls)
    }

    @Test fun symbolsModifiersKeepNativeTransitionsAndHaveDistinctDestinations() {
        val (driver, router) = fixture()
        val transitions = listOf(Triple(0, 15, KeyboardDestination.NUMBERS),
            Triple(2, 8, KeyboardDestination.SYMBOLS), Triple(3, 15, KeyboardDestination.NUMBERS),
            Triple(3, 12, KeyboardDestination.LETTERS))
        for ((keyboard, type, destination) in transitions) {
            val key = driver.letter.copy(keyboard = keyboard, type = type)
            val down = gesture(GestureType.DOWN, key)
            assertEquals(destination, key.destination)
            router.dispatch(down)
            router.dispatch(gesture(GestureType.TAP, key))
            assertEquals(down.press(), driver.lastPress)
        }
        assertEquals(List(transitions.size) { "tap" }, driver.calls)
    }
    @Test fun punctuationAndSpacebarLanguageHaveSeparateFallbacks() {
        val driver = TestDriver()
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US"); driver.calls.clear()
        var switches = 0
        val router = InputRouter(session, { switches++ }, {}, {})
        router.dispatch(gesture(GestureType.RIGHT, driver.letter.copy(type = 14)))
        router.dispatch(gesture(GestureType.LEFT, driver.letter.copy(type = 5)))
        assertEquals(listOf("swipe", "punct:true", "swipe"), driver.calls)
        assertEquals(1, switches)
    }
    @Test fun validatorCanRejectTapAndFallbackDeleteWithoutBypassingNativeSwipe() {
        val driver = TestDriver()
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US"); driver.calls.clear()
        val router = InputRouter(session, {}, {}, {}, { _, _ -> false })
        router.dispatch(gesture(GestureType.TAP, driver.letter))
        router.dispatch(gesture(GestureType.LEFT, driver.letter))
        assertEquals(listOf("swipe"), driver.calls)
    }
    @Test fun longHoldOfAlreadyLockedShiftPreservesCapitalization() {
        val (driver, router) = fixture()
        router.dispatch(gesture(GestureType.LONG_HOLD, driver.letter.copy(type = 23)))
        assertEquals(listOf("caps:0"), driver.calls)
    }
    @Test fun punctuationTapKeepsRawNativeTapAndNeverCommitsOrAddsSpaceInJava() {
        val (driver, router) = fixture()
        val input = gesture(GestureType.TAP, driver.letter.copy(type = 14, labels = listOf(".")))
        router.dispatch(input)
        assertEquals(listOf("tap"), driver.calls)
        assertEquals(input.press(), driver.lastPress)
    }
    @Test fun consumedRightNeverAlsoInvokesSpaceOrPunctuationFallback() {
        for (type in listOf(1, 5, 14)) {
            val (driver, router) = fixture(true)
            router.dispatch(gesture(GestureType.RIGHT, driver.letter.copy(type = type)))
            assertEquals(listOf("swipe"), driver.calls)
        }
    }
    @Test fun modifierIsSentOnDownAndNotAgainOnTap() {
        val (driver, router) = fixture()
        val key = driver.letter.copy(type = 2)
        assertFalse(router.dispatch(gesture(GestureType.DOWN, key)))
        router.dispatch(gesture(GestureType.TAP, key))
        assertEquals(listOf("tap"), driver.calls)
    }
}
