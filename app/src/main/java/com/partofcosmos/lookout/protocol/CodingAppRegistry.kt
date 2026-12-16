package com.partofcosmos.lookout.protocol

import android.content.Context

data class KnownCodingApp(
    val packageName: String,
    val displayName: String,
    val defaultLanguage: String,
    val category: String = "coding",
    val isOpenSource: Boolean = true,
    val tagline: String
)

data class CodingAppMeta(
    val editor: String,
    val language: String,
    val category: String
)

object CodingAppRegistry {
    private const val PREFS_NAME = "lookout_hackatime_apps"
    private const val KEY_TRACKED_PACKAGES = "tracked_packages"
    private const val KEY_TRACK_ALL_APPS = "track_all_apps"

    private val prefsLock = Any()

    @Volatile
    private var cachedTrackedPackages: Set<String>? = null

    @Volatile
    private var cachedTrackAllApps: Boolean? = null

    val KNOWN_APPS: List<KnownCodingApp> = listOf(
        KnownCodingApp(
            packageName = "com.termux",
            displayName = "Termux",
            defaultLanguage = "Shell",
            isOpenSource = true,
            tagline = "FOSS terminal & Linux environment"
        ),
        KnownCodingApp(
            packageName = "com.termux.x11",
            displayName = "Termux:X11",
            defaultLanguage = "Shell",
            isOpenSource = true,
            tagline = "FOSS X11 desktop for Linux IDEs"
        ),
        KnownCodingApp(
            packageName = "com.foxdebug.acode",
            displayName = "Acode",
            defaultLanguage = "JavaScript",
            isOpenSource = true,
            tagline = "FOSS code editor for Android"
        ),
        KnownCodingApp(
            packageName = "com.foxdebug.acodefree",
            displayName = "Acode Free",
            defaultLanguage = "JavaScript",
            isOpenSource = true,
            tagline = "FOSS code editor for Android"
        ),
        KnownCodingApp(
            packageName = "com.itsaky.androidide",
            displayName = "AndroidIDE",
            defaultLanguage = "Kotlin",
            isOpenSource = true,
            tagline = "FOSS Android & Gradle IDE"
        ),
        KnownCodingApp(
            packageName = "com.tyron.code",
            displayName = "CodeAssist",
            defaultLanguage = "Java",
            isOpenSource = true,
            tagline = "FOSS Android IDE"
        ),
        KnownCodingApp(
            packageName = "com.blacksquircle.ui",
            displayName = "Squircle CE",
            defaultLanguage = "Text",
            isOpenSource = true,
            tagline = "FOSS multi-language code editor"
        ),
        KnownCodingApp(
            packageName = "com.besome.sketch.pro",
            displayName = "Sketchware Pro",
            defaultLanguage = "Java",
            isOpenSource = true,
            tagline = "FOSS Android block & Java IDE"
        ),
        KnownCodingApp(
            packageName = "io.spck",
            displayName = "Spck Editor",
            defaultLanguage = "HTML",
            isOpenSource = false,
            tagline = "Web & Git code editor"
        ),
        KnownCodingApp(
            packageName = "ru.iiec.pydroid3",
            displayName = "Pydroid 3",
            defaultLanguage = "Python",
            isOpenSource = false,
            tagline = "Python 3 IDE for Android"
        ),
        KnownCodingApp(
            packageName = "com.github.android",
            displayName = "GitHub",
            defaultLanguage = "Markdown",
            isOpenSource = false,
            tagline = "PRs, issues & code review"
        ),
        KnownCodingApp(
            packageName = "md.obsidian",
            displayName = "Obsidian",
            defaultLanguage = "Markdown",
            isOpenSource = false,
            tagline = "Docs & engineering notes"
        ),
        KnownCodingApp(
            packageName = "com.replit.app",
            displayName = "Replit",
            defaultLanguage = "TypeScript",
            isOpenSource = false,
            tagline = "Cloud IDE"
        )
    )

    private val knownByPackage: Map<String, KnownCodingApp> =
        KNOWN_APPS.associateBy { it.packageName }

    private val defaultTrackedPackages: Set<String> =
        KNOWN_APPS.mapTo(LinkedHashSet()) { it.packageName }

    private fun prefs(context: Context) =
        (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun findKnownApp(packageName: String): KnownCodingApp? = knownByPackage[packageName]

    fun getTrackedPackages(context: Context): Set<String> {
        cachedTrackedPackages?.let { return it }
        return synchronized(prefsLock) {
            cachedTrackedPackages?.let { return@synchronized it }
            val sp = prefs(context)
            val loaded = if (!sp.contains(KEY_TRACKED_PACKAGES)) {
                defaultTrackedPackages.toSet()
            } else {
                sp.getStringSet(KEY_TRACKED_PACKAGES, emptySet()).orEmpty().toSet()
            }
            cachedTrackedPackages = loaded
            loaded
        }
    }

    fun setPackageTracked(context: Context, pkg: String, tracked: Boolean) {
        val cleanPkg = pkg.trim()
        if (cleanPkg.isEmpty()) return
        synchronized(prefsLock) {
            val updated = getTrackedPackages(context).toMutableSet()
            if (tracked) updated.add(cleanPkg) else updated.remove(cleanPkg)
            val frozen = updated.toSet()
            cachedTrackedPackages = frozen
            prefs(context).edit().putStringSet(KEY_TRACKED_PACKAGES, frozen).apply()
        }
    }

    fun isTrackAllAppsEnabled(context: Context): Boolean {
        cachedTrackAllApps?.let { return it }
        return synchronized(prefsLock) {
            cachedTrackAllApps?.let { return@synchronized it }
            val loaded = prefs(context).getBoolean(KEY_TRACK_ALL_APPS, false)
            cachedTrackAllApps = loaded
            loaded
        }
    }

    fun setTrackAllAppsEnabled(context: Context, enabled: Boolean) {
        synchronized(prefsLock) {
            cachedTrackAllApps = enabled
            prefs(context).edit().putBoolean(KEY_TRACK_ALL_APPS, enabled).apply()
        }
    }

    fun isPackageTracked(context: Context, pkg: String): Boolean =
        isTrackAllAppsEnabled(context) || pkg in getTrackedPackages(context)

    fun resolveMetadata(packageName: String, appLabel: String? = null): CodingAppMeta {
        val known = knownByPackage[packageName]
        if (known != null) {
            return CodingAppMeta(
                editor = known.displayName,
                language = known.defaultLanguage,
                category = known.category
            )
        }
        return CodingAppMeta(
            editor = appLabel?.trim()?.takeIf { it.isNotEmpty() } ?: packageName,
            language = "Other",
            category = "coding"
        )
    }
}
