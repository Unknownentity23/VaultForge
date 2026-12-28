package com.vaultforge.app.data

import android.content.Context

data class WatchProgress(
    val positionMs: Long,
    val durationMs: Long,
    val lastWatchedAt: Long
) {
    val fraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val isInProgress: Boolean
        get() = positionMs > 3_000L && durationMs > 0L && fraction < 0.95f
}

class VaultPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("vaultforge_prefs", Context.MODE_PRIVATE)

    var vaultFolders: Set<String>
        get() = prefs.getStringSet("vault_folders", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet("vault_folders", value).apply()

    var myList: Set<String>
        get() = prefs.getStringSet("my_list", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet("my_list", value).apply()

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

    fun isInMyList(videoPath: String): Boolean = videoPath in myList

    fun toggleMyList(videoPath: String): Boolean {
        val updated = myList.toMutableSet()
        val added = if (videoPath in updated) {
            updated.remove(videoPath)
            false
        } else {
            updated.add(videoPath)
            true
        }
        myList = updated
        return added
    }

    fun getWatchProgress(videoPath: String): WatchProgress {
        val key = videoPath.hashCode()
        return WatchProgress(
            positionMs = prefs.getLong("pos_$key", 0L),
            durationMs = prefs.getLong("dur_$key", 0L),
            lastWatchedAt = prefs.getLong("wat_$key", 0L)
        )
    }

    fun getResumePosition(videoPath: String): Long = getWatchProgress(videoPath).positionMs

    fun saveWatchProgress(videoPath: String, positionMs: Long, durationMs: Long) {
        val key = videoPath.hashCode()
        val completed = durationMs > 0L && positionMs >= (durationMs - 5_000L).coerceAtLeast((durationMs * 0.95).toLong())
        prefs.edit()
            .putLong("pos_$key", if (completed) 0L else positionMs.coerceAtLeast(0L))
            .putLong("dur_$key", durationMs.coerceAtLeast(0L))
            .putLong("wat_$key", if (completed) 0L else System.currentTimeMillis())
            .apply()
    }

    fun clearWatchProgress(videoPath: String) {
        val key = videoPath.hashCode()
        prefs.edit()
            .remove("pos_$key")
            .remove("wat_$key")
            .apply()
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
