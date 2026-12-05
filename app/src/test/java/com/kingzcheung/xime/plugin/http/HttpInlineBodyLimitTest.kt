package com.kingzcheung.xime.plugin.http

import android.content.Context
import com.kingzcheung.xime.plugin.core.js.http.BlobStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException

class HttpInlineBodyLimitTest {
    @get:Rule val tmp = TemporaryFolder()
    private val limit = 8L * 1024 * 1024

    private class CountingBody(private val total: Long, private val declared: Long) : ResponseBody() {
        var produced = 0L
        private val buffered = object : Source {
            private val chunk = ByteArray(8192) { 7 }
            override fun read(sink: Buffer, byteCount: Long): Long {
                val count = minOf(byteCount, chunk.size.toLong(), total - produced).toInt()
                if (count == 0) return -1
                sink.write(chunk, 0, count)
                produced += count
                return count.toLong()
            }
            override fun timeout() = Timeout.NONE
            override fun close() {}
        }.buffer()
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength() = declared
        override fun source() = buffered
    }

    private fun readInline(body: ResponseBody): Any? {
        val store = object : BlobStore {
            override fun createTempFile(ownerPluginId: String) = tmp.newFile()
            override fun register(ownerPluginId: String, file: File, owned: Boolean) = "unused"
            override fun resolve(pluginId: String, id: String): File? = null
            override fun release(id: String) {}
        }
        val api = HttpHostApiImpl(mock<Context>(), "inline-limit", store)
        val method = HttpHostApiImpl::class.java.getDeclaredMethod("toHttpResponse", Response::class.java)
            .apply { isAccessible = true }
        val response = Response.Builder().request(Request.Builder().url("https://example.com/data").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()
        return response.use {
            try { method.invoke(api, it) } catch (e: InvocationTargetException) { throw e.targetException }
        }
    }

    @Test fun `declared 9MiB ordinary response remains rejected before reading`() {
        val body = CountingBody(9 * 1024 * 1024L, 9 * 1024 * 1024L)
        assertThrows(IOException::class.java) { readInline(body) }
        assertEquals(0L, body.produced)
    }

    @Test fun `unknown length 9MiB response remains bounded and rejected`() {
        val body = CountingBody(9 * 1024 * 1024L, -1)
        assertThrows(IOException::class.java) { readInline(body) }
        assertTrue(body.produced <= limit + 8192)
    }

    @Test fun `ordinary response accepts exactly 8MiB`() {
        val body = CountingBody(limit, limit)
        val result = readInline(body) as com.kingzcheung.xime.plugin.core.js.http.HttpResponse
        assertEquals(limit.toInt(), result.body.size)
        assertNull(result.blobId)
    }
}
