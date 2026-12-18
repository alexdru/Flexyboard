package com.flexyboard.app.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.flexyboard.app.engine.FieldPolicy

object FieldPolicies {
    // Numeric values verified against original DEX enums; no old package-specific workarounds.
    fun from(info: EditorInfo, autocorrection: Boolean = true): FieldPolicy {
        val kind = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val password = (kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val numeric = kind in setOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)
        val text = kind == InputType.TYPE_CLASS_TEXT
        val rawKeys = kind == InputType.TYPE_NULL
        val noSuggestions = text && info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        val editorCompletes = text && info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE != 0
        val email = kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        val url = kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_URI)
        val sensitive = password || info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        val action = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) 4 else when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> 0
            EditorInfo.IME_ACTION_GO -> 1
            EditorInfo.IME_ACTION_NEXT -> 2
            EditorInfo.IME_ACTION_SEND -> 3
            EditorInfo.IME_ACTION_DONE -> 5
            EditorInfo.IME_ACTION_NONE -> 7
            else -> 4
        }
        // USER_AC_OFF retains native word boundaries without automatically replacing text.
        // Leave address, app-completed and private fields on their own policies.
        val literalWordGestures = noSuggestions && !sensitive && !email && !url && !editorCompletes
        val correct = text && !password && !noSuggestions && !email && !editorCompletes
        val caps = when {
            password || numeric || email || url || rawKeys || noSuggestions -> 3
            info.inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0 -> 2
            info.inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0 -> 1
            else -> 0
        }
        return FieldPolicy(
            textType = when {
                password -> 1
                rawKeys -> 4
                numeric -> 7
                email -> 3
                // Keep the text engine for NO_SUGGESTIONS so native word gestures remain available.
                // The editor's restriction is applied independently to correction and candidate UI.
                literalWordGestures || !autocorrection && !noSuggestions -> 5
                url -> 2
                else -> 0
            },
            correction = when {
                literalWordGestures -> 1
                !correct -> 2
                url -> 0
                else -> 1
            },
            action = action, punctuation = if (email || url) 1 else 2, capitalization = caps,
            allowComposing = text && !password && !email && !noSuggestions,
            autoCorrecting = correct, numberMode = numeric, variation = variation, privateField = sensitive,
            showCandidates = text && !sensitive && !noSuggestions && !editorCompletes
        )
    }
}
