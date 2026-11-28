package eu.kanade.tachiyomi.extension.pt.nexustoons

import android.util.Base64
import keiyoushi.utils.parseAs
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.security.MessageDigest

class OrionInterceptor(private val apiPath: String) : Interceptor {

    private val keys by lazy {
        List(KEY_COUNT) { index ->
            OrionKey(MessageDigest.getInstance("SHA-256").digest("_orion_key_${index}_v2_$SECRET".toByteArray()))
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (!chain.request().url.encodedPath.startsWith(apiPath) || !response.isSuccessful) {
            return response
        }
        if (!response.peekBody(PREFIX.length.toLong()).string().startsWith(PREFIX)) {
            return response
        }

        val contentType = response.body.contentType()
        val payload = response.parseAs<EncryptedDto>()
        val key = keys[if (payload.version == 1) 0 else payload.key]

        return response.newBuilder()
            .body(key.decrypt(payload.data).toResponseBody(contentType))
            .build()
    }

    private class OrionKey(private val key: ByteArray) {
        private val inverseBox = IntArray(256)

        init {
            val box = IntArray(256) { it }
            var swap = 0
            for (index in 0 until 256) {
                swap = (swap + box[index] + key.at(index % key.size)) and 0xFF
                box[index] = box[swap].also { box[swap] = box[index] }
            }
            for (index in 0 until 256) {
                inverseBox[box[index]] = index
            }
        }

        fun decrypt(data: String): String {
            val input = Base64.decode(data, Base64.DEFAULT)
            val output = ByteArray(input.size)
            for (index in input.indices.reversed()) {
                val previous = if (index > 0) input.at(index - 1) else key.at(key.size - 1)
                val substituted = inverseBox[input.at(index) xor previous]
                val shift = ((key.at((index + 3) % key.size) + (index and 0xFF)) and 0xFF) % 7 + 1
                val rotated = ((substituted ushr shift) or (substituted shl (8 - shift))) and 0xFF
                output[index] = (rotated xor key.at(index % key.size)).toByte()
            }
            return String(output, Charsets.UTF_8)
        }

        private fun ByteArray.at(index: Int): Int = this[index].toInt() and 0xFF
    }

    companion object {
        private const val SECRET = "OrionNexus2025CryptoKey!Secure"
        private const val KEY_COUNT = 5
        private const val PREFIX = "{\"d\":\""
    }
}
