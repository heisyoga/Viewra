package com.yvgroup.viewra

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import com.google.android.material.snackbar.Snackbar
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.core.net.Link
import com.yvgroup.viewra.core.net.Links
import com.yvgroup.viewra.core.playback.PlayerState
import com.yvgroup.viewra.databinding.ActivityMainBinding
import com.yvgroup.viewra.ui.ItemActions
import com.yvgroup.viewra.ui.common.Option
import com.yvgroup.viewra.ui.common.PanelDrawable
import com.yvgroup.viewra.ui.common.Sheets
import com.yvgroup.viewra.ui.common.UpdateDialog
import com.yvgroup.viewra.ui.common.art
import com.yvgroup.viewra.ui.explore.ExploreFragment
import com.yvgroup.viewra.ui.player.PlayerSheet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private lateinit var nav: NavController
    private lateinit var panel: PanelDrawable
    lateinit var player: PlayerSheet
        private set
    val actions by lazy { ItemActions(this) }
    val updateDialog by lazy { UpdateDialog(this) }

    /** Space the floating bottom panel covers; lists pad themselves with it. */
    val bottomInset = MutableStateFlow(0)
    private var currentTab = R.id.home

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch { actions.openLocal(uri) }
    }

    private val tabs by lazy {
        mapOf(R.id.home to b.tabHome, R.id.shorts to b.tabShorts, R.id.explore to b.tabSearch, R.id.channels to b.tabChannels, R.id.library to b.tabLibrary)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(transparent, transparent))
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        nav = (supportFragmentManager.findFragmentById(R.id.nav_host) as NavHostFragment).navController

        val dp = resources.displayMetrics.density
        panel = PanelDrawable(getColor(R.color.background_elevated), getColor(R.color.background), 32 * dp, 31 * dp)
        b.panel.background = panel
        ViewCompat.setOnApplyWindowInsetsListener(b.panel) { v, i ->
            val bars = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            i
        }
        // Keeps the panel from riding up over the content while typing.
        ViewCompat.setOnApplyWindowInsetsListener(b.bottomBar) { v, i ->
            v.isVisible = !i.isVisible(WindowInsetsCompat.Type.ime())
            i
        }
        b.panel.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> bottomInset.value = v.height }

        tabs.forEach { (id, view) ->
            ViewCompat.setAccessibilityDelegate(view, object : androidx.core.view.AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.roleDescription = getString(R.string.tab)
                }
            })
            view.setOnClickListener { if (id == R.id.explore) openSearch() else selectTab(id) }
        }
        nav.addOnDestinationChangedListener { _, d, _ ->
            if (d.id in tabs) currentTab = d.id
            tabs.forEach { (id, v) -> v.isSelected = id == currentTab }
            placeSearch()
        }
        b.fab.setOnClickListener { openSearch() }

        player = PlayerSheet(this, b.player)
        b.mini.run {
            root.setOnClickListener { player.expand() }
            miniPlay.setOnClickListener { container.playback.toggle() }
            miniClose.setOnClickListener { container.playback.close() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { container.playback.state.collect(::renderMini) }
                launch {
                    combine(container.updater.state, container.playback.state.map { it.playing || it.loading }.distinctUntilChanged(), ::Pair)
                        .collect { (update, busy) -> updateDialog.render(update, busy) }
                }
                // Applying it while the activity is visible recreates it with the right colours.
                launch { container.settings.flow.collect { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(it.theme.night) } }
            }
        }
        if (savedInstanceState == null) handle(intent)
        b.root.doOnLayout { reportFullyDrawn() }
    }

    /** The round search button floats only where nothing sits right above the bar; otherwise search is a plain tab. */
    private fun placeSearch() {
        val floating = !b.mini.root.isVisible && nav.currentDestination?.id != R.id.explore
        b.fab.isVisible = floating
        b.tabSearch.isInvisible = floating
        panel.notched = floating
    }

    fun selectTab(id: Int) {
        b.root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (id == currentTab) {
            // Second tap returns to the tab's root, the standard iOS and Android behaviour.
            if (nav.currentDestination?.id != id) nav.popBackStack(id, false)
            return
        }
        nav.navigate(id, null, NavOptions.Builder().setLaunchSingleTop(true).setRestoreState(true)
            .setPopUpTo(nav.graph.findStartDestination().id, inclusive = false, saveState = true).build())
    }

    fun openSearch() {
        selectTab(R.id.explore)
        ExploreFragment.focusSearch.value = true
    }

    fun openChannel(item: ContentItem) {
        if (item.creatorId.isEmpty() || item.provider != ProviderId.YOUTUBE) return
        player.collapse()
        nav.navigate(R.id.channel, com.yvgroup.viewra.ui.channels.ChannelFragment.args(item.provider, item.creatorId, item.creatorName))
    }

    /** Opens the player, keeping what is already playing if it is the same item. */
    fun play(item: ContentItem, queue: List<ContentItem> = listOf(item), fromStart: Boolean = false) {
        if (container.playback.state.value.run { this.item?.key != item.key || error != null || shorts } || queue.size > 1)
            container.playback.play(item, queue, fromStart = fromStart)
        player.expand()
    }

    private fun renderMini(s: PlayerState) {
        val item = s.item
        val show = item != null && !s.shorts
        b.mini.root.isVisible = show
        placeSearch()
        if (item == null) return
        b.mini.run {
            miniTitle.text = item.title
            miniCreator.text = if (s.error != null) getString(R.string.cannot_play) else item.creatorName
            if (miniArt.tag != item.key) { miniArt.tag = item.key; miniArt.art(item.thumb) }
            miniPlay.setImageResource(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play)
            miniPlay.contentDescription = getString(if (s.playing) R.string.pause else R.string.play)
            miniPlay.isInvisible = s.loading
            miniLoading.isVisible = s.loading
        }
        updatePip(s)
    }

    fun showAdd() {
        Sheets.show(this, getString(R.string.add)) {
            listOf(
                Option(getString(R.string.open_video_file), R.drawable.ic_film) { pickFile(arrayOf("video/*")) },
                Option(getString(R.string.open_audio_file), R.drawable.ic_music) { pickFile(arrayOf("audio/*")) },
                Option(getString(R.string.open_link), R.drawable.ic_link) { askLink() },
                Option(getString(R.string.new_playlist), R.drawable.ic_playlist_add) { actions.newPlaylist() },
            )
        }
    }

    fun pickFile(types: Array<String>) = try {
        openFile.launch(types)
    } catch (_: android.content.ActivityNotFoundException) {
        message(R.string.no_file_picker)
    }

    private fun askLink() = Sheets.input(this, R.string.open_link, R.string.link_hint,
        validate = { if (Links.parse(it) is Link.YouTube) 0 else R.string.link_unsupported },
    ) { open(Links.parse(it)) }

    override fun onStart() {
        super.onStart()
        container.updater.checkIfDue()
    }

    override fun onResume() {
        super.onResume()
        container.updater.resume()
    }

    override fun onDestroy() {
        updateDialog.close()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_PLAYER -> if (container.playback.state.value.run { item != null && !shorts }) player.expand()
            Intent.ACTION_VIEW -> open(Links.parse(intent.dataString))
            Intent.ACTION_SEND -> open(Links.parse(intent.getStringExtra(Intent.EXTRA_TEXT)))
        }
    }

    private fun open(link: Link?) {
        when (link) {
            is Link.YouTube -> actions.openVideo(link.id)
            Link.Search -> b.root.post { openSearch() }
            Link.Library -> b.root.post { selectTab(R.id.library) }
            null -> message(R.string.link_unsupported)
        }
    }

    fun message(text: Int, vararg args: Any, action: Int = 0, onAction: () -> Unit = {}) {
        val anchor = if (player.expanded) b.player.root else b.root
        Snackbar.make(anchor, getString(text, *args), Snackbar.LENGTH_LONG).apply {
            if (!player.expanded) anchorView = b.panel
            setBackgroundTint(getColor(R.color.label))
            setTextColor(getColor(R.color.background))
            setActionTextColor(getColor(R.color.background))
            // Long enough to read the message and still reach its button.
            if (action != 0) setAction(action) { onAction() }.setDuration(8_000)
        }.show()
    }

    // --- picture in picture ----------------------------------------------------------------------

    private val pipSupported by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }

    private fun pipParams(s: PlayerState): PictureInPictureParams {
        // The system accepts 1:2.39 to 2.39:1 only.
        val aspect = s.videoAspect.coerceIn(0.42f, 2.38f)
        return PictureInPictureParams.Builder().setAspectRatio(Rational((aspect * 1000).toInt(), 1000)).apply {
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(pipWanted(s))
        }.build()
    }

    private fun pipWanted(s: PlayerState) = pipSupported && container.settings.state.value.pip && s.playing && !s.shorts && !s.audioOnly && player.expanded

    fun updatePip(s: PlayerState = container.playback.state.value) {
        if (pipSupported && Build.VERSION.SDK_INT >= 31 && !isInPictureInPictureMode) setPictureInPictureParams(pipParams(s))
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val s = container.playback.state.value
        if (Build.VERSION.SDK_INT < 31 && pipWanted(s)) enterPictureInPictureMode(pipParams(s))
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        player.onPip(inPip)
        // Closing the PiP window (rather than returning to the app) ends playback.
        if (!inPip && lifecycle.currentState == Lifecycle.State.CREATED) container.playback.pause()
    }

    override fun onStop() {
        super.onStop()
        val s = container.playback.state.value
        if (s.playing && !isChangingConfigurations && !isInPictureInPictureMode && (s.shorts || !container.settings.state.value.background))
            container.playback.pause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        player.onConfiguration()
    }

    companion object {
        const val ACTION_OPEN_PLAYER = "com.yvgroup.viewra.OPEN_PLAYER"
    }
}
