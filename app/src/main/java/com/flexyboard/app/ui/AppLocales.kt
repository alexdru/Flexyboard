package com.flexyboard.app.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import com.flexyboard.app.engine.AppLanguage

internal object AppLocales {
    @RequiresApi(33)
    fun systemChoice(context: Context): AppLanguage =
        AppLanguage.fromTag(context.getSystemService(LocaleManager::class.java)
            .applicationLocales.get(0)?.toLanguageTag())

    @RequiresApi(33)
    fun setSystemChoice(context: Context, language: AppLanguage) {
        context.getSystemService(LocaleManager::class.java).applicationLocales =
            LocaleList.forLanguageTags(language.tag)
    }

    fun context(base: Context, legacyChoice: AppLanguage): Context {
        if (Build.VERSION.SDK_INT >= 33 || legacyChoice == AppLanguage.SYSTEM) return base
        return base.createConfigurationContext(Configuration().apply {
            setLocales(LocaleList.forLanguageTags(legacyChoice.tag))
        })
    }
}
