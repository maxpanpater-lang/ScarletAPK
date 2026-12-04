package de.maxgraue.scarlettrecorder.audio

import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Bounded queue. Fail visibly rather than grow without limit or silently drop audio. */
class PcmWriteQueue(
    private val write: (ShortArray) -> Unit,
    private val finish: () -> Unit,
    capacity: Int = 32
) : AutoCloseable {
    constructor(writer: WavWriter) : this({ writer.writePcm16(it) }, { writer.close() })

    private val queue = LinkedBlockingQueue<ShortArray>(capacity)
    private val failure = AtomicReference<Throwable?>()
    @Volatile private var closed = false
    private val worker = Thread({
        try {
            while (!closed || queue.isNotEmpty()) {
                val chunk = queue.poll(40, TimeUnit.MILLISECONDS) ?: continue
                write(chunk)
            }
        } catch (error: Exception) {
            failure.compareAndSet(null, error)
            queue.clear()
        } finally {
            try { finish() } catch (error: Exception) { failure.compareAndSet(null, error) }
        }
    }, "scarlett-wav-writer")

    init { worker.start() }

    fun checkFailure() {
        failure.get()?.let { throw IOException(it.message ?: "WAV write failed", it) }
    }

    fun offer(samples: ShortArray, count: Int) {
        checkFailure()
        check(!closed)
        if (count > 0 && !queue.offer(samples.copyOf(count))) {
            throw IOException("Storage too slow; recording stopped to avoid missing audio")
        }
    }

    override fun close() {
        closed = true
        worker.join(8000)
        if (worker.isAlive) throw IOException("Storage did not finish in time; check recordings later")
        checkFailure()
    }
}
