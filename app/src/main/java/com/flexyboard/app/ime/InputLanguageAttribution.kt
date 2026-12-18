package com.flexyboard.app.ime

import android.content.ComponentName
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import com.flexyboard.app.engine.LanguageSpec
import com.flexyboard.app.engine.Languages

/** Exposes the current working language as the IME's only Android subtype. */
internal class InputLanguageAttribution(service: InputMethodService) {
    private val manager = service.getSystemService(InputMethodManager::class.java)
    private val imeId = ComponentName(service, service.javaClass).flattenToShortString()
    private var published: String? = null

    @Suppress("DEPRECATION")
    fun publish(tag: String) {
        if (published == tag) return
        val language = Languages.get(tag)
        val subtype = subtype(language)
        val registered = manager.enabledInputMethodList.firstOrNull { it.id == imeId }
        if (registered == null) return
        if (registered.subtypeCount != 1 || registered.getSubtypeAt(0) != subtype) {
            // The public runtime registration API replaces this IME's additional subtype list.
            // One implicit subtype lets Android recompute its choice without restarting the editor.
            try {
                manager.setAdditionalInputMethodSubtypes(imeId, arrayOf(subtype))
            } catch (_: SecurityException) {
                return // Input ownership may have changed before Android handled the call.
            }
        }
        published = tag
    }

    private fun subtype(language: LanguageSpec): InputMethodSubtype =
        InputMethodSubtype.InputMethodSubtypeBuilder()
            .setSubtypeId(language.androidSubtypeId)
            .setSubtypeLocale(language.tag.replace('-', '_'))
            .setLanguageTag(language.tag)
            .setSubtypeMode("keyboard")
            .setIsAsciiCapable(language.tag == "en-US")
            .setOverridesImplicitlyEnabledSubtype(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setSubtypeNameOverride(language.nativeName)
                }
            }
            .build()
}
