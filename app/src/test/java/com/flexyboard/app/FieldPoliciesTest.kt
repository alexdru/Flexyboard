package com.flexyboard.app

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.flexyboard.app.ime.FieldPolicies
import org.junit.Assert.*
import org.junit.Test

class FieldPoliciesTest {
    @Test fun webEditTextIsOrdinaryTextAndNoSuggestionsIsNotPrivate() {
        assertEquals(0, policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT).textType)
        val noSuggestions = policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertFalse(noSuggestions.privateField)
        assertFalse(noSuggestions.autoCorrecting)
        assertFalse(policy(InputType.TYPE_CLASS_TEXT).privateField)
        assertEquals(7, policy(InputType.TYPE_CLASS_PHONE).textType)
        assertEquals(7, policy(InputType.TYPE_CLASS_DATETIME).textType)
    }
    private fun policy(type: Int, options: Int = EditorInfo.IME_ACTION_DONE, autocorrection: Boolean = true) =
        FieldPolicies.from(EditorInfo().apply { inputType = type; imeOptions = options }, autocorrection)
    @Test fun passwordAndNumericPasswordDisableLearningAndCorrection() {
        for (type in listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)) {
            val policy = policy(type)
            assertTrue(policy.privateField); assertFalse(policy.autoCorrecting); assertFalse(policy.allowComposing)
            assertEquals(1, policy.textType); assertEquals(2, policy.correction); assertEquals(3, policy.capitalization)
        }
    }
    @Test fun noPersonalizedLearningPreservesNormalInputButMarksPrivate() {
        val policy = policy(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertTrue(policy.privateField); assertTrue(policy.allowComposing)
    }
    @Test fun fieldsMapToVerifiedNativeOrdinals() {
        assertEquals(3, policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS).textType)
        assertEquals(2, policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI).textType)
        assertEquals(7, policy(InputType.TYPE_CLASS_NUMBER).textType)
        assertEquals(5, policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).textType)
        assertEquals(4, policy(InputType.TYPE_NULL).textType)
    }
    @Test fun multilineNoEnterActionAndCapsRespectIndependentMasks() {
        val policy = policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        assertEquals(4, policy.action); assertEquals(1, policy.capitalization)
        assertEquals(5, policy(InputType.TYPE_CLASS_TEXT).action)
    }
    @Test fun autocorrectionOffSelectsNativeUserModeWithoutChangingComposerOrPrivacy() {
        for (variation in listOf(0, InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, InputType.TYPE_TEXT_VARIATION_URI)) {
            val type = InputType.TYPE_CLASS_TEXT or variation
            for (flags in listOf(0, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)) {
                val on = policy(type, flags)
                val off = policy(type, flags, autocorrection = false)
                assertEquals(on.copy(textType = 5), off)
                assertTrue(off.allowComposing)
                assertEquals(if (variation == InputType.TYPE_TEXT_VARIATION_URI) 0 else 1, off.correction)
            }
        }
    }

    @Test fun searchNoSuggestionsKeepsNativeTextWithoutEnablingDictionarySuggestions() {
        val search = policy(0x2a0001, 0x10000003)
        assertEquals(5, search.textType)
        assertEquals(0, search.action)
        assertEquals(1, search.correction)
        assertFalse(search.autoCorrecting)
        assertFalse(search.showCandidates)
        assertFalse(search.privateField)
        assertEquals(search, policy(0x2a0001, 0x10000003, autocorrection = false))

        val privateSearch = policy(0x2a0001, 0x10000003 or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertTrue(privateSearch.privateField)
        assertEquals(0, privateSearch.textType)
        assertEquals(2, privateSearch.correction)

        val appCompletes = policy(0x2a0001 or InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE, 0x10000003)
        assertFalse(appCompletes.showCandidates)
        assertEquals(2, appCompletes.correction)
    }

    @Test fun editorCompletionsAndMessagingHaveIndependentPolicies() {
        val completions = policy(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE)
        assertEquals(0, completions.textType)
        assertFalse(completions.showCandidates)
        assertFalse(completions.autoCorrecting)
        assertTrue(completions.allowComposing)
        for (variation in listOf(InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE, InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE)) {
            val message = policy(InputType.TYPE_CLASS_TEXT or variation, EditorInfo.IME_ACTION_SEND)
            assertEquals(0, message.textType)
            assertEquals(3, message.action)
            assertTrue(message.showCandidates)
            assertTrue(message.allowComposing)
        }
    }

    @Test fun autocorrectionPreferenceCannotOverrideEditorRestrictions() {
        for (type in listOf(
            InputType.TYPE_NULL,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) {
            val off = policy(type, autocorrection = false)
            assertEquals(policy(type), off)
            assertEquals(2, off.correction)
        }
    }
}
