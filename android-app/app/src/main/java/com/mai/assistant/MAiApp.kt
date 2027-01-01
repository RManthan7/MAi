package com.mai.assistant

import android.app.Application
import com.mai.assistant.data.NotesDatabase
import com.mai.assistant.data.SettingsStore

class MAiApp : Application() {
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var database: NotesDatabase
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        database = NotesDatabase(this)
    }
}
