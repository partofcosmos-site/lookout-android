package com.partofcosmos.lookout.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Full-screen in-app WebView dialog for Hack Club Lapse PKCE pairing & publish panels.
 * Intercepts `lookout://pair?code=...&state=...` directly inside `shouldOverrideUrlLoading`
 * so Android external browsers never silently drop the async `window.location.href` redirect.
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
    var progress by remember { mutableIntStateOf(15) }
    var currentHost by remember { mutableStateOf("lapse.hackclub.com") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LookoutPalette.BgCanvas)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LookoutPalette.BgElevated)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Close", color = LookoutPalette.InkSecondary, fontSize = 13.sp)
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = title,
                        color = LookoutPalette.InkPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = currentHost,
                        color = LookoutPalette.InkMuted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = LookoutPalette.BgSurface,
                    border = BorderStroke(1.dp, LookoutPalette.BorderHairline)
                ) {
                    TextButton(onClick = { onOpenExternal(initialUrl) }) {
                        Text("Browser", color = LookoutPalette.Sky, fontSize = 12.sp)
                    }
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    color = LookoutPalette.Crimson,
                    trackColor = LookoutPalette.BgSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            } else {
                HorizontalDivider(color = LookoutPalette.BorderHairline, thickness = 1.dp)
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#0A0A0E"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.setSupportMultipleWindows(false)
                        // Strip "; wv" so OAuth providers (Google/Slack/Hack Club) allow login cleanly
                        settings.userAgentString = settings.userAgentString
                            .replace("; wv", "")
                            .replace("Version/4.0 ", "")

                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val raw = request?.url?.toString() ?: return false
                                return handleUrl(raw)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                val raw = url ?: return false
                                return handleUrl(raw)
                            }

                            private fun handleUrl(raw: String): Boolean {
                                if (raw.startsWith("lookout://pair", ignoreCase = true)) {
                                    CookieManager.getInstance().flush()
                                    onPairCallback(raw)
                                    return true
                                }
                                if (raw.startsWith("lookout://session", ignoreCase = true)) {
                                    CookieManager.getInstance().flush()
                                    onSessionLink(raw)
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                CookieManager.getInstance().flush()
                                url?.let {
                                    runCatching { java.net.URI(it).host }.getOrNull()?.let { host ->
                                        if (host.isNotBlank()) currentHost = host
                                    }
                                }
                            }
                        }

                        loadUrl(initialUrl)
                    }
                }
            )
        }
    }
}
