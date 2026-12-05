package com.kingzcheung.xime.ai.audio

import android.content.Context
import android.media.AudioRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavFinalizationTest {
    @get:Rule val temp = TemporaryFolder()

    private fun prepare(pcm: ByteArray): Pair<WavAudioRecorder, File> {
        val context = mock<Context>()
        whenever(context.cacheDir).thenReturn(temp.root)
        val recorder = WavAudioRecorder(context)
        val file = WavAudioRecorder.getLastRecordingFile(context)
        val raf = RandomAccessFile(file, "rw")
        raf.write(ByteArray(WavAudioRecorder.WAV_HEADER_BYTES))
        raf.write(pcm)
        set(recorder, "activeDiskFile", raf)
        set(recorder, "totalPcmBytesWritten", pcm.size)
        set(recorder, "startTimeMs", System.currentTimeMillis() - 1000L)
        return recorder to file
    }

    private fun set(recorder: WavAudioRecorder, name: String, value: Any) {
        WavAudioRecorder::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(recorder, value)
        }
    }

    private fun assertWav(file: File, pcm: ByteArray) {
        val bytes = file.readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + pcm.size, header.getInt(4))
        assertEquals(pcm.size, header.getInt(40))
        assertEquals(44L + pcm.size, file.length())
        assertArrayEquals(pcm, bytes.copyOfRange(44, bytes.size))
    }

    @Test fun `short recording failure still produces valid wav`() = runBlocking {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val (recorder, file) = prepare(pcm)
        assertTrue(recorder.stopRecording().isFailure)
        assertWav(file, pcm)
    }

    @Test fun `cancellation patches wav and releases file`() = runBlocking {
        val pcm = ByteArray(128) { it.toByte() }
        val (recorder, file) = prepare(pcm)
        recorder.cancelRecording()
        assertWav(file, pcm)
        assertTrue(file.delete())
    }

    @Test fun `capture failure patches wav and releases file`() {
        val pcm = ByteArray(256) { it.toByte() }
        val (recorder, file) = prepare(pcm)
        WavAudioRecorder::class.java.getDeclaredMethod("releaseCaptureResources", AudioRecord::class.java)
            .apply { isAccessible = true }.invoke(recorder, null)
        assertWav(file, pcm)
        assertTrue(file.delete())
    }

    @Test fun `successful recording keeps every pcm byte`() = runBlocking {
        val pcm = ByteArray(16000) { it.toByte() }
        val (recorder, file) = prepare(pcm)
        assertTrue(recorder.stopRecording().isSuccess)
        assertWav(file, pcm)
    }

    @Test fun `empty cancellation writes zero data header`() = runBlocking {
        val (recorder, file) = prepare(byteArrayOf())
        recorder.cancelRecording()
        assertWav(file, byteArrayOf())
    }
}
