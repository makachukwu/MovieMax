package com.vgt.moviemax.tv

import android.os.Bundle
import android.view.KeyEvent
import androidx.fragment.app.FragmentActivity

class AiActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_MovieMax)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, AiFragment())
                .commitNow()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SEARCH ||
            keyCode == KeyEvent.KEYCODE_VOICE_ASSIST ||
            keyCode == KeyEvent.KEYCODE_ASSIST
        ) {
            aiFragment()?.startVoicePrompt()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun aiFragment(): AiFragment? {
        return supportFragmentManager.findFragmentById(android.R.id.content) as? AiFragment
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        finish()
    }
}
