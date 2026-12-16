package com.partofcosmos.lookout.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val ObsidianCanvas = Color(0xFF0B0B0D)
private val ObsidianSurface = Color(0xFF131316)
private val ObsidianElevated = Color(0xFF1B1B1F)
private val ObsidianBorder = Color(0xFF2A2A32)
private val ObsidianCrimson = Color(0xFFE5484D)
private val ObsidianInkPrimary = Color(0xFFF4F4F6)
private val ObsidianInkSecondary = Color(0xFF9A9AA3)

/**
 * Hardened in-app WebView fallback for Hack Club Lapse / Lookout PKCE pairing & session pages.
 * - MIXED_CONTENT_NEVER_ALLOW, allowFileAccess=false, allowContentAccess=false
 * - Multi-window OAuth popup routing, BackHandler, imePadding(), onRenderProcessGone recovery
 *   via keyed WebView recreation, and full AndroidView.onRelease() detach + destroy cleanup
 * - Intercepts lookout://pair, lookout:///pair, and lookout://session natively without losing
 *   Android user-gesture tokens
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppWebSheet(
    title: String,
    initialUrl: String,
    onPairCallback: (String) -> Unit,
    onSessionLink: (String) -> Unit,
    onOpenExternal: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var currentHost by remember(initialUrl) {
        mutableStateOf(runCatching { Uri.parse(initialUrl).host }.getOrNull().orEmpty().ifBlank { "lapse.hackclub.com" })
    }
    var isLoading by remember(initialUrl) { mutableStateOf(true) }
    var canGoBack by remember(initialUrl) { mutableStateOf(false) }
    var loadError by remember(initialUrl) { mutableStateOf<String?>(null) }
    var rendererDied by remember(initialUrl) { mutableStateOf(false) }
    var webViewNonce by remember(initialUrl) { mutableIntStateOf(0) }
    var handledCallback by remember(initialUrl) { mutableStateOf(false) }
    val webViewHolder = remember { arrayOfNulls<WebView>(1) }

    BackHandler(enabled = canGoBack) {
        webViewHolder[0]?.goBack()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !canGoBack,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = ObsidianCanvas
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurface)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = {
                        if (canGoBack) webViewHolder[0]?.goBack() else onDismiss()
                    }) {
                        Text(
                            text = if (canGoBack) "Back" else "Close",
                            color = ObsidianInkSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = title,
                            color = ObsidianInkPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = currentHost,
                            color = ObsidianInkSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = { onOpenExternal(currentUrl.ifBlank { initialUrl }) }) {
                        Text(
                            text = "Browser",
                            color = ObsidianInkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ObsidianBorder)
                )

                if (isLoading) {
                    LinearProgressIndicator(
                        color = ObsidianInkPrimary,
                        trackColor = ObsidianElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }

                loadError?.let { err ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ObsidianCrimson.copy(alpha = 0.18f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(err, color = Color(0xFFFF8A8E), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            loadError = null
                            if (rendererDied) {
                                rendererDied = false
                                isLoading = true
                                webViewNonce++
                            } else {
                                webViewHolder[0]?.reload()
                            }
                        }) {
                            Text("Retry", color = ObsidianInkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                key(webViewNonce, initialUrl) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewHolder[0] = this
                                setBackgroundColor(android.graphics.Color.parseColor("#0B0B0D"))
                                val wv = this
                                CookieManager.getInstance().apply {
                                    setAcceptCookie(true)
                                    setAcceptThirdPartyCookies(wv, true)
                                }
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    loadWithOverviewMode = true
                                    useWideViewPort = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    setSupportMultipleWindows(true)
                                    javaScriptCanOpenWindowsAutomatically = true
                                    userAgentString = userAgentString
                                        .replace("; wv", "")
                                        .replace("Version/4.0 ", "")
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?
                                    ): Boolean {
                                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                        transport.webView = this@apply
                                        resultMsg.sendToTarget()
                                        return true
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    private fun handleUrl(raw: String): Boolean {
                                        if (raw.startsWith("lookout://pair", ignoreCase = true) ||
                                            raw.startsWith("lookout:///pair", ignoreCase = true)
                                        ) {
                                            if (!handledCallback) {
                                                handledCallback = true
                                                CookieManager.getInstance().flush()
                                                onPairCallback(raw)
                                            }
                                            return true
                                        }
                                        if (raw.startsWith("lookout://session", ignoreCase = true) ||
                                            raw.startsWith("lookout://record", ignoreCase = true)
                                        ) {
                                            if (!handledCallback) {
                                                handledCallback = true
                                                onSessionLink(raw)
                                            }
                                            return true
                                        }
                                        if (raw.startsWith("https://", ignoreCase = true) ||
                                            raw.startsWith("http://127.0.0.1", ignoreCase = true) ||
                                            raw.startsWith("http://localhost", ignoreCase = true)
                                        ) {
                                            return false
                                        }
                                        // Route slack://, mailto:, intent:// cleanly to OS instead of ERR_UNKNOWN_URL_SCHEME
                                        if (raw.startsWith("mailto:", ignoreCase = true) ||
                                            raw.startsWith("slack:", ignoreCase = true) ||
                                            raw.startsWith("intent:", ignoreCase = true)
                                        ) {
                                            runCatching {
                                                val intent = if (raw.startsWith("intent:", ignoreCase = true)) {
                                                    Intent.parseUri(raw, Intent.URI_INTENT_SCHEME).apply {
                                                        component = null
                                                        selector = null
                                                        addCategory(Intent.CATEGORY_BROWSABLE)
                                                        flags = flags and (
                                                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                                                            ).inv()
                                                    }
                                                } else {
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(raw))
                                                }
                                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                ctx.startActivity(intent)
                                            }
                                            return true
                                        }
                                        return true // Block file://, content://, javascript:, data:
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val urlStr = request?.url?.toString() ?: return false
                                        return handleUrl(urlStr)
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        isLoading = true
                                        loadError = null
                                        if (!url.isNullOrBlank()) {
                                            currentUrl = url
                                            runCatching { Uri.parse(url).host }
                                                .getOrNull()
                                                ?.takeIf { it.isNotBlank() }
                                                ?.let { currentHost = it }
                                        }
                                        canGoBack = view?.canGoBack() == true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isLoading = false
                                        canGoBack = view?.canGoBack() == true
                                        CookieManager.getInstance().flush()
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            isLoading = false
                                            loadError = error?.description?.toString() ?: "Page failed to load"
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?
                                    ) {
                                        handler?.cancel()
                                        isLoading = false
                                        loadError = "TLS certificate verification failed"
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        isLoading = false
                                        rendererDied = true
                                        loadError = "Browser renderer stopped unexpectedly. Tap Retry or open in Browser."
                                        return true
                                    }
                                }
                                loadUrl(currentUrl.ifBlank { initialUrl })
                            }
                        },
                        onRelease = { wv ->
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            wv.stopLoading()
                            wv.webChromeClient = null
                            wv.webViewClient = WebViewClient()
                            wv.loadUrl("about:blank")
                            wv.clearHistory()
                            wv.removeAllViews()
                            wv.destroy()
                            if (webViewHolder[0] === wv) webViewHolder[0] = null
                        }
                    )
                }
            }
        }
    }
}
