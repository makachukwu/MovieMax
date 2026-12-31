package com.vgt.moviemax.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class AiFragment : Fragment() {

    private val query = StringBuilder()
    private val keyboardKeys = buildKeyboardKeys()
    private var prompts = emptyList<String>()
    private var recommendations = emptyList<MovieMaxAiClient.Recommendation>()

    private var queryDisplay: TextView? = null
    private var statusView: TextView? = null
    private var loadingView: ProgressBar? = null
    private var promptsView: RecyclerView? = null
    private var keyboardView: RecyclerView? = null
    private var resultsView: RecyclerView? = null
    private var voiceButton: TextView? = null
    private var askButton: TextView? = null

    private var processing = false
    private val voiceSearch = VoiceSearchHelper(
        host = this,
        promptRes = R.string.ai_voice_prompt,
        onTranscript = {
            val cleaned = VoiceQueryNormalizer.normalize(it)
            if (cleaned.isNotBlank()) submitPrompt(cleaned)
        },
        onListening = { statusView?.text = getString(R.string.search_voice_listening) },
        onIdle = { if (query.isBlank() && recommendations.isEmpty()) updateQueryUi() },
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_ai, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        queryDisplay = view.findViewById(R.id.ai_query_display)
        statusView = view.findViewById(R.id.ai_status)
        loadingView = view.findViewById(R.id.ai_loading)
        promptsView = view.findViewById(R.id.ai_prompts)
        keyboardView = view.findViewById(R.id.ai_keyboard)
        resultsView = view.findViewById(R.id.ai_results)
        voiceButton = view.findViewById(R.id.ai_voice)
        askButton = view.findViewById(R.id.ai_ask)

        view.findViewById<View>(R.id.ai_back)?.setOnClickListener { requireActivity().finish() }
        bindTvActivation(view.findViewById(R.id.ai_back)) { requireActivity().finish() }

        val mic = ContextCompat.getDrawable(requireContext(), R.drawable.ic_mic)
        voiceButton?.setCompoundDrawablesRelativeWithIntrinsicBounds(mic, null, null, null)
        voiceButton?.setOnClickListener { startVoicePrompt() }
        askButton?.setOnClickListener { submitTypedPrompt() }
        bindTvActivation(askButton) { submitTypedPrompt() }

        prompts = resources.getStringArray(R.array.ai_prompts).toList()
        promptsView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = PromptAdapter()
            itemAnimator = null
        }
        setupKeyboard()
        resultsView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = RecommendationAdapter()
            itemAnimator = null
        }
        updateQueryUi()
        showWelcomeState()
    }

    override fun onDestroyView() {
        voiceSearch.stop()
        queryDisplay = null
        statusView = null
        loadingView = null
        promptsView = null
        keyboardView = null
        resultsView = null
        voiceButton = null
        askButton = null
        super.onDestroyView()
    }

    fun startVoicePrompt() {
        if (!isAdded || view == null || processing) return
        voiceSearch.start()
    }

    private fun showWelcomeState() {
        statusView?.text = getString(R.string.ai_welcome)
        promptsView?.post {
            promptsView?.getChildAt(0)?.requestFocus()
        }
    }

    private fun submitTypedPrompt() {
        submitPrompt(query.toString())
    }

    private fun submitPrompt(raw: String) {
        val message = raw.trim()
        if (message.isEmpty() || processing) return

        query.clear()
        query.append(message.take(MAX_QUERY_LENGTH))
        updateQueryUi()
        processing = true
        recommendations = emptyList()
        resultsView?.adapter?.notifyDataSetChanged()
        loadingView?.visibility = View.VISIBLE
        statusView?.text = getString(R.string.ai_thinking)

        viewLifecycleOwner.lifecycleScope.launch {
            val appContext = requireContext().applicationContext
            val history = MovieMaxAiClient.watchHistoryContext(appContext)
            val result = MovieMaxAiClient.chat(appContext, message, history)
            if (!isAdded) return@launch
            processing = false
            loadingView?.visibility = View.GONE
            if (result.error != null && result.recommendations.isEmpty()) {
                statusView?.text = result.error
            } else {
                recommendations = result.recommendations
                resultsView?.adapter?.notifyDataSetChanged()
                statusView?.text = result.reply?.takeIf { it.isNotBlank() }
                    ?: if (recommendations.isEmpty()) {
                        getString(R.string.ai_no_results)
                    } else {
                        getString(R.string.ai_results_hint)
                    }
                if (recommendations.isNotEmpty()) {
                    resultsView?.post {
                        resultsView?.getChildAt(0)?.requestFocus()
                    }
                }
            }
        }
    }

    private fun openRecommendation(item: MovieMaxAiClient.Recommendation) {
        startActivity(
            Intent(requireContext(), SearchActivity::class.java)
                .putExtra(SearchActivity.EXTRA_QUERY, item.title),
        )
    }

    private fun setupKeyboard() {
        val grid = keyboardView ?: return
        val layoutManager = GridLayoutManager(requireContext(), KEYBOARD_COLUMNS)
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int = keyboardKeys[position].span
        }
        grid.layoutManager = layoutManager
        grid.adapter = KeyboardAdapter()
        grid.itemAnimator = null
    }

    private fun updateQueryUi() {
        val text = query.toString()
        queryDisplay?.text = text.ifBlank { getString(R.string.ai_query_placeholder) }
        queryDisplay?.alpha = if (text.isBlank()) 0.45f else 1f
    }

    private fun appendChar(char: Char) {
        if (query.length >= MAX_QUERY_LENGTH) return
        query.append(char)
        updateQueryUi()
    }

    private fun deleteLastChar() {
        if (query.isEmpty()) return
        query.deleteCharAt(query.lastIndex)
        updateQueryUi()
    }

    private fun bindTvActivation(view: View?, onActivate: () -> Unit) {
        view ?: return
        view.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_UP &&
                (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                onActivate()
                true
            } else {
                false
            }
        }
    }

    private inner class PromptAdapter : RecyclerView.Adapter<PromptAdapter.Holder>() {
        override fun getItemCount(): Int = prompts.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_suggestion, parent, false)
            return Holder(view)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val prompt = prompts[position]
            holder.label.text = prompt
            holder.label.nextFocusRightId = R.id.ai_results
            holder.label.setOnClickListener { submitPrompt(prompt) }
            bindTvActivation(holder.label) { submitPrompt(prompt) }
        }
        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.search_suggestion_label)
        }
    }

    private inner class RecommendationAdapter : RecyclerView.Adapter<RecommendationAdapter.Holder>() {
        override fun getItemCount(): Int = recommendations.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_ai_recommendation, parent, false)
            return Holder(view)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = recommendations[position]
            holder.title.text = item.title
            holder.reason.text = item.reason
            holder.reason.visibility = if (item.reason.isBlank()) View.GONE else View.VISIBLE
            holder.itemView.nextFocusLeftId = R.id.ai_prompts
            holder.itemView.setOnClickListener { openRecommendation(item) }
            bindTvActivation(holder.itemView) { openRecommendation(item) }
        }
        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.ai_rec_title)
            val reason: TextView = view.findViewById(R.id.ai_rec_reason)
        }
    }

    private inner class KeyboardAdapter : RecyclerView.Adapter<KeyboardAdapter.Holder>() {
        override fun getItemCount(): Int = keyboardKeys.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_key, parent, false)
            return Holder(view)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val key = keyboardKeys[position]
            holder.label.text = when (key.type) {
                KeyType.SPACE -> getString(R.string.search_space)
                KeyType.DELETE -> getString(R.string.search_delete)
                KeyType.CHAR -> key.label
            }
            holder.label.nextFocusRightId = R.id.ai_results
            holder.label.setOnClickListener { handleKey(key) }
            bindTvActivation(holder.label) { handleKey(key) }
        }
        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.search_key_label)
        }
    }

    private fun handleKey(key: SearchKey) {
        when (key.type) {
            KeyType.SPACE -> appendChar(' ')
            KeyType.DELETE -> deleteLastChar()
            KeyType.CHAR -> key.label.firstOrNull()?.let { appendChar(it) }
        }
    }

    private enum class KeyType { CHAR, SPACE, DELETE }

    private data class SearchKey(
        val label: String,
        val type: KeyType,
        val span: Int = 1,
    )

    companion object {
        private const val KEYBOARD_COLUMNS = 6
        private const val MAX_QUERY_LENGTH = 80

        private fun buildKeyboardKeys(): List<SearchKey> {
            val keys = mutableListOf<SearchKey>()
            keys.add(SearchKey("", KeyType.SPACE, span = 5))
            keys.add(SearchKey("", KeyType.DELETE, span = 1))
            ('a'..'z').forEach { keys.add(SearchKey(it.toString(), KeyType.CHAR)) }
            ('0'..'9').forEach { keys.add(SearchKey(it.toString(), KeyType.CHAR)) }
            return keys
        }
    }
}
