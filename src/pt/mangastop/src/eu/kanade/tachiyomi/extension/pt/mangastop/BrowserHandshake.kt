package eu.kanade.tachiyomi.extension.pt.mangastop

import android.annotation.SuppressLint
import android.app.Presentation
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import keiyoushi.utils.applicationContext
import keiyoushi.utils.parseAs
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class BrowserHandshake(
    private val pageUrl: String,
    private val userAgent: String?,
) {
    private val host = pageUrl.toHttpUrl().host
    private val handler = Handler(Looper.getMainLooper())
    private val done = CountDownLatch(1)

    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null
    private var pageReady = false
    private var nextTouchAt = 0L

    @Volatile
    private var key: String? = null

    fun awaitKey(isCanceled: () -> Boolean): String? {
        handler.post {
            runCatching { open() }.onFailure {
                Log.e(TAG, "Falha ao abrir a WebView oculta", it)
                done.countDown()
            }
        }
        try {
            val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
            while (!done.await(CANCEL_CHECK_MS, TimeUnit.MILLISECONDS)) {
                if (isCanceled() || SystemClock.elapsedRealtime() > deadline) break
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Canceled", e)
        } finally {
            handler.post { close() }
        }
        return key
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open() {
        val reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)

        val display = checkNotNull(
            applicationContext.getSystemService(DisplayManager::class.java).createVirtualDisplay(
                TAG,
                WIDTH,
                HEIGHT,
                DENSITY_DPI,
                reader.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            ),
        )
        virtualDisplay = display

        val screen = Presentation(applicationContext, display.display)
        presentation = screen
        screen.window?.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        )

        val view = WebView(screen.context)
        webView = view
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = true
            userAgent?.let { userAgentString = it }
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.webViewClient = HandshakeClient()

        screen.setContentView(view)
        screen.show()
        view.loadUrl(pageUrl)
        schedulePoll()
    }

    private fun schedulePoll() {
        handler.postDelayed({ poll() }, POLL_MS)
    }

    private fun poll() {
        val view = webView ?: return
        val now = SystemClock.uptimeMillis()
        if (pageReady && view.width > 0 && now >= nextTouchAt) {
            nextTouchAt = now + TOUCH_INTERVAL_MS
            touch(view, MotionEvent.ACTION_DOWN, now)
            handler.postDelayed({ webView?.let { touch(it, MotionEvent.ACTION_CANCEL, now) } }, TOUCH_DURATION_MS)
        }
        view.evaluateJavascript(READ_KEY_SCRIPT) { raw ->
            if (webView == null) return@evaluateJavascript
            val stored = runCatching { raw.parseAs<String?>() }.getOrNull()
            if (stored.isNullOrBlank()) {
                schedulePoll()
            } else {
                key = stored
                done.countDown()
            }
        }
    }

    private fun touch(view: WebView, action: Int, downTime: Long) {
        val event = MotionEvent.obtain(
            downTime,
            SystemClock.uptimeMillis(),
            action,
            view.width / 2f,
            view.height / 2f,
            0,
        )
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun close() {
        val view = webView
        webView = null
        view?.stopLoading()
        presentation?.dismiss()
        view?.destroy()
        virtualDisplay?.release()
        imageReader?.close()
        CookieManager.getInstance().flush()
    }

    private inner class HandshakeClient : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            pageReady = false
        }

        override fun onPageFinished(view: WebView, url: String) {
            pageReady = true
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.isForMainFrame && request.url.host != host

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            done.countDown()
            return true
        }
    }

    private companion object {
        const val TAG = "MangaStopHandshake"
        const val READ_KEY_SCRIPT = "sessionStorage.getItem('_mst_sk')"
        const val WIDTH = 720
        const val HEIGHT = 1280
        const val DENSITY_DPI = 320
        const val TIMEOUT_MS = 30_000L
        const val CANCEL_CHECK_MS = 250L
        const val POLL_MS = 500L
        const val TOUCH_INTERVAL_MS = 4_000L
        const val TOUCH_DURATION_MS = 80L
    }
}
