package com.aistudio.socialsphere.crmlxb.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aistudio.socialsphere.crmlxb.R
import com.aistudio.socialsphere.crmlxb.data.local.SocialsphereDatabase
import com.aistudio.socialsphere.crmlxb.model.CommunicationRhythm
import com.aistudio.socialsphere.crmlxb.ui.screens.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Ежедневная проверка «пора связаться»: по ритму общения и дате последнего
 * контакта. Читает БД напрямую (cold-safe), показывает уведомления с кнопками
 * «Позвонить»/«Написать» и переустанавливает себя на следующий день.
 */
class StaleContactsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        AppSettings.init(context)
        val remindStale = AppSettings.remindStaleContacts.value
        val remindBday  = AppSettings.remindBirthdays.value
        val remindNoStep = AppSettings.remindNoNextStep.value
        if (!AppSettings.isNotificationsEnabled.value ||
            (!remindStale && !remindBday && !remindNoStep)
        ) {
            pending.finish(); return
        }
        // Та же БД, к которой подключается AppStateStore (в проде — общий синглтон).
        val db = com.aistudio.socialsphere.crmlxb.data.AppStateStore.databaseFor(context)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val contacts = db.contactDao().getAllContacts()
                val phones = db.contactDao().getContactPhones()
                fun phoneOf(cid: String) = phones.firstOrNull { it.contactId == cid && it.isPrimary }
                    ?.number ?: phones.firstOrNull { it.contactId == cid }?.number
                NotificationHelper.createNotificationChannel(context)
                val strings = context.appLocalized()

                // ── Пора связаться (по ритму) ──
                if (remindStale) {
                    contacts.mapNotNull { c ->
                        val rhythm = try { CommunicationRhythm.valueOf(c.communicationRhythm) }
                            catch (e: Exception) { CommunicationRhythm.NOT_TRACKED }
                        val days = StaleContacts.overdueDays(rhythm, c.lastContactDate, c.customRhythmDays)
                            ?: return@mapNotNull null
                        Triple(c, days, phoneOf(c.id))
                    }.sortedByDescending { it.second }.take(15).forEach { (c, days, phone) ->
                        val name = "${c.firstName} ${c.lastName}".trim()
                        NotificationHelper.showNotification(
                            context = context,
                            notificationId = ("stale_" + c.id).hashCode(),
                            title = strings.getString(R.string.notif_reach_out_title),
                            content = strings.getString(R.string.notif_reach_out_body, name, days),
                            targetCalendarItemId = null,
                            phone = phone,
                            channelId = NotificationHelper.CHANNEL_REACH_OUT,
                            kind = NotificationHelper.Kind.STALE_CONTACT,
                            contactId = c.id
                        )
                    }
                }

                // ── Дни рождения сегодня (независимо от напоминаний событий) ──
                if (remindBday) {
                    val today = java.time.LocalDate.now()
                    val items = db.calendarDao().getAllCalendarItems()
                    val links = db.calendarDao().getCalendarItemLinks()
                    items.filter { it.type == "BIRTHDAY" }.forEach { item ->
                        val d = parseFlexibleDate(item.startDate) ?: return@forEach
                        // withYear: 29 февраля в невисокосный год — это 28-е (иначе такой день рождения
                        // три года из четырёх не напоминал о себе).
                        if (d.withYear(today.year) != today) return@forEach
                        val contactId = links.firstOrNull {
                            it.calendarItemId == item.id && it.targetType == "CONTACT"
                        }?.targetId
                        val c = contactId?.let { id -> contacts.firstOrNull { it.id == id } }
                        val name = c?.let { "${it.firstName} ${it.lastName}".trim() }
                            ?: item.title
                        NotificationHelper.showNotification(
                            context = context,
                            notificationId = ("bday_" + item.id).hashCode(),
                            title = strings.getString(R.string.notif_birthday_today_title),
                            content = name,
                            targetCalendarItemId = item.id,
                            phone = contactId?.let { phoneOf(it) },
                            channelId = NotificationHelper.CHANNEL_BIRTHDAY,
                            kind = NotificationHelper.Kind.BIRTHDAY_TODAY
                        )
                    }
                }

                // ── Сводка «без следующего шага» (одно уведомление) ──
                if (remindNoStep) {
                    // Не только ACTIVE: после слияния статусов (v9) близкие/слабые —
                    // тоже «живые» контакты; исключаем только архив
                    val count = contacts.count {
                        it.contactStatus != "ARCHIVED" && it.nextStep.isNullOrBlank()
                    }
                    if (count > 0) {
                        NotificationHelper.showNotification(
                            context = context,
                            notificationId = "no_next_step_summary".hashCode(),
                            title = strings.getString(R.string.notif_no_next_step_title),
                            content = strings.getString(R.string.notif_no_next_step_body, count),
                            targetCalendarItemId = null,
                            phone = null,
                            channelId = NotificationHelper.CHANNEL_REACH_OUT,
                            kind = NotificationHelper.Kind.NO_NEXT_STEP_SUMMARY
                        )
                    }
                }

                NotificationScheduler.scheduleStaleCheck(context) // следующий день
            } finally {
                pending.finish()
            }
        }
    }
}
