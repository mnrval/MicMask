package com.taocrypt.micmask.inject

import com.taocrypt.micmask.MonQueue
import com.taocrypt.micmask.PlayoutAligner

/** A single mixer-thread FIFO. A short AudioTrack write must not discard the rest of a syllable.
 * Only accepted frames belong to the echo reference. Never wait for the speaker on the capture thread. */
internal class MonitorOutput(
    private val queue: MonQueue,
    private val align: PlayoutAligner,
    capacity: Int,
) {
    private val samples = ShortArray(capacity)
    private var start = 0
    var pending = 0
        private set
    var partialWrites = 0L
        private set
    var dropped = 0L
        private set

    fun reset() {
        start = 0
        pending = 0
        partialWrites = 0
        dropped = 0
        queue.reset()
        align.reset()
    }

    // The two spans of a wrapping ring require at most two nonblocking writes per mixer tick.
    inline fun offer(pcm: ShortArray, n: Int, head: Long, underrun: Boolean,
                     write: (ShortArray, Int, Int) -> Int): Boolean {
        val queued = if (head < 0) -1L else (align.written - head).coerceAtLeast(0L) + pending
        queue.plan(queued, underrun, n, headMoving = head > 0)
        val offset = queue.skip.coerceIn(0, n)
        val count = n - offset
        val pad = minOf(queue.prefill, (samples.size - pending - count).coerceAtLeast(0))
        if (pad > 0) enqueue(null, 0, pad)
        if (count <= samples.size - pending) enqueue(pcm, offset, count)
        else dropped += count // a stalled local device must not back up the outgoing voice
        repeat(2) {
            if (pending == 0) return true
            val span = minOf(samples.size - start, pending)
            val written = write(samples, start, span)
            if (written !in 0..span) return false
            if (written > 0) {
                align.write(samples, start, written)
                start = (start + written) % samples.size
                pending -= written
            }
            if (written < span) {
                partialWrites++
                return true
            }
        }
        return true
    }

    private fun enqueue(src: ShortArray?, offset: Int, count: Int) {
        val at = (start + pending) % samples.size
        val first = minOf(count, samples.size - at)
        if (src == null) {
            samples.fill(0, at, at + first)
            samples.fill(0, 0, count - first)
        } else {
            src.copyInto(samples, at, offset, offset + first)
            if (count > first) src.copyInto(samples, 0, offset + first, offset + count)
        }
        pending += count
    }
}
