package com.flexyboard.app

import com.flexyboard.app.engine.*
import org.junit.Assert.*
import org.junit.Test

class EngineSessionTest {
    @Test fun reentrantEditorDetachImmediatelyRejectsOldCallbacksBeforeNativeUnwinds() {
        lateinit var gate: CallbackGate
        val driver = TestDriver()
        val session = EngineSession(::prepared) { _, owner -> gate = owner; driver }
        session.switchLanguage("en-US")
        session.withDriver {
            session.detachEditor()
            assertFalse(gate.active)
            assertEquals("en-US", session.language)
            assertFalse(driver.calls.contains("dispose"))
        }
        assertNull(session.language)
        assertTrue(driver.calls.contains("dispose"))
    }
    @Test fun editorDetachRevokesGateBeforeFinishAndRecreatesSameLanguage() {
        val gates = mutableListOf<CallbackGate>()
        val session = EngineSession(::prepared) { _, gate ->
            gates += gate
            object : TestDriver() {
                override fun finish() { assertFalse(gate.active) }
            }
        }
        session.switchLanguage("en-US")
        session.detachEditor()
        assertNull(session.language)
        assertNull(session.withDriver { error("Detached owner") })
        session.switchLanguage("en-US")
        assertEquals(2, gates.size)
        assertFalse(gates.first().active)
        assertTrue(gates.last().active)
    }
    @Test fun closesAllOwnedResourcesOnceAndBlocksFurtherCalls() {
        val driver = TestDriver()
        lateinit var gate: CallbackGate
        val session = EngineSession(::prepared) { _, g -> gate = g; driver }
        session.switchLanguage("en-US")
        session.close(); session.close()
        assertFalse(gate.active)
        assertEquals(1, driver.calls.count { it == "dispose" })
        assertTrue(driver.calls.indexOf("finish") < driver.calls.indexOf("dispose"))
        assertNull(session.withDriver { error("Must never invoke after close") })
    }
    @Test fun invalidResourceLeavesCurrentSessionIntact() {
        val driver = TestDriver()
        val session = EngineSession({ tag -> if (tag == "ru-RU") error("Synthetic admission failure") else prepared(tag) }) { _, _ -> driver }
        session.switchLanguage("en-US")
        assertThrows(IllegalStateException::class.java) { session.switchLanguage("ru-RU") }
        assertEquals("en-US", session.language)
        assertFalse(driver.calls.contains("dispose"))
    }
    @Test fun constructionFailureRestoresPreviousLanguageAndInvalidatesFailedGate() {
        val gates = mutableListOf<CallbackGate>()
        val instances = mutableListOf<TestDriver>()
        val session = EngineSession(::prepared) { resource, gate ->
            gates += gate
            if (resource.spec.tag == "ru-RU") error("Synthetic init failure")
            TestDriver().also { instances += it }
        }
        session.switchLanguage("en-US")
        session.start()
        assertThrows(IllegalStateException::class.java) { session.switchLanguage("ru-RU") }
        assertEquals("en-US", session.language)
        assertEquals(2, instances.size)
        assertTrue(instances.last().calls.contains("start"))
        assertFalse(gates[0].active); assertFalse(gates[1].active); assertTrue(gates[2].active)
        assertEquals(1, instances[0].calls.count { it == "dispose" })
    }
    @Test fun transitionInsideCallbackWaitsForNativeStackToReturn() {
        val calls = mutableListOf<String>()
        lateinit var session: EngineSession
        val first = TestDriver(calls)
        session = EngineSession(::prepared) { _, _ -> first }
        session.switchLanguage("en-US")
        first.onTap = {
            calls += "callback"
            session.afterCall { calls += "transition"; session.switchLanguage("ru-RU") }
            calls += "callback-return"
        }
        session.withDriver { it.tap(PressPosition(Point(1f, 2f), Point(3f, 4f), 10)); calls += "native-return" }
        assertTrue(calls.indexOf("transition") > calls.indexOf("native-return"))
        assertTrue(calls.indexOf("finish") > calls.indexOf("callback-return"))
        assertEquals("ru-RU", session.language)
    }
    @Test fun afterCallScopeSeesSynchronousNestedLanguageTransition() {
        val session = EngineSession(::prepared) { _, _ -> TestDriver() }
        session.switchLanguage("en-US")
        session.withDriver {
            session.afterCall {
                session.switchLanguage("ru-RU")
                assertEquals("ru-RU", session.language)
                session.start()
            }
        }
        assertEquals("ru-RU", session.language)
    }
    @Test fun reentrantLifecycleRequestsAreNotOverwritten() {
        val resources = mutableListOf<String>()
        val gates = mutableListOf<CallbackGate>()
        val session = EngineSession(::prepared) { resource, gate ->
            resources += resource.spec.tag; gates += gate; TestDriver()
        }
        session.switchLanguage("en-US")
        session.withDriver {
            session.switchLanguage("ru-RU")
            session.switchLanguage("en-US")
        }
        assertEquals(listOf("en-US", "ru-RU", "en-US"), resources)
        assertFalse(gates[0].active); assertFalse(gates[1].active); assertTrue(gates[2].active)
        assertEquals(3L, session.generation)
    }
    @Test fun closeCannotBeLostBehindLaterLanguageRequest() {
        val session = EngineSession(::prepared) { _, _ -> TestDriver() }
        session.switchLanguage("en-US")
        session.withDriver {
            session.close()
            session.switchLanguage("ru-RU")
        }
        assertTrue(session.closed); assertNull(session.language)
    }
    @Test fun rapidRecreationKeepsOnlyLatestGateLive() {
        val gates = mutableListOf<CallbackGate>()
        val session = EngineSession(::prepared) { _, gate -> gates += gate; TestDriver() }
        repeat(100) { session.switchLanguage(if (it % 2 == 0) "en-US" else "ru-RU") }
        assertEquals(1, gates.count { it.active }); assertTrue(gates.last().active)
        assertEquals(100L, session.generation)
    }
    @Test fun closeFromCallbackDefersDestruction() {
        val calls = mutableListOf<String>()
        val driver = TestDriver(calls)
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US")
        session.withDriver { session.close(); assertFalse(session.closed); calls += "unwind" }
        assertTrue(session.closed)
        assertTrue(calls.indexOf("dispose") > calls.indexOf("unwind"))
    }
    @Test fun preferenceWriteRequiresAnActiveNonPrivateOwner() {
        val gate = CallbackGate()
        assertTrue(gate.admitsPreferenceWrite(privateField = false))
        assertFalse(gate.admitsPreferenceWrite(privateField = true))
        gate.close()
        assertFalse(gate.admitsPreferenceWrite(privateField = false))
        assertFalse(gate.admitsPreferenceWrite(privateField = true))
    }

    @Test fun typingOptionsAreAppliedAfterNativeReturnsAndReachTheNextOwner() {
        val received = mutableListOf<Pair<String, NativeTypingOptions>>()
        val session = EngineSession(::prepared) { resource, _ ->
            object : TestDriver() {
                override fun configure(policy: FieldPolicy, options: NativeTypingOptions) {
                    received += resource.spec.tag to options
                }
            }
        }
        val options = NativeTypingOptions(doubleSpacePunctuation = false, backspaceUndo = false)
        session.switchLanguage("en-US")
        session.withDriver {
            session.configure(FieldPolicy(textType = 5), options)
            session.switchLanguage("ru-RU")
            assertEquals(listOf("en-US" to NativeTypingOptions()), received)
        }
        assertEquals(listOf("en-US" to NativeTypingOptions(), "en-US" to options, "ru-RU" to options), received)
    }
}
