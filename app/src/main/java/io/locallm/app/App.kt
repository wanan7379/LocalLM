package io.locallm.app

import android.app.Application
import android.content.Context

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        private lateinit var instance: App

        val ctx: Context
            get() = instance.applicationContext
    }
}
