package de.maxgraue.scarlettrecorder.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only publish a recording after its stream and RIFF header have been finalized. */
class WavWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int
) : AutoCloseable {
    init { require(sampleRate > 0 && channels in 1..2) }
    private val staging = File(file.parentFile, file.name + ".partial")
    private val out = BufferedOutputStream(FileOutputStream(staging), 64 * 1024)
    private var dataBytes = 0L
    private var closed = false
    private var failed = false
    private var bytes = ByteArray(0)
    init {
        try {
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            le(36); out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
            le(16); le(1 or (channels shl 16)); le(sampleRate); le(sampleRate * channels * 2)
            le((channels * 2) or (16 shl 16)); out.write("data".toByteArray(Charsets.US_ASCII)); le(0)
        } catch (failure: Exception) {
            runCatching { out.close() }
            throw failure
        }
    }

    private fun le(value: Int) {
        for (shift in 0..24 step 8) out.write((value ushr shift) and 255)
    }

    fun writePcm16(samples: ShortArray, count: Int = samples.size) {
        check(!closed)
        require(count in 0..samples.size && count % channels == 0)
        val size = Math.multiplyExact(count, 2)
        check(dataBytes + size <= 0xffffffffL - 36) { "WAV size limit reached; saved up to the limit" }
        if (bytes.size < size) bytes = ByteArray(size)
        for (i in 0 until count) {
            val value = samples[i].toInt()
            bytes[2 * i] = value.toByte()
            bytes[2 * i + 1] = (value shr 8).toByte()
        }
        try {
            out.write(bytes, 0, size)
            dataBytes += size
        } catch (failure: Exception) {
            failed = true
            throw failure
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        out.close()
        if (failed) return // retain .partial for recovery, never list it as a valid recording
        if (dataBytes == 0L) {
            Files.deleteIfExists(staging.toPath())
            return
        }
        RandomAccessFile(staging, "rw").use { raf ->
            raf.seek(4); raf.writeInt(Integer.reverseBytes((36 + dataBytes).toInt()))
            raf.seek(40); raf.writeInt(Integer.reverseBytes(dataBytes.toInt()))
            raf.fd.sync()
        }
        Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }
}
