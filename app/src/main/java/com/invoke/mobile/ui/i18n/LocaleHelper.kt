package com.invoke.mobile.ui.i18n

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.invoke.mobile.data.AppLanguage
import java.util.Locale

fun applyAppLocale(context: Context, language: AppLanguage): Context {
    val locale: Locale? = when (language) {
        AppLanguage.SYSTEM -> null
        AppLanguage.ENGLISH -> Locale.ENGLISH
        AppLanguage.ARABIC -> Locale("ar")
    }
    val config = Configuration(context.resources.configuration)
    if (locale != null) {
        config.setLocales(LocaleList(locale))
    } else {
        config.setLocales(LocaleList.getEmptyLocaleList())
    }
    return context.createConfigurationContext(config)
}

fun isRtlLanguage(language: AppLanguage): Boolean {
    val locale = when (language) {
        AppLanguage.ENGLISH -> Locale.ENGLISH
        AppLanguage.ARABIC -> Locale("ar")
        AppLanguage.SYSTEM -> Locale.getDefault()
    }
    return Character.getDirectionality(locale.displayName.first()) == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
        locale.language == "ar"
}
