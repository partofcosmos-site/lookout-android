package com.partofcosmos.lookout.recall

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.partofcosmos.lookout.ui.LookoutIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// Matches CalmTheme matte graphite tokens in MainActivity.kt (kept private to avoid cross-file coupling).
private object RecallCalmTokens {
    val Canvas = Color(0xFF101116)
    val Surface = Color(0xFF181A22)
    val SurfaceHigh = Color(0xFF222530)
    val Divider = Color(0xFF242733)
    val InkPrimary = Color(0xFFF3F4F6)
    val InkSecondary = Color(0xFF9398AA)
    val InkMuted = Color(0xFF5F6476)
    val Crimson = Color(0xFFEC3750)
    val CrimsonSoft = Color(0xFF2E151B)
    val Mint = Color(0xFF22C55E)
    val MintSoft = Color(0xFF13261C)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0xFF292011)
}

private object RecallIcons {
    val ShieldLock: ImageVector by lazy {
        ImageVector.Builder("RecallShieldLock", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                lineTo(19f, 6f)
                verticalLineTo(11.5f)
                curveTo(19f, 16.2f, 16f, 19.6f, 12f, 21f)
                curveTo(8f, 19.6f, 5f, 16.2f, 5f, 11.5f)
                verticalLineTo(6f)
                close()
                moveTo(9.5f, 11.5f)
                horizontalLineTo(14.5f)
                verticalLineTo(15f)
                horizontalLineTo(9.5f)
                close()
                moveTo(10.5f, 11.5f)
                verticalLineTo(10f)
                arcTo(1.5f, 1.5f, 0f, false, true, 13.5f, 10f)
                verticalLineTo(11.5f)
            }
        }.build()
    }

    val Search: ImageVector by lazy {
        ImageVector.Builder("RecallSearch", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 4f)
                arcTo(7f, 7f, 0f, true, true, 10.99f, 4f)
                close()
                moveTo(16.2f, 16.2f)
                lineTo(20.5f, 20.5f)
            }
        }.build()
    }

    val Close: ImageVector by lazy {
        ImageVector.Builder("RecallClose", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }.build()
    }

    val Trash: ImageVector by lazy {
        ImageVector.Builder("RecallTrash", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f)
                horizontalLineTo(20f)
                moveTo(9f, 7f)
                verticalLineTo(4.5f)
                horizontalLineTo(15f)
                verticalLineTo(7f)
                moveTo(6.5f, 7f)
                lineTo(7.5f, 19.5f)
                horizontalLineTo(16.5f)
                lineTo(17.5f, 7f)
                moveTo(10f, 11f)
                verticalLineTo(16f)
                moveTo(14f, 11f)
                verticalLineTo(16f)
            }
        }.build()
    }

    val Attach: ImageVector by lazy {
        ImageVector.Builder("RecallAttach", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(16.5f, 7.5f)
                lineTo(9.2f, 14.8f)
                arcTo(2.2f, 2.2f, 0f, false, false, 12.3f, 17.9f)
                lineTo(19.6f, 10.6f)
                arcTo(4f, 4f, 0f, false, false, 13.9f, 4.9f)
                lineTo(6.6f, 12.2f)
                arcTo(5.8f, 5.8f, 0f, false, false, 14.8f, 20.4f)
                lineTo(20.5f, 14.7f)
            }
        }.build()
    }
}

private const val SEARCH_DEBOUNCE_MS = 220L
private const val TIMELINE_MAX_FRAMES = 100
private const val SEARCH_RESULT_LIMIT = 40
private const val BYTES_PER_MIB = 1024.0 * 1024.0

/**
 * Self-contained Jetpack Compose screen for Lookout Recall v3.1.
 *
 * Features:
 * 1. Privacy-first header with local-only AES-256-GCM badge, active storage stats
 *    (used MB / 500 MB cap, 24h retention), and a confirmed "Wipe Vault" action.
 * 2. Debounced FTS5 search bar querying [RecallIndexStore] via [sanitizeFtsQuery].
 * 3. Interactive timeline scrubber slider across captured frames/segments with
 *    timestamp & app package pill.
 * 4. Search hit cards displaying redacted OCR snippets and an
 *    "Attach snippet to Lookout session" button callback ([onAttachSnippet]).
 */
