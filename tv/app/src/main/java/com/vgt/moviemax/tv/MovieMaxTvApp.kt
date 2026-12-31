package com.vgt.moviemax.tv

import android.app.Application

class MovieMaxTvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        SheguSealer.warmUp()
    }

    companion object {
        @Volatile
        lateinit var instance: MovieMaxTvApp
            private set
    }
}
