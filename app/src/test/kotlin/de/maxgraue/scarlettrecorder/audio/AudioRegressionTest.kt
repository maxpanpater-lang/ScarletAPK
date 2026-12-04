package de.maxgraue.scarlettrecorder.audio

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AudioRegressionTest {
    @Test fun writeFailureIsReportedByClose() {
        var finalized = false
        val queue = PcmWriteQueue({ throw IOException("disk full") }, { finalized = true })
        queue.offer(shortArrayOf(123), 1)
        val failure = runCatching { queue.close() }.exceptionOrNull()
        assertTrue(finalized)
        assertEquals("disk full", failure?.message)
    }

    @Test fun slowWriterStopsWithoutDroppingSilently() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val accepted = mutableListOf<Short>()
        val queue = PcmWriteQueue({ data -> entered.countDown(); check(resume.await(2, TimeUnit.SECONDS)); accepted.add(data[0]) }, {}, 1)
        try {
            queue.offer(shortArrayOf(11), 1)
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            queue.offer(shortArrayOf(22), 1)
            assertTrue(runCatching { queue.offer(shortArrayOf(33), 1) }.exceptionOrNull() is IOException)
        } finally { resume.countDown(); queue.close() }
        assertEquals(listOf<Short>(11, 22), accepted)
    }

    @Test fun completeWavAppearsOnlyAfterFinalization() {
        val dir = Files.createTempDirectory("scarlett-wav-test").toFile()
        try {
            val file = File(dir, "test.wav")
            WavWriter(file, 48000, 2).use { writer ->
                writer.writePcm16(shortArrayOf(1024, -1024, 512, -512))
                assertFalse(file.exists())
                assertTrue(File(dir, "test.wav.partial").exists())
            }
            assertEquals(52L, file.length())
            assertEquals(8, file.readBytes()[40].toInt())
            assertFalse(File(dir, "test.wav.partial").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun emptyFileIsNotPublished() {
        val dir = Files.createTempDirectory("scarlett-wav-empty").toFile()
        try {
            val file = File(dir, "test.wav")
            WavWriter(file, 48000, 1).close()
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun overdubDoesNotBakeEarlierTracksOrVolumeIntoTarget() {
        val mixer = MultiTrackLooper(2)
        listOf<Short>(100, 1000).forEachIndexed { index, sample ->
            mixer.tracks[index].apply {
                beginRecording(); append(shortArrayOf(sample, sample), 2); finishRecording()
            }
        }
        mixer.tracks[1].apply { toggleOverdub(); volume = .5f }
        assertArrayEquals(shortArrayOf(650, 650), mixer.mix(shortArrayOf(200, 200), 2, 1))
        assertArrayEquals(shortArrayOf(1100, 1100), mixer.tracks[1].samples)
        assertArrayEquals(shortArrayOf(100, 100), mixer.tracks[0].samples)
    }

    @Test fun laterLoopsStartAtTheRecordedMasterPhase() {
        val track = LoopTrack()
        track.beginRecording()
        track.append(shortArrayOf(123, 123, 456, 456), 4)
        track.finishRecording()
        track.resizeTo(8)
        track.rotateTo(4)
        assertArrayEquals(shortArrayOf(0, 0, 0, 0, 123, 123, 456, 456), track.samples)
    }

    @Test fun stereoClickUsesFramesAndKeepsChannelsAligned() {
        val samples = ShortArray(48_010)
        StereoClick(48000).mix(samples, samples.size, 120f)
        assertTrue(samples[0] > 0)
        assertEquals(samples[0], samples[1])
        assertEquals(0, samples[47_999].toInt())
        assertTrue(samples[48_000] > 0)
        assertEquals(samples[48_000], samples[48_001])
        assertEquals(192_000, AudioTiming.quantizedSamples(185_000, 48000, 120f, 2))
    }

    @Test fun monitorEffectsBypassIsBitExact() {
        val data = shortArrayOf(-32768, 32767, 123, -124)
        val copy = data.clone()
        MonitorFx(48_000).process(data, 4, FxSettings())
        assertArrayEquals(copy, data)
    }
}
