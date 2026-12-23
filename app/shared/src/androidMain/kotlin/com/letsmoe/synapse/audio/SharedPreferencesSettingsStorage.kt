package com.letsmoe.synapse.audio

import android.content.Context
import com.letsmoe.synapse.game.SettingsStorage

private const val PREFERENCES_NAME = "synapse.settings"

class SharedPreferencesSettingsStorage(context: Context) : SettingsStorage {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun getString(key: String): String? {
        return preferences.getString(key, null)
    }

    override fun putString(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }
}
