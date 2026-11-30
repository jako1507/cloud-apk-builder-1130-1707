package com.example.data.remote

import android.util.Base64
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * Streams a file as a GitHub Git Data Blob JSON payload (`{"encoding":"base64","content":"..."}`)
 * in fixed 48 KB slices (divisible by 3 so Base64 emits no intermediate padding), avoiding
 * large heap allocations for multi-megabyte archives.
 */
class StreamingBlobRequestBody(
    private val file: File,
) : RequestBody() {

    private val mediaType: MediaType = "application/json; charset=utf-8".toMediaType()

    override fun contentType(): MediaType = mediaType

    override fun writeTo(sink: BufferedSink) {
        sink.writeUtf8("{\"encoding\":\"base64\",\"content\":\"")
        val chunkSize = 48 * 1024 // divisible by 3 -> clean Base64 chunks without padding until EOF
        val buffer = ByteArray(chunkSize)
        BufferedInputStream(FileInputStream(file)).use { input ->
            while (true) {
                var offset = 0
                while (offset < chunkSize) {
                    val read = input.read(buffer, offset, chunkSize - offset)
                    if (read <= 0) break
                    offset += read
                }
                if (offset <= 0) break
                val encoded = Base64.encodeToString(buffer, 0, offset, Base64.NO_WRAP)
                sink.writeUtf8(encoded)
            }
        }
        sink.writeUtf8("\"}")
    }
}
