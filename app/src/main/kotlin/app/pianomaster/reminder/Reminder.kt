package app.pianomaster.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import app.pianomaster.MainActivity
import app.pianomaster.PianoApp
import app.pianomaster.R
import app.pianomaster.data.minutesOn
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import app.pianomaster.score.t

/** 每日练习提醒。只用系统的不精确闹钟，不常驻后台；当天已经练够就不打扰。 */
object Reminder {
    private const val CHANNEL = "daily"

    private fun intent(c: Context) = PendingIntent.getBroadcast(c, 1, Intent(c, ReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** @param minuteOfDay 从零点起的分钟数，null 取消提醒 */
    fun schedule(c: Context, minuteOfDay: Int?) {
        val alarms = c.getSystemService(AlarmManager::class.java)
        alarms.cancel(intent(c))
        if (minuteOfDay == null) return
        val now = LocalDateTime.now()
        var at = LocalDate.now().atTime(minuteOfDay / 60, minuteOfDay % 60)
        if (!at.isAfter(now)) at = at.plusDays(1)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent(c))
    }

    fun allowed(c: Context) = Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(c: Context) {
        val app = (c.applicationContext as PianoApp).container
        val s = app.settings.value
        val p = app.progress.value
        if (s.reminderAt == null || !allowed(c) || p.minutesOn(LocalDate.now()) >= s.dailyGoalMinutes) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, t("练习提醒"), NotificationManager.IMPORTANCE_DEFAULT))
        val streak = p.streak()
        val next = p.plan?.items?.firstOrNull { it.key !in p.plan.done }?.title
        nm.notify(1, NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (streak > 0) t("已经连续练了 {0} 天，今天也弹一会儿？", streak) else t("今天弹几分钟琴？"))
            .setContentText(if (next != null) t("接下来：{0}", t(next)) else t("五分钟也算数"))
            .setContentIntent(PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build())
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        if (intent.action == null) Reminder.show(c)
        // 每次触发、开机、改时间之后都重新排下一次
        Reminder.schedule(c, (c.applicationContext as PianoApp).container.settings.value.reminderAt)
    }
}
