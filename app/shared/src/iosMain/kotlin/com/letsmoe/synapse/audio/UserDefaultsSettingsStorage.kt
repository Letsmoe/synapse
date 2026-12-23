package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.SettingsStorage
import platform.Foundation.NSUserDefaults

class UserDefaultsSettingsStorage(
    private val userDefaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
) : SettingsStorage {
    override fun getString(key: String): String? {
        return userDefaults.stringForKey(key)
    }

    override fun putString(key: String, value: String) {
        userDefaults.setObject(value, forKey = key)
    }
}
