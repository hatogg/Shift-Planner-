package ua.x44to.shiftplanner

import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ua.x44to.shiftplanner.alarm.AlarmService
import ua.x44to.shiftplanner.alarm.Alarms
import ua.x44to.shiftplanner.data.AppData
import ua.x44to.shiftplanner.data.DayEntry
import ua.x44to.shiftplanner.data.L
import ua.x44to.shiftplanner.data.Pattern
import ua.x44to.shiftplanner.data.ShiftType
import ua.x44to.shiftplanner.data.Store
import ua.x44to.shiftplanner.data.minutesBefore
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class AlarmTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private val am get() = ctx.getSystemService(AlarmManager::class.java)

    private val day = ShiftType("d", "Денна", "Д", 0xFFF59E0B, "08:00", "20:00", alarmMin = 90)
    private val night = ShiftType("n", "Нічна", "Н", 0xFF5E35B1, "20:00", "08:00", alarmMin = 120)
    private val late = ShiftType("l", "Пізня", "П", 0xFF00897B, "00:30", "08:00", alarmMin = 90)

    @Before
    fun setUp() {
        L.override = "uk"
        Store.init(ctx)
    }

    @After
    fun tearDown() {
        ctx.stopService(Intent(ctx, AlarmService::class.java))
        shell("locksettings clear --old 1111")
        Alarms.clear(ctx, Alarms.EXTRA)
        Store.update { AppData() }
        L.override = null
    }

    private fun next(): LocalDateTime? = am.nextAlarmClock?.let {
        LocalDateTime.ofInstant(Instant.ofEpochMilli(it.triggerTime), ZoneId.systemDefault())
    }

    private fun waitFor(ms: Long, what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            assertTrue("timeout: $what", System.currentTimeMillis() < end)
            Thread.sleep(200)
        }
    }

    private fun shell(cmd: String): String = inst.uiAutomation.executeShellCommand(cmd).use { pfd ->
        java.io.FileInputStream(pfd.fileDescriptor).use { String(it.readBytes()) }
    }

    private fun shot(name: String) {
        val bmp = inst.uiAutomation.takeScreenshot() ?: return
        val dir = File(ctx.filesDir, "screens").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun nextAlarmFollowsTheSchedule() {
        val d = LocalDate.of(2026, 12, 22)
        val data = AppData(
            types = listOf(day, night, late),
            days = mapOf(
                "$d" to DayEntry("d"), "${d.plusDays(1)}" to DayEntry("n"),
                "${d.plusDays(4)}" to DayEntry("d", noAlarm = true), "${d.plusDays(6)}" to DayEntry("l"),
            ),
        )
        assertEquals(d.atTime(6, 30), data.nextAlarm(d.atTime(6, 0))!!.at)
        assertEquals(d.plusDays(1).atTime(18, 0), data.nextAlarm(d.atTime(6, 30))!!.at)  // щойно задзвонив — наступний
        // вихідні мовчать, день без будильника мовчить, пізня зміна о 00:30 будить напередодні о 23:00
        assertEquals(d.plusDays(5).atTime(23, 0), data.nextAlarm(d.plusDays(1).atTime(19, 0))!!.at)
        assertNull(data.nextAlarm(d.plusDays(5).atTime(23, 0)))
        assertEquals(90, minutesBefore(LocalTime.of(0, 30), LocalTime.of(23, 0)))
        assertEquals(0, minutesBefore(LocalTime.of(8, 0), LocalTime.of(8, 0)))
    }

    @Test
    fun systemAlarmMovesWithTheSchedule() {
        val from = LocalDate.now().plusDays(1)
        val p = Pattern("p", "2/2", listOf("d", "n", null, null))
        Store.update { AppData(types = listOf(day, night), patterns = listOf(p)) }
        assertNull(next())
        Store.applyPattern(p, from, 30, true)
        assertEquals(from.atTime(6, 30), next())
        Store.setDay(from, DayEntry("d", noAlarm = true))
        assertEquals(from.plusDays(1).atTime(18, 0), next())
        Store.setDay(from.plusDays(1), DayEntry())
        assertEquals(from.plusDays(4).atTime(6, 30), next())
        Store.upsertType(day.copy(alarmMin = 30))
        assertEquals(from.plusDays(4).atTime(7, 30), next())
        assertEquals(next(), Alarms.scheduled(ctx))
        Store.update { it.copy(types = it.types.map { t -> t.copy(alarmMin = null) }) }
        assertNull(next())
    }

    private fun alarmSounds(): Boolean = ctx.getSystemService(AudioManager::class.java).activePlaybackConfigurations
        .any { c: AudioPlaybackConfiguration -> c.audioAttributes.usage == android.media.AudioAttributes.USAGE_ALARM }

    @Test
    fun ringsOnTheLockedScreen() {
        val now = LocalDateTime.now()
        // справжня зміна: дзвінок на найближчу хвилину
        val start = now.plusMinutes(if (now.second > 40) 3 else 2)
        val t = day.copy(start = "%02d:%02d".format(start.hour, start.minute), alarmMin = 1)
        val date = start.toLocalDate()
        Store.update {
            AppData(types = listOf(t), days = mapOf("$date" to DayEntry("d"), "${date.plusDays(1)}" to DayEntry("d")))
        }
        assertNotNull(next())
        shell("locksettings set-pin 1111")  // справжній екран блокування, як на телефоні
        shell("input keyevent KEYCODE_SLEEP")
        waitFor(150_000, "ringing") { AlarmService.ringing.value != null }
        assertTrue("too early", !LocalDateTime.now().isBefore(start.minusMinutes(1).withSecond(0).withNano(0)))
        waitFor(20_000, "window on the locked screen") { shell("dumpsys activity activities").lines()
            .any { "ResumedActivity" in it && "AlarmActivity" in it } }
        waitFor(10_000, "sound") { alarmSounds() }
        Thread.sleep(1500)
        assertTrue("locked", ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        shot("ring")
        // наступний день уже стоїть
        assertEquals(date.plusDays(1).atTime(start.toLocalTime().withSecond(0).withNano(0)).minusMinutes(1), next())
        // гучність відкладає на 10 хвилин
        shell("input keyevent KEYCODE_VOLUME_DOWN")
        waitFor(10_000, "snoozed") { AlarmService.ringing.value == null }
        waitFor(5_000, "silent") { !alarmSounds() }
        val s = next()!!
        assertTrue("snooze at $s", s.isAfter(LocalDateTime.now().plusMinutes(9)) && s.isBefore(LocalDateTime.now().plusMinutes(11)))
        // перевірка за кілька секунд і «Вимкнути» зі сповіщення
        Alarms.test(ctx, 3_000)
        waitFor(30_000, "test ring") { AlarmService.ringing.value != null }
        ctx.startService(Intent(ctx, AlarmService::class.java).setAction(AlarmService.STOP))
        waitFor(10_000, "stopped") { AlarmService.ringing.value == null }
        assertEquals(date.plusDays(1), next()!!.toLocalDate())
    }

    @Test
    fun screens() {
        val from = LocalDate.now().plusDays(1)
        val p = Pattern("p", "День-ніч-два вихідні", listOf("d", "n", null, null))
        Store.update { AppData(types = listOf(day, night), patterns = listOf(p)) }
        Store.applyPattern(p, from, 30, true)
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(3000)
            val w = ctx.resources.displayMetrics.widthPixels
            val h = ctx.resources.displayMetrics.heightPixels
            shell("input tap ${w * 5 / 6} ${h - 90}")
            Thread.sleep(2500)
            shot("shifts")
        }
    }
}
