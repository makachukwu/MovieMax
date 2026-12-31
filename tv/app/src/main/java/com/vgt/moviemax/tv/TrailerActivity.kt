package com.vgt.moviemax.tv

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.fragment.app.FragmentActivity

/**
 * Full-screen YouTube trailer player for Android TV (ExoPlayer cannot play youtube.com).
 *
 * Loads an iframe via [WebView.loadDataWithBaseURL] with a desktop Chrome UA.
 * Direct navigation to youtube.com/embed often shows "Video player configuration error" on TV.
 */
class TrailerActivity : FragmentActivity() {

    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawUrl = intent.getStringExtra(EXTRA_URL)?.trim().orEmpty()
        if (rawUrl.isEmpty()) {
            Toast.makeText(this, "Trailer unavailable", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        setContentView(container)

        val view = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean = false
            }

            if (TrailerUrls.isYouTube(rawUrl)) {
                val embedUrl = TrailerUrls.youtubeEmbedUrl(rawUrl)
                val videoId = TrailerUrls.youtubeVideoId(rawUrl).orEmpty()
                val html = """
                    <!DOCTYPE html>
                    <html>
                    <head>
                      <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
                      <style>
                        html, body {
                          margin: 0; padding: 0; background: #000;
                          width: 100%; height: 100%; overflow: hidden;
                        }
                        iframe {
                          position: absolute; top: 0; left: 0;
                          width: 100%; height: 100%; border: 0;
                        }
                      </style>
                    </head>
                    <body>
                      <iframe
                        id="player"
                        src="$embedUrl"
                        title="Trailer"
                        allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; fullscreen"
                        allowfullscreen
                        referrerpolicy="strict-origin-when-cross-origin"></iframe>
                      <script>
                        // Nudge autoplay on TV WebViews that ignore the query flag.
                        document.getElementById('player')?.focus();
                      </script>
                    </body>
                    </html>
                """.trimIndent()
                // Base URL must match nocookie embed host — avoid enablejsapi origin mismatch.
                loadDataWithBaseURL(
                    "https://www.youtube-nocookie.com",
                    html,
                    "text/html",
                    "utf-8",
                    if (videoId.isNotEmpty()) TrailerUrls.youtubeWatchUrl(videoId) else null,
                )
            } else {
                loadUrl(rawUrl)
            }
        }
        webView = view
        container.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onDestroy() {
        webView?.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "trailer_url"
        const val EXTRA_TITLE = "trailer_title"
    }
}
