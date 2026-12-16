package com.partofcosmos.lookout.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

object AuthBrowserLauncher {
    sealed class LaunchResult {
        data object LaunchedCustomTab : LaunchResult()
        data object FallbackToWebView : LaunchResult()
    }

    private val PREFERRED_PACKAGES = listOf(
        "com.android.chrome",
        "com.brave.browser",
        "com.sec.android.app.sbrowser",
        "org.mozilla.firefox",
        "com.microsoft.emmx"
    )

    fun launch(context: Context, uri: Uri): LaunchResult {
        val pkg = runCatching {
            CustomTabsClient.getPackageName(context, PREFERRED_PACKAGES, false)
                ?: CustomTabsClient.getPackageName(context, null)
        }.getOrNull() ?: return LaunchResult.FallbackToWebView

        return try {
            val darkColors = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(0xFF0B0B0D.toInt())
                .setNavigationBarColor(0xFF0B0B0D.toInt())
                .build()
            val intent = CustomTabsIntent.Builder()
                .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
                .setDefaultColorSchemeParams(darkColors)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .setUrlBarHidingEnabled(true)
                .setShowTitle(true)
                .build()
            intent.intent.setPackage(pkg)
            if (context !is Activity) {
                intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            intent.launchUrl(context, uri)
            LaunchResult.LaunchedCustomTab
        } catch (_: ActivityNotFoundException) {
            LaunchResult.FallbackToWebView
        } catch (_: Throwable) {
            LaunchResult.FallbackToWebView
        }
    }
}
