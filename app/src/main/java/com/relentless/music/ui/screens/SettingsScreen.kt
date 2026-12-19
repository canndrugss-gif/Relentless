package com.relentless.music.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relentless.music.AppGraph
import com.relentless.music.R
import com.relentless.music.data.settings.Prefs
import com.relentless.music.data.settings.ThemeMode
import com.relentless.music.ui.Nav
import com.relentless.music.ui.Route
import com.relentless.music.ui.components.Artwork
import com.relentless.music.ui.components.Chip
import com.relentless.music.ui.components.SongMenu
import com.relentless.music.ui.components.TopBar
import com.relentless.music.ui.theme.Rl
import com.relentless.music.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Theme, playback, history, storage and the YouTube account (channel switching and a full sign-out). */
@Composable
fun SettingsScreen(nav: Nav) {
    val prefs by AppGraph.settings.state.collectAsState()
    val account by AppGraph.accounts.state.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableLongStateOf(-1L) }
    // The name can be missing after sign-in (the profile is fetched separately): ask once more.
    LaunchedEffect(account.signedIn, account.name.isBlank()) { if (account.signedIn && account.name.isBlank()) runCatching { refreshProfile() } }
    LaunchedEffect(Unit) { cacheBytes = withContext(Dispatchers.IO) { runCatching { AppGraph.playCache.cacheSpace }.getOrDefault(0L) } }
    fun set(change: (Prefs) -> Prefs) = AppGraph.settings.update(change)

    Column(Modifier.fillMaxSize()) {
        TopBar(stringResource(R.string.settings), nav.back)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Space.xl)) {
            Section(R.string.settings_account)
            if (account.signedIn) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(account.avatar.ifBlank { null }, 48.dp, shape = CircleShape)
                    Spacer(Modifier.width(Space.sm))
                    Column(Modifier.weight(1f)) {
                        Text(account.name.ifBlank { account.email }, style = Rl.type.titleSm, color = Rl.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (account.name.isNotBlank() && account.email.isNotBlank()) Text(account.email, style = Rl.type.bodySm, color = Rl.colors.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Action(R.drawable.ic_swap, stringResource(R.string.settings_switch_channel)) { nav.open(Route.Channels) }
                Action(R.drawable.ic_logout, stringResource(R.string.sign_out), stringResource(R.string.sign_out_sub), danger = true) { signOutEverywhere(ctx) }
            } else {
                Text(stringResource(R.string.settings_signed_out), style = Rl.type.body, color = Rl.colors.inkMuted, modifier = Modifier.padding(horizontal = Space.md))
                Action(R.drawable.ic_person, stringResource(R.string.sign_in)) { nav.open(Route.Login) }
            }

            Section(R.string.settings_appearance)
            Text(stringResource(R.string.settings_theme), style = Rl.type.body, color = Rl.colors.ink, modifier = Modifier.padding(horizontal = Space.md))
            Row(Modifier.padding(horizontal = Space.md, vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark).forEach { (mode, label) ->
                    Chip(stringResource(label), prefs.theme == mode) { set { it.copy(theme = mode) } }
                }
            }

            Section(R.string.settings_playback)
            Toggle(R.string.settings_rust_crossmix, R.string.settings_rust_crossmix_sub, prefs.rustCrossmix) { v -> set { it.copy(rustCrossmix = v) } }

            Section(R.string.settings_eq)
            run {
                val gains = prefs.eqGains.split(",").map { it.toFloatOrNull() ?: 0f }
                listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz").forEachIndexed { i, label ->
                    EqSlider(label, gains.getOrElse(i) { 0f }) { v ->
                        val next = gains.toMutableList()
                        while (next.size < 5) next.add(0f)
                        next[i] = v
                        set { it.copy(eqGains = next.joinToString(",")) }
                        com.relentless.music.rust.RustShadow.applyFx()
                    }
                }
            }
            EqSlider(stringResource(R.string.settings_bass_boost), prefs.bassBoostDb, 0f..12f) { v ->
                set { it.copy(bassBoostDb = v) }
                com.relentless.music.rust.RustShadow.applyFx()
            }
            Toggle(R.string.settings_fx_8d, R.string.settings_fx_8d_sub, prefs.fx8d) { v ->
                set { it.copy(fx8d = v) }; com.relentless.music.rust.RustShadow.applyFx()
            }
            Toggle(R.string.settings_fx_reverb, R.string.settings_fx_reverb_sub, prefs.fxReverb) { v ->
                set { it.copy(fxReverb = v) }; com.relentless.music.rust.RustShadow.applyFx()
            }
            Toggle(R.string.settings_fx_loudness, R.string.settings_fx_loudness_sub, prefs.fxLoudness) { v ->
                set { it.copy(fxLoudness = v) }; com.relentless.music.rust.RustShadow.applyFx()
            }
            Toggle(R.string.settings_data_saver, R.string.settings_data_saver_sub, prefs.dataSaver) { v -> set { it.copy(dataSaver = v) } }
            Toggle(R.string.settings_fresh_radio, R.string.settings_fresh_radio_sub, prefs.freshRadio) { v -> set { it.copy(freshRadio = v) } }
            Toggle(R.string.settings_own_radio, R.string.settings_own_radio_sub, prefs.ownInRadio) { v -> set { it.copy(ownInRadio = v) } }
            Toggle(R.string.settings_offline, R.string.settings_offline_sub, prefs.offlineToDownloads) { v -> set { it.copy(offlineToDownloads = v) } }

            Section(R.string.settings_history)
            Toggle(R.string.settings_keep_history, R.string.settings_keep_history_sub, prefs.keepHistory) { v -> set { it.copy(keepHistory = v) } }
            Action(R.drawable.ic_delete, stringResource(R.string.settings_clear_history), danger = true) {
                AppGraph.history.clear()
                SongMenu.notice(ctx.getString(R.string.cleared))
            }

            Section(R.string.settings_modules)
            run {
                var modules by remember { mutableStateOf(com.relentless.music.data.modules.ModuleStore.list(ctx)) }
                val picker = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) {
                        scope.launch {
                            val imported = withContext(Dispatchers.IO) {
                                com.relentless.music.data.modules.ModuleStore.import(ctx, uri)
                            }
                            if (imported != null) {
                                modules = com.relentless.music.data.modules.ModuleStore.list(ctx)
                                set { it.copy(activeModule = imported.id) }
                                SongMenu.notice(ctx.getString(R.string.settings_module_imported))
                            } else {
                                SongMenu.notice(ctx.getString(R.string.settings_module_failed))
                            }
                        }
                    }
                }
                Action(R.drawable.ic_download, stringResource(R.string.settings_module_none), null) {
                    set { it.copy(activeModule = "") }
                }
                modules.forEach { module ->
                    Action(
                        R.drawable.ic_music, module.name,
                        if (prefs.activeModule == module.id) "Active" else null,
                    ) { set { it.copy(activeModule = module.id) } }
                }
                Action(R.drawable.ic_download, stringResource(R.string.settings_module_import), null) {
                    picker.launch(arrayOf("*/*"))
                }
            }

            Section(R.string.settings_storage)
            Action(
                R.drawable.ic_delete, stringResource(R.string.settings_clear_cache),
                if (cacheBytes >= 0) stringResource(R.string.settings_cache_size, Formatter.formatShortFileSize(ctx, cacheBytes)) else null,
            ) {
                scope.launch {
                    cacheBytes = withContext(Dispatchers.IO) {
                        val cache = AppGraph.playCache
                        cache.keys.toList().forEach { runCatching { cache.removeResource(it) } }
                        cache.cacheSpace
                    }
                    SongMenu.notice(ctx.getString(R.string.cleared))
                }
            }

            Section(R.string.settings_updates)
            Action(R.drawable.ic_retry, stringResource(R.string.update_check), stringResource(R.string.update_version, AppGraph.updater.currentVersion)) {
                scope.launch {
                    // A newer one opens the update prompt; otherwise say so.
                    if (AppGraph.updater.check() == null) SongMenu.notice(ctx.getString(R.string.update_none))
                }
            }

            Section(R.string.settings_about)
            val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
            Text(stringResource(R.string.settings_version, version), style = Rl.type.body, color = Rl.colors.ink, modifier = Modifier.padding(horizontal = Space.md))
            Text(stringResource(R.string.settings_license), style = Rl.type.bodySm, color = Rl.colors.inkMuted, modifier = Modifier.padding(horizontal = Space.md, vertical = Space.xxs))
        }
    }
}

