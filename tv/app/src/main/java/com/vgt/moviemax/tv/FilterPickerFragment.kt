package com.vgt.moviemax.tv

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.VerticalGridView

class FilterPickerFragment : DialogFragment() {

    private var onPick: ((String) -> Unit)? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return Dialog(requireContext(), R.style.Theme_MovieMax_FilterDialog).apply {
            window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_filter_picker, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = arguments ?: return
        val type = args.getString(ARG_TYPE) ?: return
        val options = args.getStringArrayList(ARG_OPTIONS) ?: arrayListOf()
        val selected = args.getString(ARG_SELECTED).orEmpty()
        val filterType = CategoryBrowseFragment.FilterType.valueOf(type)

        view.findViewById<TextView>(R.id.filter_picker_title).text = when (filterType) {
            CategoryBrowseFragment.FilterType.YEAR -> getString(R.string.filter_year)
            CategoryBrowseFragment.FilterType.GENRE -> getString(R.string.filter_genre)
            CategoryBrowseFragment.FilterType.COUNTRY -> getString(R.string.filter_country)
        }

        val adapter = ArrayObjectAdapter(FilterOptionPresenter(selected) { option ->
            onPick?.invoke(option.label)
            dismiss()
        })
        for (option in options) {
            adapter.add(FilterOption(option))
        }

        view.findViewById<VerticalGridView>(R.id.filter_picker_list).apply {
            this.adapter = ItemBridgeAdapter(adapter)
            requestFocus()
        }
    }

    data class FilterOption(val label: String)

    private class FilterOptionPresenter(
        private val selected: String,
        private val onPick: (FilterOption) -> Unit,
    ) : Presenter() {
        override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_filter_option, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
            val option = item as FilterOption
            val label = viewHolder.view.findViewById<TextView>(R.id.filter_option_label)
            val check = viewHolder.view.findViewById<TextView>(R.id.filter_option_check)
            label.text = option.label
            val isSelected = option.label == selected ||
                (selected.isBlank() && option.label == CategoryFilterOptions.ALL)
            check.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            viewHolder.view.isSelected = isSelected
            viewHolder.view.setOnClickListener { onPick(option) }
        }

        override fun onUnbindViewHolder(viewHolder: ViewHolder) {
            viewHolder.view.setOnClickListener(null)
        }
    }

    companion object {
        private const val TAG = "FilterPickerFragment"
        private const val ARG_TYPE = "type"
        private const val ARG_OPTIONS = "options"
        private const val ARG_SELECTED = "selected"

        fun show(
            fragmentManager: FragmentManager,
            type: CategoryBrowseFragment.FilterType,
            options: List<String>,
            selected: String,
            onSelected: (String) -> Unit,
        ) {
            if (fragmentManager.findFragmentByTag(TAG) != null) return
            FilterPickerFragment().apply {
                onPick = onSelected
                arguments = Bundle().apply {
                    putString(ARG_TYPE, type.name)
                    putStringArrayList(ARG_OPTIONS, ArrayList(options))
                    putString(ARG_SELECTED, selected)
                }
            }.show(fragmentManager, TAG)
        }
    }
}
