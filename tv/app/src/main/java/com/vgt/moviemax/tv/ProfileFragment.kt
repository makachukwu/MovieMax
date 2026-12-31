package com.vgt.moviemax.tv

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.ImageCardView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

class ProfileFragment : Fragment() {

    interface Host {
        fun onProfileReady(fragment: ProfileFragment)
    }

    private var avatarView: ImageView? = null
    private var avatarPlaceholder: ImageView? = null
    private var continueGrid: VerticalGridView? = null
    private var continueObjectAdapter: ArrayObjectAdapter? = null
    private var loadingView: ProgressBar? = null
    private val continueItems = mutableListOf<Movie>()
    private var continueColumnCount = 3

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? = inflater.inflate(R.layout.fragment_profile, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        avatarView = view.findViewById(R.id.profile_avatar)
        avatarPlaceholder = view.findViewById(R.id.profile_avatar_placeholder)
        continueGrid = view.findViewById(R.id.profile_continue_grid)
        loadingView = view.findViewById(R.id.profile_loading)
        setupContinueGrid(continueGrid)

        view.findViewById<View>(R.id.profile_subscription_card)?.visibility = View.GONE
        view.findViewById<View>(R.id.profile_sign_out_action)?.visibility = View.GONE
        view.findViewById<View>(R.id.profile_primary_action)?.setOnClickListener {
            showChangeNameDialog()
        }
        view.findViewById<View>(R.id.profile_tmdb_key_action)?.setOnClickListener {
            showTmdbKeyDialog()
        }
        (activity as? Host)?.onProfileReady(this)
        loadProfile()
    }

    override fun onDestroyView() {
        continueGrid = null
        continueObjectAdapter = null
        super.onDestroyView()
    }

    fun requestContentFocus() {
        val targetId = if (!TmdbBrowseClient.isConfigured()) {
            R.id.profile_tmdb_key_action
        } else {
            R.id.profile_primary_action
        }
        view?.findViewById<View>(targetId)?.requestFocus()
    }

    private fun setupContinueGrid(grid: VerticalGridView?) {
        if (grid == null) return
        continueColumnCount = resources.getInteger(R.integer.detail_related_columns)
        val spacing = resources.getDimensionPixelSize(R.dimen.category_card_spacing)
        val presenter = CardPresenter(
            forCategoryGrid = true,
            gridColumnCount = continueColumnCount,
        )
        continueObjectAdapter = ArrayObjectAdapter(presenter).also { objectAdapter ->
            val bridgeAdapter = ItemBridgeAdapter(objectAdapter)
            bridgeAdapter.setAdapterListener(ContinueGridAdapterListener())
            grid.adapter = bridgeAdapter
        }
        grid.configureForTvVerticalGrid(
            columns = continueColumnCount,
            spacing = spacing,
            prefetchRows = 4,
        )
        grid.id = R.id.profile_continue_grid
        grid.setOnKeyInterceptListener(ContinueGridKeyInterceptListener())
    }

