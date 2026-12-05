package com.partofcosmos.lookout.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

data class CodingWorkspaceApp(
    val packageName: String,
    val displayName: String,
    val category: String,
    val accentColor: Color,
    val installed: Boolean = true,
    val isDevPriority: Boolean = false,
    val isPinned: Boolean = false,
    val iconBitmap: ImageBitmap? = null
)

object CodingWorkspaceRegistry {
    private const val PREFS_NAME = "lookout_workspace_pins"
    private const val KEY_PINS = "pinned_packages"

    private val priorityCategories: Map<String, Pair<String, Color>> = mapOf(
        "com.tom.rv2ide" to ("Android IDE" to Color(0xFF34D399)),
        "com.itsaky.androidide" to ("Android IDE" to Color(0xFF34D399)),
        "com.termux" to ("Linux Terminal" to Color(0xFF22D3EE)),
        "com.termux.x11" to ("Desktop GUI" to Color(0xFF38BDF8)),
        "com.rhmsoft.code" to ("Code Editor" to Color(0xFFEC3750)),
        "com.rhmsoft.edit" to ("Code Editor" to Color(0xFFFF8C37)),
        "com.replit.app" to ("Cloud IDE" to Color(0xFFFF8C37)),
        "com.foxdebug.acodefree" to ("Web & JS IDE" to Color(0xFF38BDF8)),
        "com.foxdebug.acode" to ("Web & JS IDE" to Color(0xFF38BDF8)),
        "io.spck" to ("Git & Web IDE" to Color(0xFFA78BFA)),
        "ru.iiec.pydroid3" to ("Python IDE" to Color(0xFFFACC15)),
        "com.github.android" to ("Repos & PRs" to Color(0xFFCBD5E1)),
        "com.paprbit.dcoder" to ("Mobile Compiler" to Color(0xFFFB7185)),
        "md.obsidian" to ("Knowledge & Notes" to Color(0xFFA78BFA)),
        "notion.id" to ("Workspace" to Color(0xFFE2E8F0)),
        "com.figma.mirror" to ("UI Design" to Color(0xFFF472B6)),
        "com.android.chrome" to ("Browser / Web IDE" to Color(0xFF38BDF8)),
        "com.brave.browser" to ("Browser / Web IDE" to Color(0xFFFF8C37))
    )

    private val devKeywords = listOf(
        "code", "ide", "termux", "terminal", "ssh", "git", "python", "studio",
        "editor", "compiler", "dev", "shell", "figma", "sketch", "blender",
        "cad", "draw", "paint", "obsidian", "notion", "replit"
    )

    fun getPinnedPackages(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_PINS, emptySet()).orEmpty()
    }

    fun togglePin(context: Context, packageName: String): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val current = prefs.getStringSet(KEY_PINS, emptySet()).orEmpty().toMutableSet()
        if (!current.add(packageName)) {
            current.remove(packageName)
        }
        prefs.edit().putStringSet(KEY_PINS, current).apply()
        return current
    }

    /**
     * Discovers all launchable apps on the device with their real Android icons & labels.
     * Orders: Pinned first -> Coding/Dev/Design priority apps -> All other installed apps A-Z.
     */
    fun discoverWorkspaces(context: Context): List<CodingWorkspaceApp> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val pinned = getPinnedPackages(context)

        val mainIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolved = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())
        val seen = HashSet<String>()
        val results = mutableListOf<CodingWorkspaceApp>()

        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || !seen.add(pkg)) continue

            val label = runCatching { ri.loadLabel(pm).toString().trim() }.getOrDefault(pkg)
            if (label.isBlank()) continue

            val known = priorityCategories[pkg]
            val lower = "$label $pkg".lowercase()
            val isDev = known != null || devKeywords.any { lower.contains(it) }

            val iconBmp = runCatching {
                ri.loadIcon(pm).toBitmap(width = 88, height = 88).asImageBitmap()
            }.getOrNull()

            results.add(
                CodingWorkspaceApp(
                    packageName = pkg,
                    displayName = label,
                    category = known?.first ?: if (isDev) "Dev & Creative" else "Installed App",
                    accentColor = known?.second ?: if (isDev) LookoutPalette.Cyan else LookoutPalette.InkSecondary,
                    installed = true,
                    isDevPriority = isDev,
                    isPinned = pinned.contains(pkg),
                    iconBitmap = iconBmp
                )
            )
        }

        return results.sortedWith(
            compareByDescending<CodingWorkspaceApp> { it.isPinned }
                .thenByDescending { it.isDevPriority }
                .thenBy { it.displayName.lowercase() }
        )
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
