package com.vaultforge.app.data

import android.content.Context
import android.media.MediaScannerConnection
import java.io.File

object StealthManager {
    fun ensureNoMediaRecursive(context: Context, folders: Collection<String>): Int {
        var createdCount = 0
        val createdPaths = mutableListOf<String>()

        folders.forEach { path ->
            val root = File(path)
            if (!root.exists() || !root.isDirectory) return@forEach

            root.walkTopDown()
                .onEnter { dir -> dir.canRead() }
                .filter { it.isDirectory }
                .forEach { dir ->
                    val marker = File(dir, ".nomedia")
                    if (!marker.exists()) {
                        runCatching {
                            if (marker.createNewFile()) {
                                createdCount++
                                createdPaths.add(marker.absolutePath)
                            }
                        }
                    }
                }
        }

        if (createdPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(
                context.applicationContext,
                createdPaths.toTypedArray(),
                null,
                null
            )
        }
        return createdCount
    }

    fun getPrivateCapturesDir(videoPath: String): File {
        val parent = File(videoPath).parentFile ?: File("/storage/emulated/0/Download")
        val captureDir = File(parent, ".vault_captures")
        if (!captureDir.exists()) captureDir.mkdirs()
        val noMedia = File(captureDir, ".nomedia")
        if (!noMedia.exists()) runCatching { noMedia.createNewFile() }
        return captureDir
    }
}
