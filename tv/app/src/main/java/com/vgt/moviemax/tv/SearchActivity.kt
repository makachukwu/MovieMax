package com.vgt.moviemax.tv

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.fragment.app.FragmentActivity

class SearchActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_MovieMax)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, SearchFragment().apply {
                    arguments = extrasBundle(intent)
                })
                .commitNow()
        } else {
            searchFragment()?.applySearchIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        searchFragment()?.applySearchIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (searchFragment()?.onHardwareKeyEvent(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isAssistantKey(keyCode)) {
            searchFragment()?.startVoiceSearch()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun searchFragment(): SearchFragment? {
        return supportFragmentManager.findFragmentById(android.R.id.content) as? SearchFragment
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        finish()
    }

    companion object {
        const val EXTRA_QUERY = "search_query"
        const val EXTRA_START_VOICE = "start_voice"
        const val EXTRA_PLAY_FIRST = "play_first"
        const val GMS_SEARCH_ACTION = "com.google.android.gms.actions.SEARCH_ACTION"

        fun extrasBundle(intent: Intent): Bundle {
            return Bundle().apply {
                queryFromIntent(intent)?.let { putString(EXTRA_QUERY, it) }
                putBoolean(EXTRA_START_VOICE, shouldStartVoice(intent))
                putBoolean(EXTRA_PLAY_FIRST, isPlayFromSearch(intent))
            }
        }

        fun queryFromIntent(intent: Intent): String? {
            val raw = listOf(
                intent.getStringExtra(SearchManager.QUERY),
                intent.getStringExtra("query"),
                intent.getStringExtra(Intent.EXTRA_TEXT),
                intent.getStringExtra(MediaStore.EXTRA_MEDIA_TITLE),
                intent.getStringExtra(EXTRA_QUERY),
                intent.data?.getQueryParameter("q"),
                intent.data?.getQueryParameter("query"),
            ).firstOrNull { !it.isNullOrBlank() }?.trim() ?: return null
            return VoiceQueryNormalizer.normalize(raw).ifBlank { null }
        }

        fun shouldStartVoice(intent: Intent): Boolean {
            if (intent.getBooleanExtra(EXTRA_START_VOICE, false)) return true
            val query = queryFromIntent(intent)
            return query.isNullOrBlank() && (
                intent.action == Intent.ACTION_SEARCH ||
                    intent.action == GMS_SEARCH_ACTION ||
                    isPlayFromSearch(intent)
                )
        }

        fun isPlayFromSearch(intent: Intent): Boolean {
            return intent.action == MediaStorePlayFromSearch ||
                intent.getBooleanExtra(EXTRA_PLAY_FIRST, false)
        }

        fun isAssistantKey(keyCode: Int): Boolean {
            return keyCode == KeyEvent.KEYCODE_SEARCH ||
                keyCode == KeyEvent.KEYCODE_VOICE_ASSIST ||
                keyCode == KeyEvent.KEYCODE_ASSIST
        }

        private const val MediaStorePlayFromSearch = MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
    }
}
