package com.popcorntime.android.data.torrent

/**
 * Index of the file to play among a torrent's files, or -1 if there is none.
 *
 * [wanted] names one episode's file within a season pack, with or without its folders. If it
 * isn't there the answer is -1, as the largest file would be some other episode. When [wanted]
 * is blank, the largest file is the video.
 */
internal fun selectVideoFile(paths: List<String>, sizes: List<Long>, wanted: String): Int {
    if (wanted.isBlank()) {
        return sizes.indices.filter { sizes[it] > 0 }.maxByOrNull { sizes[it] } ?: -1
    }
    val wantedPath = wanted.replace('\\', '/').trimStart('/')
    val exact = paths.indexOfFirst { it == wantedPath || it.endsWith("/$wantedPath") }
    if (exact >= 0) return exact
    val wantedName = wantedPath.substringAfterLast('/')
    return paths.indexOfFirst { it.substringAfterLast('/').equals(wantedName, ignoreCase = true) }
}
