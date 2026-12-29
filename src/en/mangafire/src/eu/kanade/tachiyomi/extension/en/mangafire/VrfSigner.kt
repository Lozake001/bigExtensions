package eu.kanade.tachiyomi.extension.en.mangafire

import android.os.SystemClock
import android.util.Base64
import keiyoushi.utils.decodeHex
import keiyoushi.utils.inflate
import keiyoushi.utils.parseAs
import keiyoushi.utils.runWebViewBlocking
import kotlinx.serialization.Serializable
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Duration.Companion.minutes

@Serializable
class SiteKeys(
    val prefix: String,
    val sign: String,
    val data: String,
)

class VrfSigner {

    fun interceptor(): Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (!request.url.encodedPath.startsWith("/api/")) {
            return@Interceptor chain.proceed(request)
        }

        var keys = synchronized(Companion) { siteKeys ?: readKeys(chain).also { siteKeys = it } }
        var response = chain.proceed(request.signedWith(keys))

        if (response.isKeyRetired()) {
            response.close()
            val used = keys
            keys = synchronized(Companion) { siteKeys?.takeIf { it !== used } ?: readKeys(chain).also { siteKeys = it } }
            response = chain.proceed(request.signedWith(keys))
        }

        if (response.header("x-enc") == "1") response.decryptedWith(keys) else response
    }

    private fun Request.signedWith(keys: SiteKeys): Request {
        val period = ((SystemClock.elapsedRealtime() + serverTimeOffset) / 10.minutes.inWholeMilliseconds).toString(36)
        val target = url.encodedPath + url.encodedQuery?.let { "?$it" }.orEmpty()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(keys.sign.decodeHex(), "HmacSHA256")) }
        val signature = Base64.encodeToString(mac.doFinal("$period\n$target".toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP)

        return newBuilder()
            .url(url.newBuilder().addQueryParameter("vrf", "${keys.prefix}.$period.${signature.take(16)}").build())
            .build()
    }

    private fun Response.decryptedWith(keys: SiteKeys): Response {
        val payload = body.bytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.data.decodeHex(), "AES"), GCMParameterSpec(128, payload, 0, IV_SIZE))
        }
        val json = cipher.doFinal(payload, IV_SIZE, payload.size - IV_SIZE).inflate(nowrap = true)

        return newBuilder().body(json.toResponseBody(JSON_MEDIA_TYPE)).build()
    }

    private fun Response.isKeyRetired() = code == 403 && "\"key_retired\"" in peekBody(ERROR_PEEK).string()

    private fun readKeys(chain: Interceptor.Chain): SiteKeys {
        val request = chain.request()
        val origin = "https://${request.url.host}"
        val home = chain.proceed(request.newBuilder().url("$origin/").header("Accept", "text/html").build()).use { response ->
            if (!response.isSuccessful) throw IOException("HTTP error ${response.code}")
            serverTimeOffset = (response.headers.getDate("Date")?.time ?: System.currentTimeMillis()) - SystemClock.elapsedRealtime()
            response.body.string()
        }
        val script = SCRIPT_REGEX.find(home)?.value ?: throw IOException("Could not find the site's script")

        return runWebViewBlocking<String>(chain.call()) {
            userAgent = request.header("User-Agent").orEmpty()
            jsBridge("bridge") { resolve(it) }
            loadData("$origin/", keysPage(script))
        }.parseAs()
    }

    private fun keysPage(script: String) = """
        <script type="module">
            const keys = {};
            const importKey = SubtleCrypto.prototype.importKey;
            SubtleCrypto.prototype.importKey = function (format, key, algorithm) {
                keys[algorithm.name ?? algorithm] = Array.from(new Uint8Array(key), (byte) => byte.toString(16).padStart(2, '0')).join('');
                return importKey.apply(this, arguments);
            };
            const site = await import('$script');
            const sign = Object.values(site).find((value) => typeof value === 'function' && value.length === 2);
            const { url } = await sign({ url: location.origin + '/api/v2/me' }, (config) => config.url);
            const prefix = new URL(url).searchParams.get('vrf').split('.')[0];
            bridge.post(JSON.stringify({ prefix, sign: keys['HMAC'], data: keys['AES-GCM'] }));
        </script>
    """

    companion object {
        private var siteKeys: SiteKeys? = null
        private var serverTimeOffset = 0L

        private const val IV_SIZE = 12
        private const val ERROR_PEEK = 1024L
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val SCRIPT_REGEX = Regex("""https:[^"]+/polyfill-[^"]+\.js""")
    }
}
