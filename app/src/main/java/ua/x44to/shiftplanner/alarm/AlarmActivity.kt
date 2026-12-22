package ua.x44to.shiftplanner.alarm

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import ua.x44to.shiftplanner.data.L
import ua.x44to.shiftplanner.ui.ShiftTheme
import java.time.LocalTime

/** Вікно будильника поверх екрана блокування. Кнопка гучності відкладає: можна не дивлячись. */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            ShiftTheme {
                val r by AlarmService.ringing.collectAsStateWithLifecycle()
                LaunchedEffect(r == null) { if (r == null) finish() }
                r?.let { AlarmScreen(it, onSnooze = { send(AlarmService.SNOOZE) }, onStop = { send(AlarmService.STOP) }) }
            }
        }
    }

    private fun send(action: String) {
        startService(Intent(this, AlarmService::class.java).setAction(action))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0 && AlarmService.ringing.value != null) send(AlarmService.SNOOZE)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
private fun AlarmScreen(r: AlarmService.Ringing, onSnooze: () -> Unit, onStop: () -> Unit) {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalTime.now()
            delay(1000)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text("%02d:%02d".format(now.hour, now.minute), fontSize = 88.sp, fontWeight = FontWeight.Light)
            Spacer(Modifier.height(8.dp))
            Text(r.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                r.text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(72.dp))
            FilledTonalButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().height(72.dp)) {
                Text(L.snooze, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth().height(72.dp)) {
                Text(L.stopAlarm, style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}
