package com.vgt.moviemax.tv

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.util.Locale

/**
 * In-app TV voice input. The system speech overlay is skipped — it cancels on
 * Xiaomi TVs — and SpeechRecognizer listens inside MovieMax instead.
 */
class VoiceSearchHelper(
    private val host: Fragment,
    private val promptRes: Int,
    private val onTranscript: (String) -> Unit,
    private val onListening: () -> Unit = {},
    private val onIdle: () -> Unit = {},
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var listening = false
    private var starting = false

    private val permissionLauncher = host.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            listenWithSpeechRecognizer()
        } else {
            showSettingsFallback()
        }
    }

    fun start() {
        if (!host.isAdded || starting || listening) return
        starting = true
        host.view?.postDelayed({ starting = false }, 500)
        val context = host.context ?: return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            explainAndRequestMic()
            return
        }
        listenWithSpeechRecognizer()
    }

    fun stop() {
        stopRecognizer()
        onIdle()
    }

    private fun explainAndRequestMic() {
        val activity = host.activity ?: return
        val neverAsked = !ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.RECORD_AUDIO,
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.search_voice_permission_title)
            .setMessage(R.string.search_voice_permission_message)
            .setNegativeButton(R.string.dismiss_error) { _, _ -> onIdle() }
            .setPositiveButton(R.string.search_voice_permission_allow) { _, _ ->
                if (neverAsked ||
                    ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.RECORD_AUDIO,
                    )
                ) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    showSettingsFallback()
                }
            }
            .show()
    }

    private fun showSettingsFallback() {
        val activity = host.activity ?: return
        AlertDialog.Builder(activity)
            .setTitle(R.string.search_voice_permission_title)
            .setMessage(R.string.search_voice_permission_settings)
            .setNegativeButton(R.string.dismiss_error) { _, _ -> onIdle() }
            .setPositiveButton(R.string.search_voice_open_settings) { _, _ ->
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.packageName, null),
                )
                try {
                    activity.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(
                        activity,
                        R.string.search_voice_unavailable,
                        Toast.LENGTH_LONG,
                    ).show()
                }
                onIdle()
            }
            .show()
    }

    private fun listenWithSpeechRecognizer() {
        val context = host.context ?: return
        stopRecognizer()
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.w(TAG, "SpeechRecognizer unavailable")
            Toast.makeText(context, R.string.search_voice_unavailable, Toast.LENGTH_LONG).show()
            onIdle()
            return
        }
        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (error: Exception) {
            Log.w(TAG, "createSpeechRecognizer failed", error)
            null
        }
        if (recognizer == null) {
            Toast.makeText(context, R.string.search_voice_unavailable, Toast.LENGTH_LONG).show()
            onIdle()
            return
        }
        speechRecognizer = recognizer
        listening = true
        onListening()
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                Log.w(TAG, "SpeechRecognizer error=$error")
                stopRecognizer()
                val message = when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        R.string.search_voice_permission_settings
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT -> R.string.search_voice_failed
                    else -> R.string.search_voice_unavailable
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    showSettingsFallback()
                } else {
                    onIdle()
                }
            }
            override fun onResults(results: Bundle?) {
                stopRecognizer()
                val spoken = VoiceQueryNormalizer.pick(
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION),
                )
                if (spoken.isEmpty()) {
                    Toast.makeText(context, R.string.search_voice_failed, Toast.LENGTH_SHORT).show()
                    onIdle()
                } else {
                    onTranscript(spoken)
                    onIdle()
                }
            }
        })
        try {
            recognizer.startListening(recognizeIntent())
        } catch (error: Exception) {
            Log.w(TAG, "startListening failed", error)
            stopRecognizer()
            Toast.makeText(context, R.string.search_voice_unavailable, Toast.LENGTH_SHORT).show()
            onIdle()
        }
    }

    private fun recognizeIntent(): Intent {
        val packageName = host.context?.packageName.orEmpty()
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, host.getString(promptRes))
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            if (packageName.isNotBlank()) {
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
        }
    }

    private fun stopRecognizer() {
        listening = false
        val recognizer = speechRecognizer ?: return
        speechRecognizer = null
        try {
            recognizer.cancel()
        } catch (_: Exception) {
        }
        try {
            recognizer.destroy()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "VoiceSearch"
    }
}
