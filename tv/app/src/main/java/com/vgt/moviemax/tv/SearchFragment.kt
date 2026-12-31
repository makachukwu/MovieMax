package com.vgt.moviemax.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SearchFragment : Fragment() {

    private val query = StringBuilder()
    private val resultsAdapter = ArrayObjectAdapter(
        CardPresenter(
            forCategoryGrid = true,
            gridColumnCount = SEARCH_COLUMNS,
            useLandscapeAspect = true,
            showCardInfo = true,
            alwaysShowCardInfo = true,
        ),
    )
    private val keyboardKeys = buildKeyboardKeys()
    private var filteredSuggestions = emptyList<String>()
    private var popularSuggestions = emptyList<String>()

    private var queryDisplay: TextView? = null
    private var statusView: TextView? = null
    private var resultsGrid: RecyclerView? = null
    private var keyboardView: RecyclerView? = null
    private var suggestionsView: RecyclerView? = null
    private var voiceButton: TextView? = null
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    private var lastSearchQuery = ""
    private var lastSuggestQuery = ""
    private var playFirstResult = false
    private val voiceSearch = VoiceSearchHelper(
        host = this,
        promptRes = R.string.search_voice_prompt,
        onTranscript = { spoken ->
            val cleaned = VoiceQueryNormalizer.normalize(spoken).take(MAX_QUERY_LENGTH)
            if (cleaned.isNotBlank()) applySuggestion(cleaned)
        },
        onListening = { showStatus(getString(R.string.search_voice_listening)) },
        onIdle = {
            if (query.toString().trim().length < MIN_QUERY_LENGTH) updateQueryUi()
        },
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? = inflater.inflate(R.layout.fragment_search, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        queryDisplay = view.findViewById(R.id.search_query_display)
        statusView = view.findViewById(R.id.search_status)
        resultsGrid = view.findViewById(R.id.search_results_grid)
        keyboardView = view.findViewById(R.id.search_keyboard)
        suggestionsView = view.findViewById(R.id.search_suggestions)
        voiceButton = view.findViewById(R.id.search_voice)

        view.findViewById<View>(R.id.search_back)?.setOnClickListener {
            requireActivity().finish()
        }
        bindTvActivation(view.findViewById(R.id.search_back)) {
            requireActivity().finish()
        }

        setupVoiceButton()
        setupKeyboard()
        setupSuggestions()
        setupResultsGrid()
        loadSuggestions()
        applySearchIntent(requireActivity().intent, fromArguments = true)
    }

    override fun onDestroyView() {
        voiceSearch.stop()
        searchJob?.cancel()
        suggestJob?.cancel()
        queryDisplay = null
        statusView = null
        resultsGrid = null
        keyboardView = null
        suggestionsView = null
        voiceButton = null
        super.onDestroyView()
    }

    /** Called from [SearchActivity] when the remote mic / Assistant key is pressed. */
    fun startVoiceSearch() {
        if (!isAdded || view == null) return
        voiceSearch.start()
    }

    fun applySearchIntent(intent: Intent?, fromArguments: Boolean = false) {
        if (!isAdded || view == null) return
        val extras = if (fromArguments) arguments else SearchActivity.extrasBundle(intent ?: return)
        val incomingQuery = extras?.getString(SearchActivity.EXTRA_QUERY)
            ?: SearchActivity.queryFromIntent(intent ?: requireActivity().intent)
        playFirstResult = extras?.getBoolean(SearchActivity.EXTRA_PLAY_FIRST, false) == true ||
            SearchActivity.isPlayFromSearch(intent ?: requireActivity().intent)
        if (!incomingQuery.isNullOrBlank()) {
            applySuggestion(incomingQuery.take(MAX_QUERY_LENGTH))
        } else {
            updateQueryUi()
        }
        if (extras?.getBoolean(SearchActivity.EXTRA_START_VOICE, false) == true ||
            SearchActivity.shouldStartVoice(intent ?: requireActivity().intent)
        ) {
            view?.post { voiceSearch.start() }
        }
    }

    /** USB / Bluetooth / TV keyboard typing — skip the on-screen letter pad. */
    fun onHardwareKeyEvent(event: KeyEvent): Boolean {
        if (!isAdded || view == null) return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_MULTIPLE) {
            return false
        }
        if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed || event.isFunctionPressed) {
            return false
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
                deleteLastChar()
                return true
            }
            KeyEvent.KEYCODE_SPACE -> {
                appendChar(' ')
                return true
            }
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_SEARCH,
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_B -> return false
        }
        val typed = if (event.action == KeyEvent.ACTION_MULTIPLE) {
            event.characters.orEmpty()
        } else {
            val code = event.unicodeChar
            if (code == 0 || Character.isISOControl(code)) {
                charFromKeyCode(event)?.toString().orEmpty()
            } else {
                code.toChar().toString()
            }
        }
        if (typed.isEmpty()) return false
        var handled = false
        for (ch in typed) {
            if (ch.isLetterOrDigit() || ch in " .-'&:") {
                appendChar(if (ch.isLetter()) ch.lowercaseChar() else ch)
                handled = true
            }
        }
        return handled
    }

    private fun charFromKeyCode(event: KeyEvent): Char? {
        val code = event.keyCode
        if (code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            val letter = 'a' + (code - KeyEvent.KEYCODE_A)
            return if (event.isShiftPressed) letter.uppercaseChar() else letter
        }
        if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            return '0' + (code - KeyEvent.KEYCODE_0)
        }
        if (code in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) {
            return '0' + (code - KeyEvent.KEYCODE_NUMPAD_0)
        }
        return null
    }

    private fun setupVoiceButton() {
        val button = voiceButton ?: return
        val mic = androidx.core.content.ContextCompat.getDrawable(requireContext(), R.drawable.ic_mic)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(mic, null, null, null)
        button.setOnClickListener { startVoiceSearch() }
        button.visibility = View.VISIBLE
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

    private fun setupSuggestions() {
        suggestionsView?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = SuggestionAdapter()
            itemAnimator = null
        }
    }

    private fun setupResultsGrid() {
        val grid = resultsGrid ?: return
        val spacing = resources.getDimensionPixelSize(R.dimen.category_card_spacing)
        grid.adapter = ItemBridgeAdapter(resultsAdapter).also { bridge ->
            bridge.setAdapterListener(ResultsAdapterListener())
        }
        grid.configureForTvGrid(
            columns = SEARCH_COLUMNS,
            spacing = spacing,
            prefetchRows = 3,
        )
    }

    private fun loadSuggestions() {
        val defaults = resources.getStringArray(R.array.search_suggestions).toList()
        popularSuggestions = defaults
        filteredSuggestions = defaults
        suggestionsView?.adapter?.notifyDataSetChanged()

        viewLifecycleOwner.lifecycleScope.launch {
            val popular = HomeContentManager.fetchPopularSearches()
            if (!isAdded) return@launch
            if (popular.isNotEmpty()) {
                popularSuggestions = popular
            }
            if (query.toString().isBlank()) {
                filteredSuggestions = popularSuggestions
                suggestionsView?.adapter?.notifyDataSetChanged()
            }
        }
        scheduleSuggestFetch()
    }

    private fun updateQueryUi() {
        val text = query.toString()
        queryDisplay?.text = text
        scheduleSuggestFetch()
        runSearch(text)
    }

    private fun scheduleSuggestFetch() {
        val text = query.toString().trim()
        suggestJob?.cancel()
        if (text.isBlank()) {
            lastSuggestQuery = ""
            filteredSuggestions = popularSuggestions
            suggestionsView?.adapter?.notifyDataSetChanged()
            return
        }
        if (text.length < MIN_QUERY_LENGTH) {
            filteredSuggestions = emptyList()
            suggestionsView?.adapter?.notifyDataSetChanged()
            return
        }
        suggestJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(SUGGEST_DEBOUNCE_MS)
            if (text == lastSuggestQuery && filteredSuggestions.isNotEmpty()) return@launch
            val suggestions = HomeContentManager.fetchSearchSuggestions(text)
            if (!isAdded) return@launch
            // Ignore stale responses if the query moved on.
            if (query.toString().trim() != text) return@launch
            lastSuggestQuery = text
            filteredSuggestions = suggestions
            suggestionsView?.adapter?.notifyDataSetChanged()
        }
    }

    private fun applySuggestion(value: String) {
        query.clear()
        query.append(value)
        updateQueryUi()
        resultsGrid?.post { focusFirstResult() }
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

    private fun runSearch(rawQuery: String) {
        val cleanQuery = rawQuery.trim()
        if (cleanQuery == lastSearchQuery && resultsAdapter.size() > 0) return

        searchJob?.cancel()
        if (cleanQuery.length < MIN_QUERY_LENGTH) {
            lastSearchQuery = cleanQuery
            resultsAdapter.clear()
            showStatus(getString(R.string.search_type_to_begin))
            return
        }

        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            if (query.toString().trim() != cleanQuery) return@launch
            if (cleanQuery == lastSearchQuery && resultsAdapter.size() > 0) return@launch
            lastSearchQuery = cleanQuery
            val hadResults = resultsAdapter.size() > 0
            if (!hadResults) {
                showStatus(getString(R.string.search))
            }
            val results = HomeContentManager.searchMovies(cleanQuery)
            if (query.toString().trim() != cleanQuery) return@launch
            resultsAdapter.clear()
            if (results.isEmpty()) {
                showStatus(getString(R.string.search_no_results))
            } else {
                results.forEach { resultsAdapter.add(it) }
                showResults()
                if (playFirstResult) {
                    playFirstResult = false
                    val first = results.firstOrNull() ?: return@launch
                    val card = resultsGrid ?: return@launch
                    card.post { openResult(first, card) }
                }
            }
        }
    }

    private fun showStatus(message: String) {
        statusView?.apply {
            text = message
            visibility = View.VISIBLE
        }
        resultsGrid?.visibility = View.GONE
    }

    private fun showResults() {
        statusView?.visibility = View.GONE
        resultsGrid?.visibility = View.VISIBLE
    }

    private fun focusFirstResult() {
        val grid = resultsGrid ?: return
        if (resultsAdapter.size() == 0) return
        grid.post {
            grid.scrollToPosition(0)
            grid.post {
                grid.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }
        }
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

    private inner class ResultsAdapterListener : ItemBridgeAdapter.AdapterListener() {
        override fun onBind(viewHolder: ItemBridgeAdapter.ViewHolder) {
            viewHolder.itemView.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP &&
                    (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    val position = viewHolder.bindingAdapterPosition
                    if (position != RecyclerView.NO_POSITION) {
                        openResult(resultsAdapter.get(position) as Movie, viewHolder.itemView)
                    }
                    return@setOnKeyListener true
                }
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    val column = viewHolder.bindingAdapterPosition
                    if (column != RecyclerView.NO_POSITION && column % SEARCH_COLUMNS == 0) {
                        suggestionsView?.let { list ->
                            if (filteredSuggestions.isNotEmpty()) {
                                list.requestFocus()
                                list.getChildAt(0)?.requestFocus()
                                return@setOnKeyListener true
                            }
                        }
                        keyboardView?.requestFocus()
                        keyboardView?.getChildAt(0)?.requestFocus()
                        return@setOnKeyListener true
                    }
                }
                false
            }
            viewHolder.itemView.setOnClickListener {
                val position = viewHolder.bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    openResult(resultsAdapter.get(position) as Movie, viewHolder.itemView)
                }
            }
        }
    }

    private fun openResult(movie: Movie, cardView: View) {
        val intent = Intent(requireContext(), DetailsActivity::class.java)
        intent.putExtra(DetailsActivity.MOVIE, movie)
        val imageView = findCardImageView(cardView)?.mainImageView
        val bundle = if (imageView != null) {
            ActivityOptionsCompat.makeSceneTransitionAnimation(
                requireActivity(),
                imageView,
                DetailsActivity.SHARED_ELEMENT_NAME,
            ).toBundle()
        } else {
            null
        }
        startActivity(intent, bundle)
    }

    private fun findCardImageView(view: View): ImageCardView? {
        if (view is ImageCardView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findCardImageView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private inner class KeyboardAdapter : RecyclerView.Adapter<KeyboardAdapter.KeyViewHolder>() {
        override fun getItemCount(): Int = keyboardKeys.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): KeyViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_key, parent, false)
            return KeyViewHolder(view)
        }

        override fun onBindViewHolder(holder: KeyViewHolder, position: Int) {
            val key = keyboardKeys[position]
            holder.label.text = when (key.type) {
                KeyType.SPACE -> getString(R.string.search_space)
                KeyType.DELETE -> getString(R.string.search_delete)
                KeyType.CHAR -> key.label
            }
            holder.label.nextFocusRightId = R.id.search_results_grid
            holder.label.setOnClickListener { handleKey(key) }
            bindTvActivation(holder.label) { handleKey(key) }
        }

        inner class KeyViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.search_key_label)
        }
    }

    private inner class SuggestionAdapter : RecyclerView.Adapter<SuggestionAdapter.SuggestionViewHolder>() {
        override fun getItemCount(): Int = filteredSuggestions.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SuggestionViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_suggestion, parent, false)
            return SuggestionViewHolder(view)
        }

        override fun onBindViewHolder(holder: SuggestionViewHolder, position: Int) {
            val suggestion = filteredSuggestions[position]
            holder.label.text = suggestion
            holder.label.nextFocusRightId = R.id.search_results_grid
            holder.label.setOnClickListener { applySuggestion(suggestion) }
            bindTvActivation(holder.label) { applySuggestion(suggestion) }
        }

        inner class SuggestionViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val label: TextView = view.findViewById(R.id.search_suggestion_label)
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
        private const val SEARCH_COLUMNS = 3
        private const val MIN_QUERY_LENGTH = 2
        private const val MAX_QUERY_LENGTH = 48
        private const val SEARCH_DEBOUNCE_MS = 350L
        private const val SUGGEST_DEBOUNCE_MS = 300L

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
