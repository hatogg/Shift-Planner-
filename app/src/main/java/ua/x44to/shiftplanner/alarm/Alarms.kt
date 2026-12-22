package ua.x44to.shiftplanner.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.UserManager
import androidx.core.content.ContextCompat
import ua.x44to.shiftplanner.MainActivity
import ua.x44to.shiftplanner.data.L
import ua.x44to.shiftplanner.data.Store
import ua.x44to.shiftplanner.data.nextAlarm
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Будильник за графіком. У системі стоїть лише найближчий: щойно він задзвонив, змінився графік чи час на телефоні,
 * ставимо наступний. Окреме місце — для «ще 10 хвилин» і перевірки, щоб вони не витісняли будильник зміни.
 */
object Alarms {
    const val SHIFT = 1
    const val EXTRA = 2
    const val SNOOZE_MIN = 10L

    const val ACTION_RING = "ua.x44to.shiftplanner.RING"
    const val SLOT = "slot"
    const val TITLE = "title"
    const val TEXT = "text"
    const val AUTO = "auto"  // скільки разів уже відклався сам, бо ніхто не відповів

    /** Копія найближчих будильників у сховищі, доступному до першого розблокування: після нічного перезавантаження. */
    private fun prefs(c: Context): SharedPreferences =
        c.createDeviceProtectedStorageContext().getSharedPreferences("alarms", Context.MODE_PRIVATE)

    fun unlocked(c: Context): Boolean = c.getSystemService(UserManager::class.java).isUserUnlocked

    /** Перерахувати будильник зміни за поточним графіком. [after] — не раніше цього часу. */
    @Synchronized
    fun reschedule(context: Context, after: LocalDateTime = LocalDateTime.now()) {
        val c = context.applicationContext
        if (!unlocked(c)) return
        Store.init(c)
        val n = Store.data.value.nextAlarm(after)
        if (n == null) {
            clear(c, SHIFT)
            return
        }
        val at = n.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        put(c, SHIFT, at, n.type.name, L.shiftAt(n.type.start), 0)
    }

    fun snooze(context: Context, title: String, text: String, auto: Int) =
        put(context.applicationContext, EXTRA, System.currentTimeMillis() + SNOOZE_MIN * 60_000, title, text, auto)

    fun test(context: Context, delayMs: Long = 10_000) =
        put(context.applicationContext, EXTRA, System.currentTimeMillis() + delayMs, L.alarmTest, L.alarmTestText, 0)

    /** Після перезавантаження системні будильники зникають: повертаємо їх із копії. */
    @Synchronized
    fun restore(context: Context) {
        val c = context.applicationContext
        val p = prefs(c)
        for (slot in listOf(SHIFT, EXTRA)) {
            val at = p.getLong("at$slot", 0)
            if (at == 0L) continue
            // пропущений, поки телефон вмикався, дзвонить одразу; давніший за пів години — уже ні до чого
            if (at < System.currentTimeMillis() - 30 * 60_000) clear(c, slot)
            else put(c, slot, maxOf(at, System.currentTimeMillis() + 3_000), p.getString("title$slot", "")!!,
                p.getString("text$slot", "")!!, p.getInt("auto$slot", 0))
        }
    }

    /** Коли справді задзвонить будильник зміни (те, що передано системі). */
    fun scheduled(c: Context): LocalDateTime? = prefs(c).getLong("at$SHIFT", 0).takeIf { it > 0 }
        ?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }

    private fun pending(c: Context, slot: Int, title: String, text: String, auto: Int): PendingIntent =
        PendingIntent.getBroadcast(
            c, slot,
            Intent(c, AlarmReceiver::class.java).setAction(ACTION_RING)
                .putExtra(SLOT, slot).putExtra(TITLE, title).putExtra(TEXT, text).putExtra(AUTO, auto),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun put(c: Context, slot: Int, at: Long, title: String, text: String, auto: Int) {
        prefs(c).edit().putLong("at$slot", at).putString("title$slot", title).putString("text$slot", text)
            .putInt("auto$slot", auto).commit()
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = pending(c, slot, title, text, auto)
        val show = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try {
            // setAlarmClock: точний, будить із глибокого сну, видно значком у рядку стану
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
        } catch (_: SecurityException) {  // дозвіл на точні будильники забрано (Android 12): хоч приблизно, ніж ніяк
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun clear(c: Context, slot: Int) {
        prefs(c).edit().remove("at$slot").commit()
        c.getSystemService(AlarmManager::class.java).cancel(pending(c, slot, "", "", 0))
    }
}

/** Час дзвонити — або телефон увімкнувся, змінився час чи часовий пояс, оновився застосунок. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Alarms.ACTION_RING -> {
                ContextCompat.startForegroundService(
                    context, Intent(context, AlarmService::class.java).setAction(AlarmService.RING).putExtras(intent),
                )
                Alarms.clear(context, intent.getIntExtra(Alarms.SLOT, Alarms.SHIFT))
                Alarms.reschedule(context)
            }
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> Alarms.restore(context)
            Intent.ACTION_BOOT_COMPLETED -> {
                Alarms.restore(context)
                // будильник, пропущений під час увімкнення, restore щойно поставив на «зараз»: не перезаписуємо його
                val soon = Alarms.scheduled(context)?.isBefore(LocalDateTime.now().plusSeconds(10)) == true
                if (!soon) Alarms.reschedule(context)
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                Alarms.reschedule(context)
        }
    }
}
