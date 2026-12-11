package app.persianlivedub

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {

    private lateinit var settings: Settings

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val data = r.data
            if (r.resultCode == Activity.RESULT_OK && data != null) {
                val i = Intent(this, DubService::class.java)
                    .putExtra("code", r.resultCode)
                    .putExtra("data", data)
                startForegroundService(i)
            } else {
                DubState.status.value = "اجازه ضبط صدا داده نشد"
            }
        }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                launchProjection()
            } else {
                DubState.status.value = "اجازه میکروفون (ضبط صدا) لازم است"
            }
        }

    private fun launchProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun startDub() {
        if (settings.apiKey.isBlank()) {
            DubState.status.value = "ابتدا کلید API جمنای را وارد کنید"
            return
        }
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            need += Manifest.permission.POST_NOTIFICATIONS
        }
        if (need.isEmpty()) launchProjection() else permLauncher.launch(need.toTypedArray())
    }

    private fun stopDub() {
        startService(Intent(this, DubService::class.java).setAction(DubService.ACTION_STOP))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        DubState.volume = settings.dubVolume
        setContent { App(settings, ::startDub, ::stopDub) }
    }
}

@Composable
fun App(s: Settings, onStart: () -> Unit, onStop: () -> Unit) {
    val running by DubState.running.collectAsState()
    val status by DubState.status.collectAsState()
    val subtitle by DubState.subtitle.collectAsState()

    var key by remember { mutableStateOf(s.apiKey) }
    var model by remember { mutableStateOf(s.model) }
    var voice by remember { mutableStateOf(s.voice) }
    var vol by remember { mutableStateOf(s.dubVolume) }
    var duck by remember { mutableStateOf(s.duck) }
    var subs by remember { mutableStateOf(s.subtitles) }
    val ltr = TextStyle(textDirection = TextDirection.Ltr)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("دوبله زنده فارسی", style = MaterialTheme.typography.headlineMedium)
                    Text(status, color = MaterialTheme.colorScheme.primary)

                    Button(
                        onClick = { if (running) onStop() else onStart() },
                        modifier = Modifier.fillMaxWidth().height(64.dp)
                    ) { Text(if (running) "توقف دوبله" else "شروع دوبله") }

                    if (subs && subtitle.isNotBlank()) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                subtitle,
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }

                    OutlinedTextField(
                        value = key,
                        onValueChange = { key = it; s.apiKey = it },
                        label = { Text("کلید API جمنای") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = ltr,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it; s.model = it },
                        label = { Text("نام مدل Live") },
                        singleLine = true,
                        textStyle = ltr,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("صدای گوینده (از شروع بعدی اعمال می‌شود)")
                    listOf("Kore", "Puck", "Charon", "Aoede", "Fenrir", "Zephyr").chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { v ->
                                FilterChip(
                                    selected = voice == v,
                                    onClick = { voice = v; s.voice = v },
                                    label = { Text(v) }
                                )
                            }
                        }
                    }

                    Text("بلندی صدای دوبله: ${(vol * 100).toInt()}٪")
                    Slider(
                        value = vol,
                        onValueChange = { vol = it; s.dubVolume = it; DubState.volume = it }
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = duck, onCheckedChange = { duck = it; s.duck = it })
                        Spacer(Modifier.width(10.dp))
                        Text("کم‌کردن صدای اصلی هنگام دوبله (فقط برخی برنامه‌ها؛ از شروع بعدی)")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = subs, onCheckedChange = { subs = it; s.subtitles = it })
                        Spacer(Modifier.width(10.dp))
                        Text("نمایش زیرنویس فارسی در همین صفحه")
                    }

                    Text(
                        "برای شنیدن بهتر دوبله، صدای اصلی را در خود برنامه (مثلاً یوتیوب) کم کنید. " +
                            "بعضی برنامه‌ها اجازه ضبط صدایشان را نمی‌دهند.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
