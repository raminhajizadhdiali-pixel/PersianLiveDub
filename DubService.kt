package app.persianlivedub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.IntentCompat
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.abs

class DubService : Service() {

    companion object {
        const val ACTION_STOP = "app.persianlivedub.STOP"
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var gemini: GeminiLive? = null
    private var captureThread: Thread? = null
    private var playThread: Thread? = null
    private var focus: AudioFocusRequest? = null
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val sub = StringBuilder()
    private var clearNext = false
    private var failures = 0

    @Volatile private var active = false
    private var down = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        if (active) return START_NOT_STICKY

        goForeground()
        val settings = Settings(this)
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, "data", Intent::class.java) }
        if (data == null) {
            shutdown("اجازه ضبط صدا دریافت نشد")
            return START_NOT_STICKY
        }

        try {
            active = true
            DubState.volume = settings.dubVolume
            DubState.subtitle.value = ""
            DubState.running.value = true
            DubState.status.value = "در حال اتصال به Gemini…"

            val mpm = getSystemService(MediaProjectionManager::class.java)
            val p = mpm.getMediaProjection(code, data)
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { main.post { shutdown() } }
            }, main)
            projection = p

            startPlayer(settings)
            startGemini(settings)
            startCapture(p)
        } catch (e: Exception) {
            shutdown("خطا در شروع: ${e.message}")
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("dub", "دوبله زنده", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, DubService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "dub")
            .setContentTitle("دوبله زنده فعال است")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(null as Icon?, "توقف", stopPi).build())
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun startPlayer(s: Settings) {
        // USAGE_ASSISTANT is not capturable, so our own dubbed voice never feeds back into the capture
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val min = AudioTrack.getMinBufferSize(
            24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val t = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(24000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(min, 48000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        track = t

        if (s.duck) {
            val am = getSystemService(AudioManager::class.java)
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { }
                .build()
            am.requestAudioFocus(r)
            focus = r
        }

        playThread = Thread {
            try {
                while (active) {
                    val b = queue.take()
                    t.setVolume(DubState.volume)
                    t.write(b, 0, b.size)
                }
            } catch (e: Exception) {
            }
        }.also { it.start() }
    }

    private fun startGemini(s: Settings) {
        val g = GeminiLive(
            apiKey = s.apiKey,
            model = s.model,
            voice = s.voice,
            onAudio = { queue.offer(it) },
            onText = { t -> main.post { showSub(t) } },
            onTurn = { main.post { clearNext = true } },
            onReady = {
                main.post {
                    failures = 0
                    DubState.status.value = "متصل — صدای برنامه‌ها ترجمه می‌شود"
                }
            },
            onDisconnect = { reason -> main.post { reconnect(reason) } }
        )
        gemini = g
        g.connect()
    }

    private fun reconnect(reason: String) {
        if (!active) return
        failures++
        if (failures > 3) {
            shutdown("اتصال برقرار نشد ($reason). کلید API و نام مدل را بررسی کنید")
            return
        }
        DubState.status.value = "اتصال قطع شد ($reason)؛ تلاش دوباره…"
        main.postDelayed({ if (active) gemini?.connect() }, 1500)
    }

    private fun showSub(t: String) {
        if (clearNext) {
            sub.setLength(0)
            clearNext = false
        }
        sub.append(t)
        if (sub.length > 220) sub.delete(0, sub.length - 220)
        DubState.subtitle.value = sub.toString()
    }

    private fun startCapture(p: MediaProjection) {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(16000)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val min = AudioRecord.getMinBufferSize(
            16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val r = AudioRecord.Builder()
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, 32000))
            .setAudioPlaybackCaptureConfig(cfg)
            .build()
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            throw IllegalStateException("AudioRecord آماده نشد")
        }
        r.startRecording()
        record = r

        captureThread = Thread {
            val buf = ByteArray(3200) // 100 ms
            var lastLoud = 0L
            while (active) {
                val n = r.read(buf, 0, buf.size)
                if (n < 0) break
                if (n == 0) continue
                var peak = 0
                var i = 0
                while (i + 1 < n) {
                    val v = (buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)
                    val a = abs(v)
                    if (a > peak) peak = a
                    i += 2
                }
                val now = SystemClock.elapsedRealtime()
                if (peak > 300) lastLoud = now
                // send audio only while there is sound (+1.5 s tail) to save quota
                if (now - lastLoud < 1500) gemini?.sendAudio(buf.copyOf(n))
            }
        }.also { it.start() }
    }

    private fun shutdown(status: String = "متوقف شد") {
        if (down) return
        down = true
        active = false
        DubState.running.value = false
        DubState.status.value = status
        main.removeCallbacksAndMessages(null)
        gemini?.close()
        gemini = null
        captureThread?.interrupt()
        playThread?.interrupt()
        try { record?.stop() } catch (e: Exception) { }
        try { record?.release() } catch (e: Exception) { }
        record = null
        try { track?.stop() } catch (e: Exception) { }
        try { track?.release() } catch (e: Exception) { }
        track = null
        queue.clear()
        focus?.let {
            try { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } catch (e: Exception) { }
        }
        focus = null
        try { projection?.stop() } catch (e: Exception) { }
        projection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }
}
