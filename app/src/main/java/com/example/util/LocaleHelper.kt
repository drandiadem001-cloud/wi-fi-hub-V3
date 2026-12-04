package com.example.util

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import com.example.domain.model.AppLanguage
import java.util.Locale

object LocaleHelper {
  fun localizedContext(base: Context, language: AppLanguage): Context {
    val locale = Locale.forLanguageTag(language.code)
    Locale.setDefault(locale)
    val config = Configuration(base.resources.configuration)
    config.setLocales(LocaleList(locale))
    config.setLayoutDirection(locale)
    return base.createConfigurationContext(config)
  }
}