@Composable
fun RecallScreen(
    indexStore: RecallIndexStore,
    modifier: Modifier = Modifier,
    retentionConfig: RecallRetentionConfig = RecallRetentionConfig(),
    vaultCrypto: RecallVaultCrypto? = null,
    onAttachSnippet: (RecallSearchHit) -> Unit = {},
    onVaultWiped: ((shreddedChunkCount: Int) -> Unit)? = null
) {
    val crypto = vaultCrypto ?: remember { RecallVaultCrypto() }
    val coroutineScope = rememberCoroutineScope()

    var storageStats by remember {
        mutableStateOf(
            RecallStorageStats(
                frameCount = 0L,
                distinctChunkCount = 0L,
                totalChunkBytes = 0L,
                oldestTimestampMs = null,
                newestTimestampMs = null
            )
        )
    }
    var timelineFrames by remember { mutableStateOf<List<RecallFrameRecord>>(emptyList()) }
    var scrubberPosition by remember { mutableFloatStateOf(0f) }

    var rawQuery by remember { mutableStateOf("") }
    var sanitizedPreview by remember { mutableStateOf("") }
    var selectedPackageFilter by remember { mutableStateOf<String?>(null) }
    var searchHits by remember { mutableStateOf<List<RecallSearchHit>>(emptyList()) }
    var isLoadingVault by remember { mutableStateOf(true) }
    var isSearching by remember { mutableStateOf(false) }

    var showWipeConfirmDialog by remember { mutableStateOf(false) }
    var isWiping by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var attachedFrameId by remember { mutableLongStateOf(-1L) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    // Initial load & manual refresh of vault stats and chronological timeline frames.
    LaunchedEffect(indexStore, reloadNonce) {
        isLoadingVault = true
        val (stats, chronologicalFrames) = withContext(Dispatchers.IO) {
            val loadedStats = indexStore.getStorageStats()
            val recent = indexStore.listRecentFrames(limit = TIMELINE_MAX_FRAMES)
                .asReversed() // Oldest -> Newest for left-to-right timeline scrubbing
            loadedStats to recent
        }
        storageStats = stats
        timelineFrames = chronologicalFrames
        scrubberPosition = if (chronologicalFrames.isNotEmpty()) {
            chronologicalFrames.lastIndex.toFloat()
        } else {
            0f
        }
        isLoadingVault = false
    }

    // Debounced FTS5 search using RecallModels.kt top-level sanitizeFtsQuery().
    LaunchedEffect(indexStore, rawQuery, selectedPackageFilter, reloadNonce) {
        val trimmed = rawQuery.trim()
        val sanitized = sanitizeFtsQuery(trimmed)
        sanitizedPreview = sanitized

        if (trimmed.isEmpty()) {
            searchHits = emptyList()
            isSearching = false
            return@LaunchedEffect
        }

        if (sanitized.isEmpty()) {
            searchHits = emptyList()
            isSearching = false
            return@LaunchedEffect
        }

        isSearching = true
        delay(SEARCH_DEBOUNCE_MS)

        val hits = withContext(Dispatchers.IO) {
            indexStore.search(
                rawQuery = trimmed,
                limit = SEARCH_RESULT_LIMIT,
                appPackageFilter = selectedPackageFilter
            )
        }
        searchHits = hits
        isSearching = false
    }

    val activeFrameIndex = if (timelineFrames.isEmpty()) {
        -1
    } else {
        scrubberPosition.roundToInt().coerceIn(0, timelineFrames.lastIndex)
    }
    val activeFrame = timelineFrames.getOrNull(activeFrameIndex)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RecallCalmTokens.Canvas)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // (1) Privacy-first header with AES-256-GCM badge, storage stats, and Wipe Vault action
            item(key = "recall_header") {
                RecallPrivacyHeaderCard(
                    stats = storageStats,
                    retentionConfig = retentionConfig,
                    isLoading = isLoadingVault,
                    isWiping = isWiping,
                    onRefresh = {
                        statusBanner = null
                        reloadNonce++
                    },
                    onRequestWipe = { showWipeConfirmDialog = true }
                )
            }

            if (statusBanner != null) {
                item(key = "recall_status_banner") {
                    Surface(
                        color = RecallCalmTokens.MintSoft,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RecallCalmTokens.Mint.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = statusBanner.orEmpty(),
                                color = RecallCalmTokens.Mint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Dismiss",
                                color = RecallCalmTokens.InkSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { statusBanner = null }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            // (2) Debounced FTS5 search bar
            item(key = "recall_search_bar") {
                RecallSearchBarCard(
                    query = rawQuery,
                    sanitizedQuery = sanitizedPreview,
                    selectedPackageFilter = selectedPackageFilter,
                    isSearching = isSearching,
                    onQueryChange = { rawQuery = it },
                    onClearQuery = { rawQuery = "" },
                    onClearPackageFilter = { selectedPackageFilter = null }
                )
            }

            // (3) Interactive timeline scrubber slider across captured frames/segments
            item(key = "recall_timeline_scrubber") {
                RecallTimelineScrubberCard(
                    frames = timelineFrames,
                    activeIndex = activeFrameIndex,
                    sliderValue = scrubberPosition,
                    activeFrame = activeFrame,
                    selectedPackageFilter = selectedPackageFilter,
                    attachedFrameId = attachedFrameId,
                    onSliderValueChange = { scrubberPosition = it },
                    onTogglePackageFilter = { pkg ->
                        selectedPackageFilter = if (selectedPackageFilter == pkg) null else pkg
                    },
                    onAttachFrame = { frame ->
                        val hit = RecallSearchHit(
                            frameId = frame.id,
                            timestampMs = frame.timestampMs,
                            packageName = frame.packageName,
                            appLabel = frame.appLabel,
                            snippet = frame.ocrText.take(280),
                            segmentId = frame.segmentId,
                            offsetMs = frame.offsetMs,
                            rankScore = 0.0
                        )
                        attachedFrameId = frame.id
                        onAttachSnippet(hit)
                        statusBanner = "Attached frame snippet from ${formatAppDisplayName(frame.appLabel, frame.packageName)}."
                    }
                )
            }

            // (4) Search hit cards section header + cards
            item(key = "recall_results_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val sectionTitle = when {
                        rawQuery.isBlank() -> "FTS5 SEARCH RESULTS"
                        isSearching -> "SEARCHING VAULT..."
                        else -> "SEARCH HITS (${searchHits.size})"
                    }
                    Text(
                        text = sectionTitle,
                        color = RecallCalmTokens.InkMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp
                    )
                    if (sanitizedPreview.isNotEmpty()) {
                        Text(
                            text = sanitizedPreview,
                            color = RecallCalmTokens.InkMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                }
            }

            when {
                rawQuery.isBlank() -> {
                    item(key = "recall_search_prompt") {
                        RecallEmptyStateCard(
                            title = "Search your local screen memory",
                            subtitle = "Type keywords, app names, or error text above to query the on-device FTS5 index, or scrub the timeline to attach any captured frame."
                        )
                    }
                }
                sanitizedPreview.isEmpty() -> {
                    item(key = "recall_invalid_query") {
                        RecallEmptyStateCard(
                            title = "No searchable tokens",
                            subtitle = "Enter letters or numbers to run a sanitized FTS5 prefix search."
                        )
                    }
                }
                isSearching -> {
                    item(key = "recall_searching_state") {
                        Surface(
                            color = RecallCalmTokens.Surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, RecallCalmTokens.Divider),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = RecallCalmTokens.Crimson
                                )
                                Text(
                                    text = "Querying encrypted Recall FTS5 index...",
                                    color = RecallCalmTokens.InkSecondary,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
                searchHits.isEmpty() -> {
                    item(key = "recall_no_hits") {
                        RecallEmptyStateCard(
                            title = "No matching frames",
                            subtitle = if (selectedPackageFilter != null) {
                                "No redacted OCR hits matched \"$rawQuery\" inside $selectedPackageFilter."
                            } else {
                                "No redacted OCR hits matched \"$rawQuery\" in the active retention window."
                            }
                        )
                    }
                }
                else -> {
                    items(
                        items = searchHits,
                        key = { hit -> "hit_${hit.frameId}_${hit.timestampMs}" }
                    ) { hit ->
                        RecallSearchHitCard(
                            hit = hit,
                            isAttached = attachedFrameId == hit.frameId,
                            onAttachClick = {
                                attachedFrameId = hit.frameId
                                onAttachSnippet(hit)
                                statusBanner = "Attached snippet from ${formatAppDisplayName(hit.appLabel, hit.packageName)} to Lookout session."
                            },
                            onJumpToTimeline = {
                                val idx = timelineFrames.indexOfFirst { it.id == hit.frameId }
                                if (idx >= 0) {
                                    scrubberPosition = idx.toFloat()
                                }
                            }
                        )
                    }
                }
            }

            item(key = "recall_bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showWipeConfirmDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isWiping) showWipeConfirmDialog = false
            },
            containerColor = RecallCalmTokens.Surface,
            titleContentColor = RecallCalmTokens.InkPrimary,
            textContentColor = RecallCalmTokens.InkSecondary,
            title = {
                Text(
                    text = "Wipe Recall Vault?",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp
                )
            },
            text = {
                Text(
                    text = "This permanently deletes all ${storageStats.frameCount} indexed OCR frames and cryptographically shreds ${storageStats.distinctChunkCount} encrypted AES-256-GCM segment(s) (${formatMb(storageStats.totalChunkBytes)} MB) from local storage. This cannot be undone.",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                Button(
                    enabled = !isWiping,
                    onClick = {
                        isWiping = true
                        coroutineScope.launch {
                            val shreddedCount = withContext(Dispatchers.IO) {
                                val evictedPaths = indexStore.clearAll { chunkPath ->
                                    runCatching { crypto.shredFile(File(chunkPath)) }
                                }
                                evictedPaths.size
                            }
                            isWiping = false
                            showWipeConfirmDialog = false
                            rawQuery = ""
                            selectedPackageFilter = null
                            searchHits = emptyList()
                            timelineFrames = emptyList()
                            scrubberPosition = 0f
                            attachedFrameId = -1L
                            statusBanner = if (shreddedCount > 0) {
                                "Vault wiped — $shreddedCount encrypted segment(s) shredded."
                            } else {
                                "Vault wiped — local FTS5 index cleared."
                            }
                            onVaultWiped?.invoke(shreddedCount)
                            reloadNonce++
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RecallCalmTokens.Crimson,
                        contentColor = Color.White
                    )
                ) {
                    Text(if (isWiping) "Shredding..." else "Wipe Vault")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isWiping,
                    onClick = { showWipeConfirmDialog = false }
                ) {
                    Text("Cancel", color = RecallCalmTokens.InkSecondary)
                }
            }
        )
    }
}

@Composable
private fun RecallPrivacyHeaderCard(
    stats: RecallStorageStats,
    retentionConfig: RecallRetentionConfig,
    isLoading: Boolean,
    isWiping: Boolean,
    onRefresh: () -> Unit,
    onRequestWipe: () -> Unit
) {
    val capMb = (retentionConfig.maxStorageBytes / BYTES_PER_MIB).coerceAtLeast(1.0)
    val usedMb = (stats.totalChunkBytes.coerceAtLeast(0L) / BYTES_PER_MIB)
    val usageFraction = (usedMb / capMb).toFloat().coerceIn(0f, 1f)
    val retentionHours = (retentionConfig.maxAgeMs / (60L * 60L * 1000L)).coerceAtLeast(1L)

    val usageColor = when {
        usageFraction >= 0.85f -> RecallCalmTokens.Crimson
        usageFraction >= 0.65f -> RecallCalmTokens.Amber
        else -> RecallCalmTokens.Mint
    }

    Surface(
        color = RecallCalmTokens.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, RecallCalmTokens.Divider),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Lookout Recall",
                        color = RecallCalmTokens.InkPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    // Local-only AES-256-GCM badge
                    Surface(
                        color = RecallCalmTokens.MintSoft,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, RecallCalmTokens.Mint.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = RecallIcons.ShieldLock,
                                contentDescription = "Local AES-256-GCM encryption",
                                tint = RecallCalmTokens.Mint,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "LOCAL-ONLY • AES-256-GCM",
                                color = RecallCalmTokens.Mint,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !isLoading && !isWiping,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = LookoutIcons.Refresh,
                            contentDescription = "Refresh vault stats",
                            tint = RecallCalmTokens.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    OutlinedButton(
                        onClick = onRequestWipe,
                        enabled = !isWiping,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, RecallCalmTokens.Crimson.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = RecallCalmTokens.CrimsonSoft,
                            contentColor = RecallCalmTokens.Crimson
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = RecallIcons.Trash,
                            contentDescription = null,
                            tint = RecallCalmTokens.Crimson,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Wipe Vault",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            HorizontalDivider(color = RecallCalmTokens.Divider)

            // Active storage stats (used MB / 500 MB cap, 24h retention)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${formatMb(stats.totalChunkBytes)} / ${capMb.roundToInt()} MB cap",
                        color = RecallCalmTokens.InkPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${retentionHours}h rolling retention",
                        color = RecallCalmTokens.InkSecondary,
                        fontSize = 12.sp
                    )
                }

                LinearProgressIndicator(
                    progress = { usageFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = usageColor,
                    trackColor = RecallCalmTokens.SurfaceHigh
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${stats.frameCount} indexed frames • ${stats.distinctChunkCount} encrypted segments",
                        color = RecallCalmTokens.InkMuted,
                        fontSize = 11.sp
                    )
                    if (stats.newestTimestampMs != null) {
                        Text(
                            text = "Latest ${formatClockTime(stats.newestTimestampMs)}",
                            color = RecallCalmTokens.InkMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecallSearchBarCard(
    query: String,
    sanitizedQuery: String,
    selectedPackageFilter: String?,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onClearPackageFilter: () -> Unit
) {
    Surface(
        color = RecallCalmTokens.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, RecallCalmTokens.Divider),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        text = "Search redacted OCR text (FTS5)...",
                        color = RecallCalmTokens.InkMuted,
                        fontSize = 14.sp
                    )
                },
                leadingIcon = {
                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = RecallCalmTokens.Crimson
                        )
                    } else {
                        Icon(
                            imageVector = RecallIcons.Search,
                            contentDescription = "Search vault",
                            tint = RecallCalmTokens.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = onClearQuery) {
                            Icon(
                                imageVector = RecallIcons.Close,
                                contentDescription = "Clear search",
                                tint = RecallCalmTokens.InkSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = RecallCalmTokens.SurfaceHigh,
                    unfocusedContainerColor = RecallCalmTokens.SurfaceHigh,
                    focusedBorderColor = RecallCalmTokens.Crimson,
                    unfocusedBorderColor = RecallCalmTokens.Divider,
                    focusedTextColor = RecallCalmTokens.InkPrimary,
                    unfocusedTextColor = RecallCalmTokens.InkPrimary,
                    cursorColor = RecallCalmTokens.Crimson
                )
            )

            if (selectedPackageFilter != null || sanitizedQuery.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (selectedPackageFilter != null) {
                        Surface(
                            color = RecallCalmTokens.AmberSoft,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, RecallCalmTokens.Amber.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onClearPackageFilter() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = "App: $selectedPackageFilter",
                                    color = RecallCalmTokens.Amber,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = RecallIcons.Close,
                                    contentDescription = "Clear app filter",
                                    tint = RecallCalmTokens.Amber,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Prefix FTS5 active",
                            color = RecallCalmTokens.InkMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecallTimelineScrubberCard(
    frames: List<RecallFrameRecord>,
    activeIndex: Int,
    sliderValue: Float,
    activeFrame: RecallFrameRecord?,
    selectedPackageFilter: String?,
    attachedFrameId: Long,
    onSliderValueChange: (Float) -> Unit,
    onTogglePackageFilter: (String) -> Unit,
    onAttachFrame: (RecallFrameRecord) -> Unit
) {
    Surface(
        color = RecallCalmTokens.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, RecallCalmTokens.Divider),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "TIMELINE SCRUBBER",
                    color = RecallCalmTokens.InkMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                if (frames.isNotEmpty() && activeIndex >= 0) {
                    Text(
                        text = "Frame ${activeIndex + 1} / ${frames.size}",
                        color = RecallCalmTokens.InkSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (activeFrame == null) {
                Text(
                    text = "No captured Recall frames yet. Start a session with Recall enabled to populate the local encrypted timeline.",
                    color = RecallCalmTokens.InkMuted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            } else {
                // Timestamp & App Package Pill row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Timestamp pill
                    Surface(
                        color = RecallCalmTokens.SurfaceHigh,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, RecallCalmTokens.Divider)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(RecallCalmTokens.Crimson)
                            )
                            Text(
                                text = formatFullTimestamp(activeFrame.timestampMs),
                                color = RecallCalmTokens.InkPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    // App package pill (tap to filter FTS5 search by this package)
                    val isFiltered = selectedPackageFilter == activeFrame.packageName
                    Surface(
                        color = if (isFiltered) RecallCalmTokens.AmberSoft else RecallCalmTokens.SurfaceHigh,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isFiltered) RecallCalmTokens.Amber.copy(alpha = 0.5f) else RecallCalmTokens.Divider
                        ),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onTogglePackageFilter(activeFrame.packageName) }
                    ) {
                        Text(
                            text = formatAppPillLabel(activeFrame.appLabel, activeFrame.packageName),
                            color = if (isFiltered) RecallCalmTokens.Amber else RecallCalmTokens.InkSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // Interactive Slider across captured frames/segments
                val canScrub = frames.size > 1
                Slider(
                    value = if (canScrub) sliderValue.coerceIn(0f, frames.lastIndex.toFloat()) else 0f,
                    onValueChange = { if (canScrub) onSliderValueChange(it) },
                    enabled = canScrub,
                    valueRange = if (canScrub) 0f..frames.lastIndex.toFloat() else 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = RecallCalmTokens.Crimson,
                        activeTrackColor = RecallCalmTokens.Crimson,
                        inactiveTrackColor = RecallCalmTokens.SurfaceHigh,
                        disabledThumbColor = RecallCalmTokens.InkMuted,
                        disabledActiveTrackColor = RecallCalmTokens.Divider,
                        disabledInactiveTrackColor = RecallCalmTokens.SurfaceHigh
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Timeline boundary timestamps
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatClockTime(frames.first().timestampMs),
                        color = RecallCalmTokens.InkMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "seg ${shortSegmentId(activeFrame.segmentId)} • +${formatOffset(activeFrame.offsetMs)}",
                        color = RecallCalmTokens.InkMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = formatClockTime(frames.last().timestampMs),
                        color = RecallCalmTokens.InkMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // Scrubbed frame redacted OCR preview
                Surface(
                    color = RecallCalmTokens.SurfaceHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = activeFrame.windowTitle.ifBlank {
                                    formatAppDisplayName(activeFrame.appLabel, activeFrame.packageName)
                                },
                                color = RecallCalmTokens.InkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (activeFrame.redacted) {
                                Surface(
                                    color = RecallCalmTokens.AmberSoft,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "PII REDACTED",
                                        color = RecallCalmTokens.Amber,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = formatRedactedSnippet(activeFrame.ocrText.ifBlank { "(No OCR text captured)" }),
                            color = RecallCalmTokens.InkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            val isAttached = attachedFrameId == activeFrame.id
                            TextButton(
                                onClick = { onAttachFrame(activeFrame) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    imageVector = if (isAttached) LookoutIcons.CheckCircle else RecallIcons.Attach,
                                    contentDescription = null,
                                    tint = if (isAttached) RecallCalmTokens.Mint else RecallCalmTokens.Crimson,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (isAttached) "Attached to session" else "Attach frame snippet",
                                    color = if (isAttached) RecallCalmTokens.Mint else RecallCalmTokens.Crimson,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecallSearchHitCard(
    hit: RecallSearchHit,
    isAttached: Boolean,
    onAttachClick: () -> Unit,
    onJumpToTimeline: () -> Unit
) {
    Surface(
        color = RecallCalmTokens.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (isAttached) RecallCalmTokens.Mint.copy(alpha = 0.45f) else RecallCalmTokens.Divider
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top metadata row: app package pill + timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    color = RecallCalmTokens.SurfaceHigh,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, RecallCalmTokens.Divider),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onJumpToTimeline() }
                ) {
                    Text(
                        text = formatAppPillLabel(hit.appLabel, hit.packageName),
                        color = RecallCalmTokens.InkPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = formatFullTimestamp(hit.timestampMs),
                    color = RecallCalmTokens.InkSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Redacted OCR snippet with FTS5 [match] and [REDACTED] highlights
            Surface(
                color = RecallCalmTokens.SurfaceHigh,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = formatRedactedSnippet(hit.snippet.ifBlank { "(Matched metadata)" }),
                    color = RecallCalmTokens.InkPrimary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(11.dp)
                )
            }

            // Footer: segment info + "Attach snippet to Lookout session" button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "seg ${shortSegmentId(hit.segmentId)} • +${formatOffset(hit.offsetMs)}",
                    color = RecallCalmTokens.InkMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Button(
                    onClick = onAttachClick,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAttached) RecallCalmTokens.MintSoft else RecallCalmTokens.Crimson,
                        contentColor = if (isAttached) RecallCalmTokens.Mint else Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Icon(
                        imageVector = if (isAttached) LookoutIcons.CheckCircle else RecallIcons.Attach,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isAttached) "Attached to Lookout session" else "Attach snippet to Lookout session",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun RecallEmptyStateCard(
    title: String,
    subtitle: String
) {
    Surface(
        color = RecallCalmTokens.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, RecallCalmTokens.Divider),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                color = RecallCalmTokens.InkPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                color = RecallCalmTokens.InkSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
        }
    }
}

/**
 * Renders FTS5 `snippet(..., '[', ']', '...', 16)` output and PII redaction placeholders:
 * - `[REDACTED...]` tokens are rendered in Amber monospace.
 * - Other `[term]` FTS5 match highlights are rendered bold in CrimsonSoft/InkPrimary.
 */
private fun formatRedactedSnippet(rawSnippet: String): AnnotatedString {
    return buildAnnotatedString {
        var idx = 0
        val len = rawSnippet.length
        while (idx < len) {
            val open = rawSnippet.indexOf('[', startIndex = idx)
            if (open < 0) {
                append(rawSnippet.substring(idx))
                break
            }
            val close = rawSnippet.indexOf(']', startIndex = open + 1)
            if (close < 0) {
                append(rawSnippet.substring(idx))
                break
            }
            if (open > idx) {
                append(rawSnippet.substring(idx, open))
            }
            val inside = rawSnippet.substring(open + 1, close)
            if (inside.startsWith("REDACTED", ignoreCase = true)) {
                withStyle(
                    SpanStyle(
                        color = RecallCalmTokens.Amber,
                        background = RecallCalmTokens.AmberSoft,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append("[$inside]")
                }
            } else {
                withStyle(
                    SpanStyle(
                        color = RecallCalmTokens.InkPrimary,
                        background = RecallCalmTokens.CrimsonSoft,
                        fontWeight = FontWeight.Bold
                    )
                ) {
                    append(inside)
                }
            }
            idx = close + 1
        }
    }
}

private fun formatMb(bytes: Long): String {
    val mb = bytes.coerceAtLeast(0L) / BYTES_PER_MIB
    return String.format(Locale.US, "%.1f", mb)
}

private fun formatClockTime(timestampMs: Long): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return fmt.format(Date(timestampMs))
}

private fun formatFullTimestamp(timestampMs: Long): String {
    val fmt = SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault())
    return fmt.format(Date(timestampMs))
}

private fun formatOffset(offsetMs: Long): String {
    val totalSec = (offsetMs.coerceAtLeast(0L) / 1000L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return if (mins > 0L) {
        String.format(Locale.US, "%dm%02ds", mins, secs)
    } else {
        "${secs}s"
    }
}

private fun formatAppDisplayName(appLabel: String, packageName: String): String {
    if (appLabel.isNotBlank()) return appLabel
    return packageName.substringAfterLast('.').ifBlank { packageName }
}

private fun formatAppPillLabel(appLabel: String, packageName: String): String {
    return if (appLabel.isNotBlank() && !appLabel.equals(packageName, ignoreCase = true)) {
        "$appLabel • $packageName"
    } else {
        packageName
    }
}

private fun shortSegmentId(segmentId: String): String {
    val base = segmentId.substringAfterLast('/').substringAfterLast('\\')
    return if (base.length <= 12) base else base.take(12)
}
