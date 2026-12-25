package com.yvgroup.viewra.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.core.view.isInvisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yvgroup.viewra.BuildConfig
import com.yvgroup.viewra.R
import com.yvgroup.viewra.core.UpdatesJob
import com.yvgroup.viewra.core.data.Diagnostics
import com.yvgroup.viewra.core.data.HdrMode
import com.yvgroup.viewra.core.data.Profile
import com.yvgroup.viewra.core.data.SecretStore
import com.yvgroup.viewra.core.data.ThemeMode
import com.yvgroup.viewra.core.data.UserSettings
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.net.Links
import com.yvgroup.viewra.core.playback.QualityPolicy
import com.yvgroup.viewra.core.provider.PeerTubeProvider
import com.yvgroup.viewra.databinding.FragmentListBinding
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.Row
import com.yvgroup.viewra.ui.common.RowAdapter
import com.yvgroup.viewra.ui.common.ScreenFragment
import com.yvgroup.viewra.ui.common.Sheets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class SettingsFragment : ScreenFragment(R.layout.fragment_list) {
    /** Bumped when something outside [UserSettings] changes (cache size, stored key, log, language). */
    private val revision = MutableStateFlow(0)
    private val handlers = HashMap<String, () -> Unit>()

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) update { it.copy(updates = true) } else main.message(R.string.notifications_blocked)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentListBinding.bind(view)
        insets(b.header, b.list)
        b.title.setText(R.string.settings)
        b.back.setOnClickListener { back() }
        b.more.isInvisible = true
        val rows = RowAdapter { handlers[it.id]?.invoke() }
        b.list.layoutManager = LinearLayoutManager(requireContext())
        b.list.adapter = rows
        b.list.itemAnimator = null
        combine(app.settings.flow, revision, library.blocked, ::Triple).collectHere { (s, _, blocked) ->
            rows.submitList(build(s, app.cacheSize(), app.secrets.get(SecretStore.YOUTUBE_KEY) != null, blocked.size))
        }
    }

    private fun update(change: (UserSettings) -> UserSettings) { viewLifecycleOwner.lifecycleScope.launch { app.settings.update(change) } }
    private fun launchHere(block: suspend () -> Unit) { viewLifecycleOwner.lifecycleScope.launch { block() } }

    private fun build(s: UserSettings, cache: Long, hasKey: Boolean, blocked: Int): List<Row> = buildList {
        handlers.clear()
        fun section(title: Int) { add(Row.Section(getString(title))) }
        fun row(title: Int, icon: Int, value: String? = null, subtitle: Int = 0, destructive: Boolean = false, chevron: Boolean = true, onClick: () -> Unit) {
            val id = "row$title"
            handlers[id] = onClick
            add(Row.Item(id, getString(title), if (subtitle != 0) getString(subtitle) else null, icon, value = value, destructive = destructive, chevron = chevron))
        }
        fun toggle(title: Int, icon: Int, on: Boolean, subtitle: Int = 0, set: (Boolean) -> Unit) {
            val id = "row$title"
            handlers[id] = { set(!on) }
            add(Row.Item(id, getString(title), if (subtitle != 0) getString(subtitle) else null, icon, toggle = on))
        }
        fun <T> choice(title: Int, icon: Int, options: List<T>, now: T, label: (T) -> String, set: (T) -> Unit) =
            row(title, icon, label(now)) { Sheets.choose(requireContext(), title, options, now, label, set) }

        section(R.string.appearance)
        choice(R.string.theme, R.drawable.ic_moon, ThemeMode.entries, s.theme, { getString(it.label()) }) { t ->
            launchHere { app.settings.update { it.copy(theme = t) } }
        }
        val language = AppCompatDelegate.getApplicationLocales()[0]?.language.orEmpty()
        choice(R.string.language, R.drawable.ic_globe, listOf("", "en", "in"), if (language == "id") "in" else language, {
            when (it) { "en" -> "English"; "in" -> "Bahasa Indonesia"; else -> getString(R.string.system_default) }
        }) { AppCompatDelegate.setApplicationLocales(if (it.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(if (it == "in") "id" else it)) }

        section(R.string.performance)
        row(R.string.profile, R.drawable.ic_speed, getString(s.profile.label())) {
            Sheets.show(requireContext(), getString(R.string.profile)) {
                Profile.entries.map { p -> Option(getString(p.label()), detail = getString(p.detail()), selected = p == s.profile) { update { it.copy(profile = p) } } }
            }
        }
        choice(R.string.max_quality, R.drawable.ic_quality, listOf(0) + QualityPolicy.HEIGHTS.reversed(), s.maxHeight, { quality(it, R.string.follow_profile) }) { v -> update { it.copy(maxHeight = v) } }
        choice(R.string.mobile_quality, R.drawable.ic_device, listOf(0) + QualityPolicy.HEIGHTS.filter { it <= 1080 }.reversed(), s.mobileHeight, { quality(it, R.string.no_limit) }) { v -> update { it.copy(mobileHeight = v) } }
        choice(R.string.shorts_quality, R.drawable.ic_shorts, listOf(1080, 720, 480, 360, 240), s.shortsHeight, { quality(it, R.string.no_limit) }) { v -> update { it.copy(shortsHeight = v) } }
        choice(R.string.frame_rate, R.drawable.ic_film, listOf(0, 30, 60), s.maxFps, { if (it == 0) getString(R.string.auto) else getString(R.string.up_to_fps, it) }) { v -> update { it.copy(maxFps = v) } }
        toggle(R.string.hdr, R.drawable.ic_info, s.hdr == HdrMode.AUTO, R.string.hdr_detail) { on -> update { it.copy(hdr = if (on) HdrMode.AUTO else HdrMode.OFF) } }

        section(R.string.playback)
        toggle(R.string.background_play, R.drawable.ic_headphones, s.background, R.string.background_play_detail) { on -> update { it.copy(background = on) } }
        toggle(R.string.pip, R.drawable.ic_pip, s.pip) { on -> update { it.copy(pip = on) } }
        toggle(R.string.resume_playback, R.drawable.ic_history, s.resume) { on -> update { it.copy(resume = on) } }
        toggle(R.string.autoplay_next, R.drawable.ic_next, s.autoplayNext) { on -> update { it.copy(autoplayNext = on) } }
        toggle(R.string.feed_preview, R.drawable.ic_play, s.feedPreview, R.string.feed_preview_detail) { on -> update { it.copy(feedPreview = on) } }
        toggle(R.string.gestures, R.drawable.ic_filter, s.gestures, R.string.gestures_detail) { on -> update { it.copy(gestures = on) } }
        toggle(R.string.skip_silence, R.drawable.ic_pitch, s.skipSilence) { on -> update { it.copy(skipSilence = on) } }

        section(R.string.content_source)
        row(R.string.source, R.drawable.ic_globe, if (s.source == ProviderId.YOUTUBE) "YouTube" else s.instance) { chooseSource(s, hasKey) }
        row(R.string.youtube_key, R.drawable.ic_lock, getString(if (hasKey) R.string.stored else R.string.not_set), R.string.youtube_key_detail) { editKey(hasKey, s) }

        section(R.string.notifications)
        toggle(R.string.updates_notify, R.drawable.ic_bell, s.updates, R.string.updates_notify_detail) { on ->
            when {
                !on || UpdatesJob.canNotify(requireContext()) -> update { it.copy(updates = on) }
                Build.VERSION.SDK_INT >= 33 -> askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        row(R.string.system_notifications, R.drawable.ic_gear) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName))
        }

        section(R.string.privacy)
        toggle(R.string.save_history, R.drawable.ic_history, s.history) { on -> update { it.copy(history = on) } }
        toggle(R.string.recommendations, R.drawable.ic_like, s.recommendations, R.string.recommendations_detail) { on -> update { it.copy(recommendations = on) } }
        toggle(R.string.save_searches, R.drawable.ic_search, s.searchHistory) { on -> update { it.copy(searchHistory = on) } }
        if (blocked > 0) row(R.string.hidden_channels, R.drawable.ic_block, blocked.toString()) { showBlocked() }
        row(R.string.clear_history, R.drawable.ic_trash, chevron = false) { confirm(R.string.clear_history, R.string.clear_history_detail) { library.clearHistory() } }
        row(R.string.clear_searches, R.drawable.ic_trash, chevron = false) { confirm(R.string.clear_searches, R.string.clear_searches_detail) { library.clearSearches() } }
        row(R.string.clear_cache, R.drawable.ic_trash, Formatter.formatShortFileSize(requireContext(), cache), chevron = false) { confirm(R.string.clear_cache, R.string.clear_cache_detail) { app.clearCache() } }

        section(R.string.diagnostics)
        toggle(R.string.local_diagnostics, R.drawable.ic_shield, s.diagnostics == Diagnostics.LOCAL, R.string.local_diagnostics_detail) { on ->
            if (!on) app.crashLog.clear()
            update { it.copy(diagnostics = if (on) Diagnostics.LOCAL else Diagnostics.OFF) }
        }
        if (app.crashLog.read() != null) row(R.string.crash_report, R.drawable.ic_flag) { crashReport() }

        section(R.string.about)
        row(R.string.privacy_policy, R.drawable.ic_shield) { text(R.string.privacy_policy, getString(R.string.privacy_text)) }
        row(R.string.licences, R.drawable.ic_info) { text(R.string.licences, resources.openRawResource(R.raw.notices).bufferedReader().readText()) }
        row(R.string.report_copyright, R.drawable.ic_flag) { text(R.string.report_copyright, getString(R.string.copyright_text)) }
        row(R.string.reset_settings, R.drawable.ic_repeat, destructive = true, chevron = false) { confirm(R.string.reset_settings, R.string.reset_settings_detail) { app.settings.reset() } }
        add(Row.Item("version", getString(R.string.version), icon = R.drawable.ic_info, value = BuildConfig.VERSION_NAME, chevron = false))
    }

    private fun quality(h: Int, zero: Int) = when (h) { 0 -> getString(zero); 2160 -> "4K"; else -> "${h}p" }

    private fun confirm(title: Int, message: Int, action: suspend () -> Unit) =
        Sheets.confirm(requireContext(), title, message, if (title == R.string.reset_settings) R.string.reset else R.string.clear) { launchHere { action(); revision.value++; main.message(R.string.finished) } }

    private fun text(title: Int, body: String) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(title).setMessage(body).setPositiveButton(R.string.done, null).show()
    }

    private fun chooseSource(s: UserSettings, hasKey: Boolean) {
        Sheets.show(requireContext(), getString(R.string.source)) {
            val hosts = (PeerTubeProvider.PRESETS + s.instance).distinct()
            hosts.map { h ->
                Option(h, R.drawable.ic_globe, "PeerTube", selected = s.source == ProviderId.PEERTUBE && s.instance == h) { update { it.copy(source = ProviderId.PEERTUBE, instance = h) } }
            } + Option(getString(R.string.other_instance), R.drawable.ic_plus) {
                Sheets.input(requireContext(), R.string.other_instance, R.string.instance_hint, validate = { if (Links.cleanHost(it) == null) R.string.instance_invalid else 0 }) { v ->
                    Links.cleanHost(v)?.let { h -> update { it.copy(source = ProviderId.PEERTUBE, instance = h) } }
                }
            } + Option("YouTube", R.drawable.ic_play, getString(if (hasKey) R.string.youtube_official else R.string.youtube_needs_key), selected = s.source == ProviderId.YOUTUBE) {
                if (hasKey) update { it.copy(source = ProviderId.YOUTUBE) } else editKey(false, s)
            }
        }
    }

    private fun editKey(hasKey: Boolean, s: UserSettings) {
        if (hasKey) {
            Sheets.confirm(requireContext(), R.string.youtube_key, R.string.youtube_key_remove, R.string.delete) {
                app.secrets.put(SecretStore.YOUTUBE_KEY, null)
                if (s.source == ProviderId.YOUTUBE) update { it.copy(source = ProviderId.PEERTUBE) }
                revision.value++
            }
        } else {
            Sheets.input(requireContext(), R.string.youtube_key, R.string.youtube_key_hint, validate = { if (Regex("[A-Za-z0-9_-]{30,60}").matches(it.trim())) 0 else R.string.key_invalid }) {
                app.secrets.put(SecretStore.YOUTUBE_KEY, it.trim())
                revision.value++
                main.message(R.string.key_stored)
            }
        }
    }

    private fun showBlocked() {
        launchHere {
            val list = library.blocked.first()
            Sheets.show(requireContext(), getString(R.string.hidden_channels)) {
                list.map { c -> Option(c.name, R.drawable.ic_block, getString(R.string.tap_unhide)) { launchHere { library.unblock(c.channelKey) } } }
            }
        }
    }

    private fun crashReport() {
        val report = app.crashLog.read() ?: return
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.crash_report).setMessage(report)
            .setNegativeButton(R.string.delete) { _, _ -> app.crashLog.clear(); revision.value++ }
            .setPositiveButton(R.string.share) { _, _ -> shareReport(report) }.show()
    }

    /** The user picks the recipient and sees exactly what is shared. */
    private fun shareReport(report: String) {
        val c = requireContext()
        val file = File(c.cacheDir, "reports/viewra-report.txt").apply { parentFile?.mkdirs(); writeText(report) }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
    }

    private fun ThemeMode.label() = when (this) { ThemeMode.DARK -> R.string.dark; ThemeMode.LIGHT -> R.string.light; ThemeMode.SYSTEM -> R.string.system_default }
    private fun Profile.label() = when (this) { Profile.EFFICIENCY -> R.string.efficiency; Profile.BALANCED -> R.string.balanced; Profile.QUALITY -> R.string.quality }
    private fun Profile.detail() = when (this) { Profile.EFFICIENCY -> R.string.efficiency_detail; Profile.BALANCED -> R.string.balanced_detail; Profile.QUALITY -> R.string.quality_detail }
}
