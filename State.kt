package app.persianlivedub

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

object DubState {
    val running = MutableStateFlow(false)
    val status = MutableStateFlow("آماده")
    val subtitle = MutableStateFlow("")
    @Volatile var volume: Float = 1f
}

class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = p.getString("key", "") ?: ""
        set(v) { p.edit().putString("key", v.trim()).apply() }

    var model: String
        get() = p.getString("model", "gemini-3.1-flash-live-preview") ?: "gemini-3.1-flash-live-preview"
        set(v) { p.edit().putString("model", v.trim()).apply() }

    var voice: String
        get() = p.getString("voice", "Kore") ?: "Kore"
        set(v) { p.edit().putString("voice", v).apply() }

    var dubVolume: Float
        get() = p.getFloat("vol", 1f)
        set(v) { p.edit().putFloat("vol", v).apply() }

    var duck: Boolean
        get() = p.getBoolean("duck", false)
        set(v) { p.edit().putBoolean("duck", v).apply() }

    var subtitles: Boolean
        get() = p.getBoolean("subs", true)
        set(v) { p.edit().putBoolean("subs", v).apply() }
}
