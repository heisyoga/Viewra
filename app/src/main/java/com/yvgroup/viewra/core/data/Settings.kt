package com.yvgroup.viewra.core.data

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yvgroup.viewra.core.model.ProviderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class ThemeMode(val night: Int) {
    DARK(AppCompatDelegate.MODE_NIGHT_YES),
    LIGHT(AppCompatDelegate.MODE_NIGHT_NO),
    SYSTEM(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
}

/** PRD 9.1. Buffers are tuning targets for native playback only. */
enum class Profile(val maxHeight: Int, val cacheMb: Int, val minBufferMs: Int, val maxBufferMs: Int, val prefetch: Int) {
    EFFICIENCY(480, 64, 10_000, 20_000, 0),
    BALANCED(720, 128, 15_000, 30_000, 4),
    QUALITY(1080, 256, 20_000, 40_000, 6),
}

enum class HdrMode { OFF, AUTO }
enum class Diagnostics { OFF, LOCAL }

data class UserSettings(
    val theme: ThemeMode = ThemeMode.DARK,
    val profile: Profile = Profile.BALANCED,
    /** 0 = follow the profile. */
    val maxHeight: Int = 0,
    val shortsHeight: Int = 480,
    /** 0 = no extra limit on mobile data. */
    val mobileHeight: Int = 480,
    val maxFps: Int = 30,
    val hdr: HdrMode = HdrMode.AUTO,
    val autoplayNext: Boolean = false,
    val feedPreview: Boolean = false,
    val background: Boolean = true,
    val pip: Boolean = true,
    val resume: Boolean = true,
    val gestures: Boolean = true,
    val skipSilence: Boolean = false,
    val history: Boolean = true,
    val searchHistory: Boolean = true,
    val recommendations: Boolean = true,
    val updates: Boolean = false,
    val diagnostics: Diagnostics = Diagnostics.OFF,
    val source: ProviderId = ProviderId.PEERTUBE,
    val instance: String = DEFAULT_INSTANCE,
) {
    companion object {
        const val DEFAULT_INSTANCE = "tilvids.com"
    }
}

private val Context.store: DataStore<Preferences> by preferencesDataStore(
    "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsRepository(private val context: Context, scope: CoroutineScope) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val profile = stringPreferencesKey("profile")
        val maxHeight = intPreferencesKey("max_height")
        val shortsHeight = intPreferencesKey("shorts_height")
        val mobileHeight = intPreferencesKey("mobile_height")
        val maxFps = intPreferencesKey("max_fps")
        val hdr = stringPreferencesKey("hdr")
        val autoplayNext = booleanPreferencesKey("autoplay_next")
        val feedPreview = booleanPreferencesKey("feed_preview")
        val background = booleanPreferencesKey("background")
        val pip = booleanPreferencesKey("pip")
        val resume = booleanPreferencesKey("resume")
        val gestures = booleanPreferencesKey("gestures")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val history = booleanPreferencesKey("history")
        val searchHistory = booleanPreferencesKey("search_history")
        val recommendations = booleanPreferencesKey("recommendations")
        val updates = booleanPreferencesKey("updates")
        val diagnostics = stringPreferencesKey("diagnostics")
        val source = stringPreferencesKey("source")
        val instance = stringPreferencesKey("instance")
    }

    val flow: Flow<UserSettings> = context.store.data.map(::read)

    val state: StateFlow<UserSettings> = flow.stateIn(scope, SharingStarted.Eagerly, UserSettings())

    val sourceChanges = sourceChanges(flow, state)


    suspend fun update(change: (UserSettings) -> UserSettings) {
        context.store.edit { p ->
            val old = read(p)
            val s = change(old)
            p[K.theme] = s.theme.name
            p[K.profile] = s.profile.name
            p[K.maxHeight] = s.maxHeight
            p[K.shortsHeight] = s.shortsHeight
            p[K.mobileHeight] = s.mobileHeight
            p[K.maxFps] = s.maxFps
            p[K.hdr] = s.hdr.name
            p[K.autoplayNext] = s.autoplayNext
            p[K.feedPreview] = s.feedPreview
            p[K.background] = s.background
            p[K.pip] = s.pip
            p[K.resume] = s.resume
            p[K.gestures] = s.gestures
            p[K.skipSilence] = s.skipSilence
            p[K.history] = s.history
            p[K.searchHistory] = s.searchHistory
            p[K.recommendations] = s.recommendations
            p[K.updates] = s.updates
            p[K.diagnostics] = s.diagnostics.name
            p[K.source] = s.source.name
            p[K.instance] = s.instance
            if (s.theme != old.theme) StartupPrefs.setTheme(context, s.theme)
        }
    }

    suspend fun reset() {
        context.store.edit { it.clear() }
        StartupPrefs.setTheme(context, UserSettings().theme)
    }

    private fun read(p: Preferences): UserSettings {
        val d = UserSettings()
        return UserSettings(
            theme = p[K.theme].toEnum(d.theme),
            profile = p[K.profile].toEnum(d.profile),
            maxHeight = p[K.maxHeight] ?: d.maxHeight,
            shortsHeight = p[K.shortsHeight] ?: d.shortsHeight,
            mobileHeight = p[K.mobileHeight] ?: d.mobileHeight,
            maxFps = p[K.maxFps] ?: d.maxFps,
            hdr = p[K.hdr].toEnum(d.hdr),
            autoplayNext = p[K.autoplayNext] ?: d.autoplayNext,
            feedPreview = p[K.feedPreview] ?: d.feedPreview,
            background = p[K.background] ?: d.background,
            pip = p[K.pip] ?: d.pip,
            resume = p[K.resume] ?: d.resume,
            gestures = p[K.gestures] ?: d.gestures,
            skipSilence = p[K.skipSilence] ?: d.skipSilence,
            history = p[K.history] ?: d.history,
            searchHistory = p[K.searchHistory] ?: d.searchHistory,
            recommendations = p[K.recommendations] ?: d.recommendations,
            updates = p[K.updates] ?: d.updates,
            diagnostics = p[K.diagnostics].toEnum(d.diagnostics),
            source = p[K.source].toEnum(d.source),
            instance = p[K.instance] ?: d.instance,
        )
    }
}

private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
    enumValues<T>().firstOrNull { it.name == this } ?: default

/** The theme is needed before the first view inflates, so it is mirrored in one tiny preference file. */
object StartupPrefs {
    private fun prefs(c: Context) = c.getSharedPreferences("startup", Context.MODE_PRIVATE)
    fun theme(c: Context): ThemeMode = prefs(c).getString("theme", null).toEnum(ThemeMode.DARK)
    fun setTheme(c: Context, mode: ThemeMode) = prefs(c).edit { putString("theme", mode.name) }
}

/**
 * Emits when the content source is first known and whenever it changes. Waits for [state], because requests read
 * the server from there; reloading earlier would fetch from the old server again.
 */
fun sourceChanges(stored: Flow<UserSettings>, state: Flow<UserSettings>): Flow<Pair<ProviderId, String>> =
    stored.map { it.source to it.instance }.distinctUntilChanged().onEach { new -> state.first { it.source to it.instance == new } }
