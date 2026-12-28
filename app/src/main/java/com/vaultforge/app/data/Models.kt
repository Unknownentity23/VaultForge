package com.vaultforge.app.data

data class MediaEntry(
    val id: String,
    val videoPath: String,
    val nfoPath: String?,
    val title: String,
    val plot: String,
    val year: String,
    val studio: String,
    val rating: String,
    val performers: List<String>,
    val tags: List<String>,
    val genres: List<String>,
    val posterPath: String?,
    val backdropPath: String?,
    val fileSizeBytes: Long,
    val lastModified: Long
) {
    val allLabels: List<String>
        get() = (genres + tags).distinct()
}

enum class FilterType { ALL, PERFORMER, STUDIO, TAG }
