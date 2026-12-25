package com.yvgroup.viewra.ui.player

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.yvgroup.viewra.R
import com.yvgroup.viewra.container
import com.yvgroup.viewra.core.model.AppError
import com.yvgroup.viewra.core.model.ContentItem
import com.yvgroup.viewra.core.model.ProviderId
import com.yvgroup.viewra.databinding.ActivityOfficialBinding
import com.yvgroup.viewra.ui.common.setTextOrGone
import kotlinx.coroutines.launch

/**
 * YouTube's own embedded player, untouched: its ads, branding and controls stay as they are, nothing is drawn over
 * it, and it stops when this screen is left. The WebView exists only while the screen does, so its memory comes back.
 */
class OfficialPlayerActivity : AppCompatActivity() {
    private lateinit var b: ActivityOfficialBinding
    private var web: WebView? = null
    private var custom: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var item: ContentItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getStringExtra(ID)?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) } ?: return finish()
        b = ActivityOfficialBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, i ->
            val bars = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (custom == null) v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            i
        }
        val url = "https://www.youtube.com/watch?v=$id"
        b.back.setOnClickListener { finish() }
        b.open.setOnClickListener {
            try { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } catch (_: ActivityNotFoundException) { b.open.isEnabled = false }
        }
        b.save.isVisible = false
        b.save.setOnClickListener { save() }
        b.root.post { b.videoBox.updateLayoutParams { height = b.root.width * 9 / 16 } }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (custom != null) leaveFullscreen() else finish() }
        })
        createPlayer(id)
        lifecycleScope.launch { describe(id, url) }
    }

    /** Full metadata with the user's API key, otherwise just the public oEmbed title. */
    private suspend fun describe(id: String, url: String) {
        val found = try {
            container.youTube.details(id).item
        } catch (_: AppError) {
            try { container.oEmbed(id, url) } catch (_: AppError) { null }
        }
        item = found
        b.title.text = found?.title ?: getString(R.string.youtube_video)
        b.creator.setTextOrGone(found?.creatorName)
        b.save.isVisible = found != null
    }

    private fun save() {
        val i = item ?: return
        lifecycleScope.launch {
            val library = container.library
            library.addToPlaylist(library.ensureWatchLater(getString(R.string.watch_later)), i)
            b.save.setText(R.string.saved)
            b.save.isEnabled = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled") // the official IFrame player is JavaScript; no bridge into the app is exposed
    private fun createPlayer(id: String) {
        val w = WebView(this)
        web = w
        w.settings.run {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            safeBrowsingEnabled = true
        }
        w.setBackgroundColor(getColor(R.color.black))
        w.webViewClient = object : WebViewClient() {
            /** The player frame may load itself; anything the user follows opens outside. */
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                if (request.url.scheme == "https") try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: ActivityNotFoundException) { }
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                custom = view
                customCallback = callback
                b.header.isVisible = false
                b.panel.isVisible = false
                b.root.setPadding(0, 0, 0, 0)
                w.isVisible = false
                b.videoBox.updateLayoutParams { height = ViewGroup.LayoutParams.MATCH_PARENT }
                b.videoBox.addView(view)
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            override fun onHideCustomView() = leaveFullscreen()
        }
        b.videoBox.addView(w)
        // YouTube requires embedders to identify themselves; for apps that is https:// plus the package name.
        val origin = "https://$packageName"
        val html = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>html,body{margin:0;height:100%;background:#000}iframe{border:0;width:100%;height:100%}</style></head><body>
            <iframe src="https://www.youtube.com/embed/$id?playsinline=1&origin=$origin" title="YouTube"
            allow="autoplay; encrypted-media; fullscreen" allowfullscreen></iframe></body></html>"""
        w.loadDataWithBaseURL(origin, html, "text/html", "utf-8", null)
    }

    private fun leaveFullscreen() {
        val v = custom ?: return
        custom = null
        b.videoBox.removeView(v)
        web?.isVisible = true
        b.header.isVisible = true
        b.panel.isVisible = true
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        b.root.post { b.videoBox.updateLayoutParams { height = b.root.width * 9 / 16 }; ViewCompat.requestApplyInsets(b.root) }
        customCallback?.onCustomViewHidden()
    }

    override fun onPause() { web?.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); web?.onResume() }
    override fun onDestroy() {
        web?.run { (parent as? ViewGroup)?.removeView(this); destroy() }
        web = null
        super.onDestroy()
    }

    companion object {
        private const val ID = "id"
        fun start(context: Context, id: String) = context.startActivity(Intent(context, OfficialPlayerActivity::class.java).putExtra(ID, id))
    }
}
