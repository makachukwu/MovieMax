package com.vgt.moviemax.tv

import androidx.leanback.widget.AbstractDetailsDescriptionPresenter
import java.util.Locale

class DetailsDescriptionPresenter : AbstractDetailsDescriptionPresenter() {

    override fun onBindDescription(
        viewHolder: AbstractDetailsDescriptionPresenter.ViewHolder,
        item: Any
    ) {
        val movie = item as Movie

        viewHolder.title.text = movie.title
        viewHolder.subtitle.text = movie.displayDetailsMetadata()
        viewHolder.body.text = movie.description
    }

    private fun Movie.displayDetailsMetadata(): String {
        val metadata = mutableListOf<String>()
        releaseDate?.takeIf { it.isNotBlank() }?.let { metadata.add(it.take(4)) }
        durationSeconds?.takeIf { it > 0 }?.let { metadata.add(formatDuration(it)) }
        rating?.takeIf { it > 0.0 }?.let {
            metadata.add(String.format(Locale.US, "IMDb %.1f", it))
        }
        studio?.takeIf { it.isNotBlank() }?.let { metadata.add(it) }
        return metadata.joinToString("  |  ")
    }

    private fun formatDuration(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        return if (hours > 0) {
            "${hours}h ${minutes}m"
        } else {
            "${minutes}m"
        }
    }
}
