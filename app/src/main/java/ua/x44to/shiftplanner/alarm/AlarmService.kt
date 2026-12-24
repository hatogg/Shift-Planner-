package ua.x44to.shiftplanner.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ua.x44to.shiftplanner.R
import ua.x44to.shiftplanner.data.L

/** Дзвонить: звук будильника по колу, вібрація і вікно на весь екран. Без відповіді 5 хвилин — відкладає сам. */
class AlarmService : Service() {
    data class Ringing(val title: String, val text: String, val auto: Int)

    companion object {
        const val RING = "ring"
        const val STOP = "stop"
        const val SNOOZE = "snooze"
        private const val CHANNEL = "alarm"
        private const val CHANNEL_MISSED = "missed"
        private const val ID = 1
        private const val ID_MISSED = 2
        private const val SILENT_MS = 5 * 60_000L
        private const val MAX_AUTO = 3

        private val _ringing = MutableStateFlow<Ringing?>(null)
        val ringing: StateFlow<Ringing?> = _ringing
    }

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RING -> ring(
                Ringing(
                    intent.getStringExtra(Alarms.TITLE).orEmpty(), intent.getStringExtra(Alarms.TEXT).orEmpty(),
                    intent.getIntExtra(Alarms.AUTO, 0),
                ),
            )
            SNOOZE -> {
                _ringing.value?.let { Alarms.snooze(this, it.title, it.text, 0) }
                stopSelf()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ring(r: Ringing) {
        silence()
        _ringing.value = r
        val nm = getSystemService(NotificationManager::class.java)
        // канал без власного звуку: дзвонить сервіс, каналом звуку будильника
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, L.alarm, NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
        )
        nm.cancel(ID_MISSED)
        ServiceCompat.startForeground(
            this, ID, notification(r), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shiftplanner:alarm").apply { acquire(SILENT_MS + 30_000) }
        play()
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java)?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 700, 700), 0),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
        )
        handler.postDelayed({
            if (r.auto < MAX_AUTO) Alarms.snooze(this, r.title, r.text, r.auto + 1) else missed(r)
            stopSelf()
        }, SILENT_MS)
    }

    private fun play() {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        for (kind in listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE)) {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(this, kind) ?: RingtoneManager.getDefaultUri(kind) ?: continue
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(attrs)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                mp.prepare()
                mp.start()
                player = mp
                return
            } catch (_: Exception) {  // мелодію видалено або до розблокування вона недоступна
                mp.release()
            }
        }
        val t = try {
            ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME)
        } catch (_: RuntimeException) {
            return  // лишаються вібрація й вікно
        }
        tone = t
        handler.post(object : Runnable {
            override fun run() {
                if (tone !== t) return
                t.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 900)
                handler.postDelayed(this, 1500)
            }
        })
    }

    private fun action(name: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, AlarmService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notification(r: Ringing): Notification {
        val full = PendingIntent.getActivity(
            this, 0, Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(r.title).setContentText(r.text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(full).setFullScreenIntent(full, true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, L.snooze, action(SNOOZE, 2))
            .addAction(0, L.stopAlarm, action(STOP, 1))
            .build()
    }

    private fun missed(r: Ringing) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_MISSED, L.alarmMissed, NotificationManager.IMPORTANCE_DEFAULT),
        )
        nm.notify(
            ID_MISSED,
            NotificationCompat.Builder(this, CHANNEL_MISSED).setSmallIcon(R.drawable.ic_alarm)
                .setContentTitle(L.alarmMissed).setContentText("${r.title}. ${r.text}").setAutoCancel(true).build(),
        )
    }

    private fun silence() {
        handler.removeCallbacksAndMessages(null)
        player?.run { runCatching { stop() }; release() }
        player = null
        tone?.release()
        tone = null
        getSystemService(Vibrator::class.java)?.cancel()
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    override fun onDestroy() {
        silence()
        _ringing.value = null
        super.onDestroy()
    }
}
