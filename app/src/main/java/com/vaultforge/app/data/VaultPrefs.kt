package com.vaultforge.app.data

import android.content.Context

class VaultPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("vaultforge_prefs", Context.MODE_PRIVATE)

    var vaultFolders: Set<String>
        get() = prefs.getStringSet("vault_folders", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet("vault_folders", value).apply()

    var decoyEnabled: Boolean
        get() = prefs.getBoolean("decoy_enabled", false)
        set(value) = prefs.edit().putBoolean("decoy_enabled", value).apply()

    var decoyPin: String
        get() = prefs.getString("decoy_pin", "1337") ?: "1337"
        set(value) = prefs.edit().putString("decoy_pin", value.ifBlank { "1337" }).apply()

    var secureScreenEnabled: Boolean
        get() = prefs.getBoolean("secure_screen", true)
        set(value) = prefs.edit().putBoolean("secure_screen", value).apply()

    var autoNoMediaEnabled: Boolean
        get() = prefs.getBoolean("auto_nomedia", true)
        set(value) = prefs.edit().putBoolean("auto_nomedia", value).apply()

    fun getResumePosition(videoPath: String): Long =
        prefs.getLong("pos_${videoPath.hashCode()}", 0L)

    fun saveResumePosition(videoPath: String, positionMs: Long) {
        prefs.edit().putLong("pos_${videoPath.hashCode()}", positionMs).apply()
    }

    fun addFolder(path: String) {
        val updated = vaultFolders.toMutableSet()
        updated.add(path.trimEnd('/'))
        vaultFolders = updated
    }

    fun removeFolder(path: String) {
        val updated = vaultFolders.toMutableSet()
        updated.remove(path)
        vaultFolders = updated
    }
}
