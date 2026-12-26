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
    val noCalendar: Boolean = false
)

/** 把每日学习计划写入系统日历（CalendarContract）。需要 READ_CALENDAR / WRITE_CALENDAR 运行时权限。 */
object CalendarSyncService {
    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    suspend fun addDailyPlans(context: Context, goalTitle: String, plans: List<DailyPlan>): CalendarSyncResult = withContext(Dispatchers.IO) {
        if (plans.isEmpty()) return@withContext CalendarSyncResult(false, 0, t(R.string.calendarsync_no_daily_plans_to_add_to_the_calendar))
        if (!hasPermission(context)) return@withContext CalendarSyncResult(false, 0, t(R.string.calendarsync_calendar_permission_not_granted))
        val calendarId = findWritableCalendarId(context)
            ?: return@withContext CalendarSyncResult(false, 0, t(R.string.calendarsync_no_system_calendar_available), noCalendar = true)
        val resolver = context.contentResolver
        val timeZone = TimeZone.getDefault().id
        var inserted = 0
        var firstError = ""
        for (plan in plans) {
            val start = plan.startMillis
            if (start <= 0L) continue
            val end = if (plan.endMillis > start) plan.endMillis else start + 60 * 60 * 1000L
            try {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, plan.title.ifBlank { goalTitle })
                    put(CalendarContract.Events.DESCRIPTION, plan.content)
                    put(CalendarContract.Events.DTSTART, start)
                    put(CalendarContract.Events.DTEND, end)
                    put(CalendarContract.Events.EVENT_TIMEZONE, timeZone)
                    put(CalendarContract.Events.HAS_ALARM, 1)
                }
                val uri = resolver.insert(CalendarContract.Events.CONTENT_URI, values)
                if (uri == null) {
                    if (firstError.isEmpty()) firstError = t(R.string.calendarsync_failed_to_add_to_system_calendar)
                    continue
                }
                val eventId = try {
                    ContentUris.parseId(uri)
                } catch (e: Exception) {
                    -1L
                }
                if (eventId > 0) {
                    try {
                        val reminder = ContentValues().apply {
                            put(CalendarContract.Reminders.EVENT_ID, eventId)
                            put(CalendarContract.Reminders.MINUTES, 10)
                            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                        }
                        resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder)
                    } catch (e: Exception) {
                    }
                }
                inserted++
            } catch (e: Exception) {
                if (firstError.isEmpty()) firstError = e.message ?: t(R.string.calendarsync_failed_to_add_to_system_calendar)
            }
        }
        if (inserted > 0) {
            CalendarSyncResult(true, inserted, t(R.string.calendarsync_added_to_system_calendar_0_events, inserted.toString()))
        } else {
            CalendarSyncResult(false, 0, firstError.ifEmpty { t(R.string.calendarsync_failed_to_add_to_system_calendar_please) })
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
        }
        return null
    }
}
