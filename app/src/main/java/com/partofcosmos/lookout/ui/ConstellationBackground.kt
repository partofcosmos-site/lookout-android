package com.partofcosmos.lookout.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

data class CodingWorkspaceApp(
    val packageName: String,
    val displayName: String,
    val category: String,
    val accentColor: Color,
    val installed: Boolean = false
)

object CodingWorkspaceRegistry {
    private val knownApps = listOf(
        CodingWorkspaceApp("com.tom.rv2ide", "Android Code Studio", "Android IDE", Color(0xFF34D399)),
        CodingWorkspaceApp("com.itsaky.androidide", "AndroidIDE", "Android IDE", Color(0xFF34D399)),
        CodingWorkspaceApp("com.termux", "Termux", "Linux Terminal", Color(0xFF22D3EE)),
        CodingWorkspaceApp("com.termux.x11", "Termux:X11", "Desktop GUI", Color(0xFF38BDF8)),
        CodingWorkspaceApp("com.rhmsoft.code", "Code Editor", "Multi-Lang Editor", Color(0xFFEC3750)),
        CodingWorkspaceApp("com.rhmsoft.edit", "QuickEdit", "Code Editor", Color(0xFFFF8C37)),
        CodingWorkspaceApp("com.replit.app", "Replit", "Cloud IDE", Color(0xFFFF8C37)),
        CodingWorkspaceApp("com.foxdebug.acodefree", "Acode", "Web & JS IDE", Color(0xFF38BDF8)),
        CodingWorkspaceApp("com.foxdebug.acode", "Acode Pro", "Web & JS IDE", Color(0xFF38BDF8)),
        CodingWorkspaceApp("io.spck", "Spck Editor", "Git & Web IDE", Color(0xFFA78BFA)),
        CodingWorkspaceApp("ru.iiec.pydroid3", "Pydroid 3", "Python IDE", Color(0xFFFACC15)),
        CodingWorkspaceApp("com.github.android", "GitHub", "Repos & PRs", Color(0xFFCBD5E1)),
        CodingWorkspaceApp("com.paprbit.dcoder", "Dcoder", "Mobile Compiler", Color(0xFFFB7185))
    )

    fun discoverWorkspaces(context: Context): List<CodingWorkspaceApp> {
        val pm = context.packageManager
        val discovered = knownApps.map { app ->
            val launchable = runCatching { pm.getLaunchIntentForPackage(app.packageName) != null }.getOrDefault(false)
            app.copy(installed = launchable)
        }
        val installed = discovered.filter { it.installed }
        val suggested = discovered.filterNot { it.installed }.take(4)
        return installed + suggested
    }
}

/**
 * Yuma-inspired Obsidian Constellation Wireframe background:
 * Deep obsidian base (#06090B), subtle triangulated geometric mesh lines,
 * crisp star vertices, and a dynamic ambient state glow.
 */
@Composable
fun ConstellationMeshBackground(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        drawRect(color = LookoutPalette.BgCanvas)

        // Subtle atmospheric radial aura matching active studio state
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.16f),
                    accentColor.copy(alpha = 0.04f),
                    Color.Transparent
                ),
                center = Offset(w * 0.85f, h * 0.06f),
                radius = w * 1.05f
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    LookoutPalette.Cyan.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = Offset(w * 0.12f, h * 0.55f),
                radius = w * 0.9f
            )
        )

        // Normalized constellation node coordinates
        val nodes = listOf(
            Offset(0.06f * w, 0.04f * h),
            Offset(0.32f * w, 0.02f * h),
            Offset(0.62f * w, 0.06f * h),
            Offset(0.92f * w, 0.03f * h),
            Offset(0.18f * w, 0.16f * h),
            Offset(0.49f * w, 0.14f * h),
            Offset(0.80f * w, 0.19f * h),
            Offset(0.04f * w, 0.30f * h),
            Offset(0.36f * w, 0.29f * h),
            Offset(0.71f * w, 0.34f * h),
            Offset(0.96f * w, 0.28f * h),
            Offset(0.15f * w, 0.45f * h),
            Offset(0.52f * w, 0.46f * h),
            Offset(0.86f * w, 0.49f * h),
            Offset(0.08f * w, 0.62f * h),
            Offset(0.41f * w, 0.64f * h),
            Offset(0.76f * w, 0.67f * h),
            Offset(0.24f * w, 0.80f * h),
            Offset(0.61f * w, 0.82f * h),
            Offset(0.93f * w, 0.78f * h),
            Offset(0.10f * w, 0.95f * h),
            Offset(0.48f * w, 0.96f * h),
            Offset(0.84f * w, 0.94f * h)
        )

        val edges = listOf(
            0 to 1, 1 to 2, 2 to 3, 0 to 4, 1 to 4, 1 to 5, 2 to 5, 2 to 6, 3 to 6,
            4 to 5, 5 to 6, 4 to 7, 4 to 8, 5 to 8, 5 to 9, 6 to 9, 6 to 10,
            7 to 8, 8 to 9, 9 to 10, 7 to 11, 8 to 11, 8 to 12, 9 to 12, 9 to 13, 10 to 13,
            11 to 12, 12 to 13, 11 to 14, 11 to 15, 12 to 15, 12 to 16, 13 to 16,
            14 to 15, 15 to 16, 14 to 17, 15 to 17, 15 to 18, 16 to 18, 16 to 19,
            17 to 18, 18 to 19, 17 to 20, 17 to 21, 18 to 21, 18 to 22, 19 to 22
        )

        val lineColor = Color(0xFF7AA2B8).copy(alpha = 0.13f)
        for ((a, b) in edges) {
            drawLine(
                color = lineColor,
                start = nodes[a],
                end = nodes[b],
                strokeWidth = 1.25f
            )
        }

        val dotColor = Color(0xFFB5D6E8).copy(alpha = 0.28f)
        for (p in nodes) {
            drawCircle(color = dotColor, radius = 2.6f, center = p)
        }
    }
}
