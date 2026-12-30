package com.aistudio.socialsphere.crmlxb.utils

import android.content.Context
import android.content.res.Configuration
import com.aistudio.socialsphere.crmlxb.ui.screens.AppSettings
import java.util.Locale

/**
 * Контекст с языком, выбранным В ПРИЛОЖЕНИИ. AppCompatDelegate до Android 13 меняет локаль только у Activity:
 * у BroadcastReceiver и applicationContext остаётся язык системы, и уведомления приходили не на том языке.
 * Годится только для чтения ресурсов (это не ContextWrapper над Activity).
 */
fun Context.appLocalized(): Context {
    AppSettings.init(applicationContext ?: this)
    val conf = Configuration(resources.configuration)
    conf.setLocale(Locale(AppSettings.currentLanguage.value.code))
    return createConfigurationContext(conf)
}
