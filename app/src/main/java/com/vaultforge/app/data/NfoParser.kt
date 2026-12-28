package com.vaultforge.app.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringReader

object NfoParser {
    private val videoExtensions = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "ts", "wmv")
    private val imageExtensions = listOf("jpg", "jpeg", "png", "webp")
    private val bareAmpersand = Regex("&(?!(amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)")

    fun scanFolders(folders: Set<String>): List<MediaEntry> {
        val results = mutableListOf<MediaEntry>()
        val seenPaths = mutableSetOf<String>()

        folders.forEach { rootPath ->
            val root = File(rootPath)
            if (!root.exists() || !root.isDirectory) return@forEach

            root.walkTopDown()
                .onEnter { dir -> !dir.name.startsWith(".") && dir.canRead() }
                .filter { file ->
                    file.isFile &&
                        !file.name.startsWith(".") &&
                        file.extension.lowercase() in videoExtensions
                }
                .forEach { videoFile ->
                    if (!seenPaths.add(videoFile.absolutePath)) return@forEach
                    results.add(buildEntry(videoFile))
                }
        }
        return results.sortedByDescending { it.lastModified }
    }

    private fun buildEntry(videoFile: File): MediaEntry {
        val dir = videoFile.parentFile ?: videoFile
        val baseName = videoFile.nameWithoutExtension

        val nfoFile = findNfo(dir, baseName)
        val parsed = nfoFile?.let { parseNfo(it) }

        val posterPath = findArtwork(
            dir,
            listOf("$baseName-poster", "$baseName-thumb", baseName, "poster", "folder", "cover", "thumb")
        )
        val backdropPath = findArtwork(
            dir,
            listOf("$baseName-fanart", "$baseName-backdrop", "fanart", "backdrop", "landscape")
        )

        return MediaEntry(
            id = videoFile.absolutePath,
            videoPath = videoFile.absolutePath,
            nfoPath = nfoFile?.absolutePath,
            title = parsed?.title?.takeIf { it.isNotBlank() } ?: baseName.replace('.', ' ').replace('_', ' '),
            plot = parsed?.plot.orEmpty(),
            year = parsed?.year.orEmpty(),
            studio = parsed?.studio.orEmpty(),
            rating = parsed?.rating.orEmpty(),
            performers = parsed?.performers.orEmpty().distinct(),
            tags = parsed?.tags.orEmpty().distinct(),
            genres = parsed?.genres.orEmpty().distinct(),
            posterPath = posterPath,
            backdropPath = backdropPath ?: posterPath,
            fileSizeBytes = videoFile.length(),
            lastModified = videoFile.lastModified()
        )
    }

    private fun findNfo(dir: File, baseName: String): File? {
        val exact = File(dir, "$baseName.nfo")
        if (exact.exists()) return exact
        val movieNfo = File(dir, "movie.nfo")
        if (movieNfo.exists()) return movieNfo
        val nfos = dir.listFiles { f -> f.isFile && f.extension.equals("nfo", ignoreCase = true) }
        return if (nfos != null && nfos.size == 1) nfos.first() else null
    }

    private fun findArtwork(dir: File, candidates: List<String>): String? {
        for (stem in candidates) {
            for (ext in imageExtensions) {
                val f = File(dir, "$stem.$ext")
                if (f.exists() && f.length() > 0L) return f.absolutePath
            }
        }
        return null
    }

    private data class ParsedNfo(
        var title: String = "",
        var plot: String = "",
        var year: String = "",
        var studio: String = "",
        var rating: String = "",
        val performers: MutableList<String> = mutableListOf(),
        val tags: MutableList<String> = mutableListOf(),
        val genres: MutableList<String> = mutableListOf()
    )

    private fun parseNfo(file: File): ParsedNfo? = runCatching {
        val raw = file.readText(Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .replace(bareAmpersand, "&amp;")

        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(StringReader(raw))
        }

        val data = ParsedNfo()
        var inActor = false
        var currentTag = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name.lowercase()
                    if (currentTag == "actor" || currentTag == "performer") {
                        inActor = true
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        when {
                            inActor && currentTag == "name" -> data.performers.add(text)
                            currentTag == "performer" -> data.performers.add(text)
                            currentTag == "title" && data.title.isEmpty() -> data.title = text
                            (currentTag == "plot" || currentTag == "outline") && data.plot.isEmpty() -> data.plot = text
                            currentTag == "year" && data.year.isEmpty() -> data.year = text
                            (currentTag == "premiered" || currentTag == "releasedate") && data.year.isEmpty() -> {
                                data.year = text.take(4)
                            }
                            currentTag == "studio" && data.studio.isEmpty() -> data.studio = text
                            (currentTag == "rating" || currentTag == "value") && data.rating.isEmpty() -> data.rating = text
                            currentTag == "tag" -> data.tags.add(text)
                            currentTag == "genre" -> data.genres.add(text)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val endTag = parser.name.lowercase()
                    if (endTag == "actor" || endTag == "performer") inActor = false
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        data
    }.getOrNull()
}
