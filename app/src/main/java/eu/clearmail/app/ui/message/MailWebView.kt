package eu.clearmail.app.ui.message

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.print.PrintManager
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import eu.clearmail.app.R
import eu.clearmail.app.reader.LINK_SCHEME
import eu.clearmail.app.reader.RenderedMail
import java.io.File
import java.io.IOException

/** An image that came with the message. */
class EmbeddedImage(val file: File, val mimeType: String)

/** Whether the phone can show a mail that has only light colors in dark ones. */
fun canDarken(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)

/** Views taller than this are slow or fail; the content then scrolls inside the view. */
private const val MAX_HEIGHT = 60_000

/**
 * Shows a message. It runs no scripts, reaches no files, opens no link itself, and loads from the internet only if [remoteContent].
 * [onFailed]: the part of Android that shows HTML has crashed or is missing.
 */
@Composable
fun MailWebView(
    mail: RenderedMail,
    images: Map<String, EmbeddedImage>,
    remoteContent: Boolean,
    dark: Boolean,
    onLink: (index: Int) -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
) = key(mail, images, remoteContent, dark) {
    AndroidView(
        factory = { context ->
            try {
                MailView(context, dark).apply {
                    webViewClient = Client(images, remoteContent, onLink, onFailed)
                    settings.blockNetworkLoads = !remoteContent
                    loadDataWithBaseURL(null, mail.html, "text/html", "utf-8", null)
                }
            } catch (_: RuntimeException) { // no WebView on the phone, or it is just being updated
                View(context).also { it.post(onFailed) }
            }
        },
        // While it has no height yet it would paint its background over the whole screen.
        modifier = modifier.clipToBounds(),
        onRelease = { (it as? WebView)?.destroy() },
    )
}

/**
 * Hands a message to the printing of Android, in light colors. Runs and loads no more than the view on the screen.
 * The view must be kept as long as the printing may read from it. Null: the phone has no view for HTML.
 */
fun printMail(context: Context, job: MessageEvent.Print): WebView? = try {
    MailView(context, dark = false).apply {
        webViewClient = Client(job.images, job.remoteContent, onLink = {}, onFailed = {}) { view ->
            val printing = context.getSystemService(PrintManager::class.java)
            printing.print(job.title, view.createPrintDocumentAdapter(job.title), null)
        }
        settings.blockNetworkLoads = !job.remoteContent
        loadDataWithBaseURL(null, job.html, "text/html", "utf-8", null)
    }
} catch (_: RuntimeException) {
    null
}

/** With the light or dark theme of its own, because the message reads from it which colors to use. */
private fun themed(context: Context, dark: Boolean): Context {
    val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    val wrapper = ContextThemeWrapper(context, R.style.Theme_ClearMail)
    wrapper.applyOverrideConfiguration(Configuration().apply { uiMode = night })
    return wrapper
}

@SuppressLint("ViewConstructor")
private class MailView(context: Context, dark: Boolean) : WebView(themed(context, dark)) {
    init {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setBackgroundColor(if (dark && canDarken()) Color.TRANSPARENT else Color.WHITE)
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        with(settings) {
            javaScriptEnabled = false
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            // Says nothing about the phone to servers that deliver images.
            userAgentString = "Mozilla/5.0"
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        hideAppName()
        if (canDarken()) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, dark)
        CookieManager.getInstance().setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    }

    /** Older versions tell every server which app asks. Newer ones no longer do, so the call is deprecated and its flag no longer public. */
    @SuppressLint("RestrictedApi")
    @Suppress("DEPRECATION")
    private fun hideAppName() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (measuredHeight > MAX_HEIGHT) setMeasuredDimension(measuredWidth, resources.displayMetrics.heightPixels)
    }

    @SuppressLint("ClickableViewAccessibility") // clicks are handled by the WebView as always
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && (canScrollVertically(1) || canScrollVertically(-1))) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onTouchEvent(event)
    }
}

private class Client(
    private val images: Map<String, EmbeddedImage>,
    private val remoteContent: Boolean,
    private val onLink: (Int) -> Unit,
    private val onFailed: () -> Unit,
    private val onLoaded: ((WebView) -> Unit)? = null,
) : WebViewClient() {
    private var told = false

    override fun onPageFinished(view: WebView, url: String?) {
        if (told) return
        told = true
        onLoaded?.invoke(view)
    }

    /** Null lets the request pass. Runs on a thread of the WebView. */
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        return when (url.scheme?.lowercase()) {
            "cid" -> embedded(url)
            "https" -> if (remoteContent && !request.isForMainFrame) null else nothing()
            "data", "about" -> null // comes with the message
            else -> nothing()
        }
    }

    private fun embedded(url: Uri): WebResourceResponse {
        val image = images[Uri.decode(url.schemeSpecificPart)] ?: images[url.encodedSchemeSpecificPart] ?: return nothing()
        return try {
            WebResourceResponse(image.mimeType, null, image.file.inputStream())
        } catch (_: IOException) {
            nothing()
        }
    }

    private fun nothing() = WebResourceResponse("text/plain", "utf-8", ByteArray(0).inputStream())

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        if (url.scheme == LINK_SCHEME) url.schemeSpecificPart.toIntOrNull()?.let(onLink)
        return true
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onFailed()
        return true
    }
}