    private inner class ContinueGridKeyInterceptListener : BaseGridView.OnKeyInterceptListener {
        override fun onInterceptKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return false
            val grid = continueGrid ?: return false
            return when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> handleContinueGridLeft(grid)
                KeyEvent.KEYCODE_DPAD_UP -> handleContinueGridUp(grid)
                else -> false
            }
        }
    }

    private inner class ContinueGridAdapterListener : ItemBridgeAdapter.AdapterListener() {
        override fun onBind(viewHolder: ItemBridgeAdapter.ViewHolder) {
            val position = viewHolder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) return
            val movie = continueObjectAdapter?.get(position) as? Movie ?: return
            bindTvActivation(viewHolder.itemView) {
                openContinueDetail(movie, viewHolder.itemView)
            }
            bindContinueGridFocus(viewHolder.itemView, position)
        }
    }

    private fun handleContinueGridLeft(grid: VerticalGridView): Boolean {
        return false
    }

    private fun handleContinueGridUp(grid: VerticalGridView): Boolean {
        val position = grid.focusedAdapterPosition().takeIf { it != RecyclerView.NO_POSITION }
            ?: grid.selectedPosition
        if (position == RecyclerView.NO_POSITION || position >= continueColumnCount) {
            return false
        }
        return focusActionsFromGrid()
    }

    private fun focusActionsFromGrid(): Boolean {
        val root = view ?: return false
        val targetId = if (!TmdbBrowseClient.isConfigured()) {
            R.id.profile_tmdb_key_action
        } else {
            R.id.profile_primary_action
        }
        return root.findViewById<View>(targetId)?.requestFocus() == true
    }

    private fun sidebarFocusTargetId(): Int =
        if (!TmdbBrowseClient.isConfigured()) R.id.profile_tmdb_key_action else R.id.profile_primary_action

    private fun loadProfile() {
        val root = view ?: return
        loadingView?.visibility = View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launch {
            val context = requireContext()
            val name = LocalContentStore.profileName(context)
            val myList = LocalContentStore.fetchMyList(context)
            val continueWatching = LocalContentStore.fetchContinueWatching(context)
            if (view == null) return@launch
            bindLocalProfile(root, name, myList.size, continueWatching)
            loadingView?.visibility = View.GONE
        }
    }

    private fun bindLocalProfile(
        root: View,
        profileName: String,
        myListCount: Int,
        continueWatching: List<Movie>,
    ) {
        root.findViewById<TextView>(R.id.profile_name)?.text = profileName
        root.findViewById<TextView>(R.id.profile_email)?.text =
            getString(R.string.profile_local_email)
        root.findViewById<TextView>(R.id.profile_status)?.text =
            getString(R.string.profile_local_message)
        root.findViewById<TextView>(R.id.profile_my_list_count)?.text = myListCount.toString()
        root.findViewById<TextView>(R.id.profile_continue_count)?.text =
            continueWatching.size.toString()
        root.findViewById<TextView>(R.id.profile_stats_summary)?.text =
            getString(R.string.profile_stats_summary, myListCount, continueWatching.size)
        root.findViewById<TextView>(R.id.profile_primary_action_label)?.text =
            getString(R.string.profile_change_name)
        root.findViewById<TextView>(R.id.profile_tmdb_key_state)?.text = getString(
            if (TmdbBrowseClient.isConfigured()) {
                R.string.profile_tmdb_key_set
            } else {
                R.string.profile_tmdb_key_not_set
            }
        )
        root.findViewById<View>(R.id.profile_sign_out_action)?.visibility = View.GONE
        root.findViewById<View>(R.id.profile_subscription_card)?.visibility = View.GONE

        avatarPlaceholder?.visibility = View.VISIBLE
        avatarView?.setImageDrawable(null)

        applyContinueItems(continueWatching)
        val emptyView = root.findViewById<TextView>(R.id.profile_continue_empty)
        if (continueWatching.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            continueGrid?.visibility = View.GONE
        } else {
            emptyView.visibility = View.GONE
            continueGrid?.visibility = View.VISIBLE
        }
    }

    private fun showChangeNameDialog() {
        val context = context ?: return
        val input = EditText(context).apply {
            setText(LocalContentStore.profileName(context))
            setSelection(text.length)
            setSingleLine(true)
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(context).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(context, R.style.Theme_MovieMax_AlertDialog)
            .setTitle(R.string.profile_change_name)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text?.toString().orEmpty()
                if (LocalContentStore.setProfileName(context, name)) {
                    dialog.dismiss()
                    loadProfile()
                } else {
                    input.error = getString(R.string.profile_name_required)
                }
            }
        }
        dialog.show()
    }

    private fun showTmdbKeyDialog() {
        val context = context ?: return
        val input = EditText(context).apply {
            setText(TmdbKeyStore.savedKey(context))
            setSelection(text.length)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(R.string.profile_tmdb_key_hint)
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(context).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        val builder = AlertDialog.Builder(context, R.style.Theme_MovieMax_AlertDialog)
            .setTitle(R.string.profile_tmdb_key_title)
            .setMessage(R.string.profile_tmdb_key_message)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.profile_tmdb_key_save, null)
        val hasSavedKey = TmdbKeyStore.hasSavedKey(context)
        if (hasSavedKey) {
            builder.setNeutralButton(R.string.profile_tmdb_key_clear, null)
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = input.text?.toString().orEmpty().trim()
                if (key.isEmpty()) {
                    input.error = getString(R.string.profile_tmdb_key_required)
                } else {
                    TmdbKeyStore.save(context, key)
                    HomeContentManager.clearHomeCache(context)
                    dialog.dismiss()
                    activity?.recreate()
                }
            }
            if (hasSavedKey) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    TmdbKeyStore.clear(context)
                    HomeContentManager.clearHomeCache(context)
                    dialog.dismiss()
                    activity?.recreate()
                }
            }
        }
        dialog.show()
    }

    private fun applyContinueItems(items: List<Movie>) {
        val nextIds = items.map { it.id }
        if (nextIds == continueItems.map { it.id }) return

        val grid = continueGrid
        val objectAdapter = continueObjectAdapter
        val anchor = grid?.captureScrollAnchor()
        val focusedPosition = grid?.focusedAdapterPosition()?.takeIf { it != RecyclerView.NO_POSITION }
            ?: grid?.selectedPosition?.takeIf { it != RecyclerView.NO_POSITION }
            ?: RecyclerView.NO_POSITION

        continueItems.clear()
        continueItems.addAll(items)
        objectAdapter?.clear()
        items.forEach { objectAdapter?.add(it) }

        grid?.post {
            when {
                focusedPosition != RecyclerView.NO_POSITION && focusedPosition < items.size -> {
                    grid.selectedPosition = focusedPosition
                    (grid.layoutManager as? androidx.recyclerview.widget.GridLayoutManager)
                        ?.scrollToPositionWithOffset(focusedPosition, 0)
                }
                else -> grid.restoreScrollAnchor(anchor)
            }
        }
    }

    private fun openContinueDetail(movie: Movie, cardView: View?) {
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

    private fun bindTvActivation(view: View, onActivate: () -> Unit) {
        view.setOnClickListener { onActivate() }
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

    private fun bindContinueGridFocus(cardView: View, position: Int) {
        if (position < continueColumnCount) {
            cardView.nextFocusUpId = sidebarFocusTargetId()
        } else {
            cardView.nextFocusUpId = View.NO_ID
        }
    }

    private fun findCardImageView(view: View?): ImageCardView? {
        if (view == null) return null
        if (view is ImageCardView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findCardImageView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
