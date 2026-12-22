package com.taocrypt.micmask.inject

/** Retired tracks may throw or return an error; retry that same span on their published replacement. */
internal inline fun <T : Any> writePcmOnCurrentTrack(initial: T, current: () -> T?, deadTrackError: Int, write: (T) -> Int): Int {
    val result = try { write(initial) } catch (_: IllegalStateException) { deadTrackError }
    if (result >= 0) return result
    val replacement = current() ?: return result
    if (replacement === initial) return result
    return try { write(replacement) } catch (_: IllegalStateException) { deadTrackError }
}

/** A short write consumed only its prefix; retry the remainder, including after track recovery. */
internal inline fun writePcmFully(size: Int, write: (Int, Int) -> Int, recover: () -> Boolean): Int {
    require(size >= 0)
    var offset = 0
    var recovered = false
    while (offset < size) {
        val written = write(offset, size - offset)
        check(written <= size - offset) { "PCM writer exceeded the requested length" }
        if (written > 0) offset += written
        else if (!recovered && recover()) recovered = true
        else return written
    }
    return size
}
