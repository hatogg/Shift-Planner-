package ua.x44to.shiftplanner.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ua.x44to.shiftplanner.alarm.Alarms
import ua.x44to.shiftplanner.data.AppData
import ua.x44to.shiftplanner.data.L

/** Картка «Будильник»: коли задзвонить, що в телефоні може йому завадити, і перевірка. */
@Composable
fun AlarmCard(data: AppData) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var tested by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refresh++
        if (!ok) open(context, notificationSettings(context))
    }
    val on = data.types.any { it.alarmMin != null }
    val at = remember(data, refresh) { if (on) Alarms.scheduled(context) else null }
    val problems = remember(on, refresh) { if (on) problems(context) else emptyList() }

    ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when {
                    !on -> L.alarmOff
                    at == null -> L.alarmNone
                    else -> L.alarmNext(at)
                },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (on) L.alarmOnHint else L.alarmOffHint,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (p in problems) {
                Text(p.text, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = {
                    if (p.askNotifications) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else open(context, p.fix)
                }) { Text(L.fix) }
            }
            if (on) {
                Text(
                    L.alarmBrand, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
                FilledTonalButton(onClick = { Alarms.test(context); tested = true }) {
                    Text(if (tested) L.alarmTestSoon else L.alarmTestBtn)
                }
            }
        }
    }
}

private class Problem(val text: String, val fix: Intent, val askNotifications: Boolean = false)

private fun app(c: Context, action: String) = Intent(action, Uri.parse("package:${c.packageName}"))

private fun notificationSettings(c: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)

private fun problems(c: Context): List<Problem> = buildList {
    if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) {
        add(Problem(L.needNotifications, notificationSettings(c), askNotifications = Build.VERSION.SDK_INT >= 33))
    }
    if (Build.VERSION.SDK_INT >= 34 && !c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) {
        add(Problem(L.needFullScreen, app(c, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)))
    }
    if (!c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) {
        add(Problem(L.needBattery, app(c, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)))
    }
}

private fun open(c: Context, i: Intent) {
    try {
        c.startActivity(i)
    } catch (_: Exception) {  // у прошивці може не бути саме цього екрана
        c.startActivity(app(c, Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
    }
}
