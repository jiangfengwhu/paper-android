package com.example

import android.app.Application
import android.content.Context

class InkPaperApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        @Volatile
        private var instance: InkPaperApplication? = null

        internal fun requireAppContext(): Context {
            return checkNotNull(instance) {
                "InkPaperApplication is not initialized"
            }
        }
    }
}
