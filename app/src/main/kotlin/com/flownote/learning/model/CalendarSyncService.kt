package com.flownote.learning.model

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.flownote.learning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.TimeZone

data class CalendarSyncResult(
    val ok: Boolean,
    val inserted: Int,
    val message: String = "",
    val noCalendar: Boolean = false,
    val updated: Int = 0
)

/** 把每日学习计划写入系统日历（CalendarContract）。需要 READ_CALENDAR / WRITE_CALENDAR 运行时权限。 */
object CalendarSyncService {
    /** 计划事件与系统日历事件 id 的映射键前缀（值为 "calendarId:eventId"）。 */
    private const val KEY_EVENT_PREFIX = "flownote_calendar_event_"

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * 把每日计划写入系统日历：已写入过的事件按记录的 event id 更新（时间/标题/说明变化时原地更新），
     * 不再重复插入；用户已在日历中删除的事件自动回落为新增。
     */
    suspend fun addDailyPlans(
        context: Context,
        goalTitle: String,
        plans: List<DailyPlan>,
        ownerKey: String = ""
    ): CalendarSyncResult = withContext(Dispatchers.IO) {
        if (plans.isEmpty()) return@withContext CalendarSyncResult(false, 0, t(R.string.calendarsync_no_daily_plans_to_add_to_the_calendar))
        if (!hasPermission(context)) return@withContext CalendarSyncResult(false, 0, t(R.string.calendarsync_calendar_permission_not_granted))
        val calendarId = findWritableCalendarId(context)
            ?: return@withContext CalendarSyncResult(false, 0, t(R.string.calendarsync_no_system_calendar_available), noCalendar = true)
        val resolver = context.contentResolver
        val timeZone = TimeZone.getDefault().id
        var inserted = 0
        var updated = 0
        var firstError = ""
        for ((index, plan) in plans.withIndex()) {
            val start = plan.startMillis
            if (start <= 0L) continue
            val end = if (plan.endMillis > start) plan.endMillis else start + 60 * 60 * 1000L
            val eventKey = eventKey(ownerKey, plan, index)
            try {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.TITLE, plan.title.ifBlank { goalTitle })
                    put(CalendarContract.Events.DESCRIPTION, plan.content)
                    put(CalendarContract.Events.DTSTART, start)
                    put(CalendarContract.Events.DTEND, end)
                    put(CalendarContract.Events.EVENT_TIMEZONE, timeZone)
                    put(CalendarContract.Events.HAS_ALARM, 1)
                }
                var eventId = -1L
                val existing = loadEventRef(eventKey)
                if (existing != null) {
                    val rows = try {
                        resolver.update(
                            CalendarContract.Events.CONTENT_URI,
                            values,
                            CalendarContract.Events._ID + "=?",
                            arrayOf(existing.second.toString())
                        )
                    } catch (e: Exception) {
                        0
                    }
                    if (rows > 0) {
                        eventId = existing.second
                        updated++
                    }
                }
                if (eventId < 0) {
                    val insertValues = ContentValues(values)
                    insertValues.put(CalendarContract.Events.CALENDAR_ID, existing?.first ?: calendarId)
                    val uri = resolver.insert(CalendarContract.Events.CONTENT_URI, insertValues)
                    if (uri == null) {
                        if (firstError.isEmpty()) firstError = t(R.string.calendarsync_failed_to_add_to_system_calendar)
                        continue
                    }
                    val newId = try {
                        ContentUris.parseId(uri)
                    } catch (e: Exception) {
                        -1L
                    }
                    if (newId <= 0) {
                        if (firstError.isEmpty()) firstError = t(R.string.calendarsync_failed_to_add_to_system_calendar)
                        continue
                    }
                    eventId = newId
                    saveEventRef(eventKey, existing?.first ?: calendarId, newId)
                    inserted++
                }
                ensureReminder(resolver, eventId)
            } catch (e: Exception) {
                if (firstError.isEmpty()) firstError = e.message ?: t(R.string.calendarsync_failed_to_add_to_system_calendar)
            }
        }
        when {
            inserted > 0 && updated > 0 -> CalendarSyncResult(
                true, inserted,
                t(R.string.calendarsync_synced_system_calendar_0_events, (inserted + updated).toString()),
                updated = updated
            )
            updated > 0 && inserted == 0 -> CalendarSyncResult(
                true, inserted,
                t(R.string.calendarsync_updated_system_calendar_0_events, updated.toString()),
                updated = updated
            )
            inserted > 0 -> CalendarSyncResult(
                true, inserted,
                t(R.string.calendarsync_added_to_system_calendar_0_events, inserted.toString())
            )
            else -> CalendarSyncResult(false, 0, firstError.ifEmpty { t(R.string.calendarsync_failed_to_add_to_system_calendar_please) })
        }
    }

    /** 同一计划内每日事件的稳定标识：计划 id + 日期 + 序号（与系统日历事件 id 一一对应）。 */
    private fun eventKey(ownerKey: String, plan: DailyPlan, index: Int): String =
        (if (ownerKey.isNotEmpty()) ownerKey else plan.date) + "#" + plan.date + "#" + index

    private suspend fun loadEventRef(key: String): Pair<Long, Long>? {
        val raw = SettingsStore.getString(KEY_EVENT_PREFIX + key, "")
        if (raw.isEmpty()) return null
        val parts = raw.split(":")
        if (parts.size != 2) return null
        val calId = parts[0].toLongOrNull() ?: return null
        val eventId = parts[1].toLongOrNull() ?: return null
        return calId to eventId
    }

    private suspend fun saveEventRef(key: String, calendarId: Long, eventId: Long) {
        SettingsStore.putString(KEY_EVENT_PREFIX + key, calendarId.toString() + ":" + eventId.toString())
    }

    /** 事件已有提醒时不再重复插入，避免反复点击导致多次提醒。 */
    private fun ensureReminder(resolver: android.content.ContentResolver, eventId: Long) {
        val existing = try {
            var count = 0
            resolver.query(
                CalendarContract.Reminders.CONTENT_URI,
                arrayOf(CalendarContract.Reminders._ID),
                CalendarContract.Reminders.EVENT_ID + "=?",
                arrayOf(eventId.toString()),
                null
            )?.use { c -> count = c.count }
            count > 0
        } catch (e: Exception) {
            false
        }
        if (existing) return
        try {
            val reminder = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, 10)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder)
        } catch (e: Exception) {
            FlowLog.w("CalendarSyncService", "写入日历提醒失败", e)
        }
    }

    private fun findWritableCalendarId(context: Context): Long? {
        val resolver = context.contentResolver
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.VISIBLE,
            CalendarContract.Calendars.IS_PRIMARY
        )
        try {
            val cursor = resolver.query(CalendarContract.Calendars.CONTENT_URI, projection, null, null, null)
            if (cursor != null) {
                cursor.use { c ->
                    var fallback: Long? = null
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val access = if (c.isNull(1)) 0 else c.getInt(1)
                        val visible = if (c.isNull(2)) 1 else c.getInt(2)
                        val primary = if (c.isNull(3)) 0 else c.getInt(3)
                        if (access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR && visible != 0) {
                            if (primary != 0) return id
                            if (fallback == null) fallback = id
                        }
                    }
                    return fallback
                }
            }
        } catch (e: Exception) {
            FlowLog.w("CalendarSyncService", "swallowed exception", e)
        }

        return null
    }
}
