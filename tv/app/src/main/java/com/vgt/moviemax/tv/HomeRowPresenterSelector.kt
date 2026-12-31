package com.vgt.moviemax.tv

import androidx.leanback.widget.Presenter
import androidx.leanback.widget.PresenterSelector

class HomeRowPresenterSelector : PresenterSelector() {

    private val featuredPresenter = FeaturedRowPresenter()
    private val continueWatchingPresenter = ContinueWatchingRowPresenter()
    private val standardPresenter = MovieMaxRowPresenter()

    override fun getPresenter(item: Any?): Presenter {
        return when (item) {
            is FeaturedListRow -> featuredPresenter
            is ContinueWatchingListRow -> continueWatchingPresenter
            else -> standardPresenter
        }
    }

    override fun getPresenters(): Array<Presenter> =
        arrayOf(featuredPresenter, continueWatchingPresenter, standardPresenter)
}
