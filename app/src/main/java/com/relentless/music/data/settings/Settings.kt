package com.relentless.music.data.settings

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Prefs(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Lowest-bitrate audio, for mobile data. */
    val dataSaver: Boolean = false,
    /** Radio leaves out songs heard in the last few hours and spreads artists out (see [com.relentless.music.data.history.Radio]). */
    val freshRadio: Boolean = true,
    /** Your own often-played-together songs mixed into radios. */
    val ownInRadio: Boolean = true,
    /** Plays are remembered for Recently played, Stats and radio. */
    val keepHistory: Boolean = true,
    /** Losing the connection opens Downloads. */
    val offlineToDownloads: Boolean = false,
    /** Extra volume over 100%, 0 (off) to 100; see [com.relentless.music.playback.Boost]. */
    val boost: Int = 0,
    /** Rust engine crossmix: blend into the next song on its beat. */
    val rustCrossmix: Boolean = true,
    /** EQ gains in dB for 60/230/910/3600/14000 Hz, comma-separated. */
    val eqGains: String = "0,0,0,0,0",
    val bassBoostDb: Float = 0f,
    val fx8d: Boolean = false,
    val fxReverb: Boolean = false,
    val fxLoudness: Boolean = false,
    val activeModule: String = "",
)

class SettingsStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Prefs> = _state
    val current: Prefs get() = _state.value

    private fun read(): Prefs {
        // 1.4.0: offline, the app now shows the music as it was last online, so it stays where it is by default.
        if (!prefs.contains("offlineLastState")) prefs.edit { putBoolean("offlineToDownloads", false); putBoolean("offlineLastState", true) }
        // A boost past the safe zone doesn't outlive the app: it must be chosen again, with its warning.
        return readPrefs().let { it.copy(boost = it.boost.coerceIn(0, com.relentless.music.playback.Boost.SAFE)) }
    }

    private fun readPrefs() = Prefs(
        theme = runCatching { ThemeMode.valueOf(prefs.getString("theme", null)!!) }.getOrDefault(ThemeMode.SYSTEM),
        dataSaver = prefs.getBoolean("dataSaver", false),
        freshRadio = prefs.getBoolean("freshRadio", true),
        ownInRadio = prefs.getBoolean("ownInRadio", true),
        keepHistory = prefs.getBoolean("keepHistory", true),
        offlineToDownloads = prefs.getBoolean("offlineToDownloads", false),
        boost = prefs.getInt("boost", 0),
        rustCrossmix = prefs.getBoolean("rustCrossmix", true),
        eqGains = prefs.getString("eqGains", "0,0,0,0,0") ?: "0,0,0,0,0",
        bassBoostDb = prefs.getFloat("bassBoostDb", 0f),
        fx8d = prefs.getBoolean("fx8d", false),
        fxReverb = prefs.getBoolean("fxReverb", false),
        fxLoudness = prefs.getBoolean("fxLoudness", false),
        activeModule = prefs.getString("activeModule", "") ?: "",
    )

    fun update(change: (Prefs) -> Prefs) {
        val p = change(_state.value)
        prefs.edit {
            putString("theme", p.theme.name); putBoolean("dataSaver", p.dataSaver); putBoolean("freshRadio", p.freshRadio)
            putBoolean("ownInRadio", p.ownInRadio); putBoolean("keepHistory", p.keepHistory); putBoolean("offlineToDownloads", p.offlineToDownloads)
            putInt("boost", p.boost); putBoolean("rustCrossmix", p.rustCrossmix)
            putString("eqGains", p.eqGains); putFloat("bassBoostDb", p.bassBoostDb)
            putBoolean("fx8d", p.fx8d); putBoolean("fxReverb", p.fxReverb); putBoolean("fxLoudness", p.fxLoudness); putString("activeModule", p.activeModule)
        }
        val themeChanged = p.theme != _state.value.theme
        _state.value = p
        if (themeChanged) applyTheme()
    }

    /**
     * On Android 12+ the system is told too, so the launch screen and system bars follow the app's choice rather than
     * the phone's (it remembers it across launches). Older versions follow it inside the app only.
     */
    fun applyTheme() {
        if (Build.VERSION.SDK_INT < 31) return
        val mode = when (current.theme) {
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        }
        context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
    }
}