@Composable
private fun Section(title: Int) {
    Text(
        stringResource(title), style = Rl.type.label, color = Rl.colors.greenText,
        modifier = Modifier.padding(start = Space.md, end = Space.md, top = Space.lg, bottom = Space.xs),
    )
}

@Composable
private fun EqSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float> = -12f..12f, onChange: (Float) -> Unit) {
    val c = Rl.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Rl.type.bodySm, color = c.ink, modifier = Modifier.width(72.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Text("${value.toInt()} dB", style = Rl.type.bodySm, color = c.inkMuted, modifier = Modifier.width(52.dp))
    }
}

@Composable
private fun Toggle(title: Int, sub: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Rl.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { onChange(!on) }.padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = Rl.type.body, color = c.ink)
            Text(stringResource(sub), style = Rl.type.bodySm, color = c.inkMuted)
        }
        Spacer(Modifier.width(Space.sm))
        Switch(
            on, onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = c.onGreen, uncheckedTrackColor = c.surfaceAlt, uncheckedBorderColor = c.borderStrong),
        )
    }
}

@Composable
private fun Action(icon: Int, title: String, sub: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val c = Rl.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, tint = if (danger) c.red else c.ink, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = Rl.type.body, color = if (danger) c.red else c.ink)
            if (sub != null) Text(sub, style = Rl.type.bodySm, color = c.inkMuted)
        }
    }
}
