package com.partofcosmos.lookout.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.partofcosmos.lookout.MainActivity
import com.partofcosmos.lookout.protocol.SessionLifecycleStatus
import com.partofcosmos.lookout.protocol.SessionTimerRatchet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Native Android Quick Settings Tile (impossible on PC Lookout!):
 * Shows live REC / PAUSED timer right in the notification shade, toggles Pause/Resume on tap,
 * or launches Lookout Studio when idle.
 */
class LookoutTileService : TileService() {

    private var tileScope: CoroutineScope? = null
    private var lastTileState: Int = -1
    private var lastTileStatus: SessionLifecycleStatus? = null
    private var lastTileLabel: String? = null
    private var lastTileSubtitle: String? = null

    override fun onStartListening() {
        super.onStartListening()
        tileScope?.cancel()
        lastTileState = -1
        lastTileStatus = null
        lastTileLabel = null
        lastTileSubtitle = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        tileScope = scope
        syncTile()
        scope.launch {
            LookoutCaptureService.state.collect {
                syncTile()
            }
        }
    }

    override fun onStopListening() {
        tileScope?.cancel()
        tileScope = null
        super.onStopListening()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val s = LookoutCaptureService.state.value
        when (s.status) {
            SessionLifecycleStatus.ACTIVE -> {
                LookoutCaptureService.sendCommand(this, LookoutCaptureService.ACTION_PAUSE)
            }
            SessionLifecycleStatus.PAUSED -> {
                LookoutCaptureService.sendCommand(this, LookoutCaptureService.ACTION_RESUME)
            }
            else -> {
                launchMainActivityAndCollapse()
            }
        }
        syncTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchMainActivityAndCollapse() {
        val launch = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    0,
                    launch,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launch)
            }
        }
    }

    private fun sendCommandSafe(action: String) {
        val sent = runCatching {
            val intent = Intent(this, LookoutCaptureService::class.java).apply {
                this.action = action
            }
            startService(intent)
            true
        }.getOrDefault(false)
        if (sent) return

        val fgsStarted = try {
            val intent = Intent(this, LookoutCaptureService::class.java).apply {
                this.action = action
                putExtra(LookoutCaptureService.EXTRA_STARTED_AS_FGS, true)
            }
            ContextCompat.startForegroundService(this, intent)
            true
        } catch (_: Throwable) {
            false
        }
        if (!fgsStarted) {
            launchMainActivityAndCollapse()
        }
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val s = LookoutCaptureService.state.value
        val desiredState: Int
        val desiredLabel: String
        val desiredSubtitle: String
        when (s.status) {
            SessionLifecycleStatus.ACTIVE -> {
                desiredState = Tile.STATE_ACTIVE
                desiredLabel = "REC ${SessionTimerRatchet.formatDuration(s.displaySeconds)}"
                desiredSubtitle = "${s.screenshotCount} frames \u00B7 Tap to pause"
            }
            SessionLifecycleStatus.PAUSED -> {
                desiredState = Tile.STATE_INACTIVE
                desiredLabel = "Lookout Paused"
                desiredSubtitle = "${SessionTimerRatchet.formatDuration(s.displaySeconds)} \u00B7 Tap to resume"
            }
            else -> {
                desiredState = Tile.STATE_INACTIVE
                desiredLabel = "Lookout"
                desiredSubtitle = "Tap to start timelapse"
            }
        }
        if (desiredState == lastTileState &&
            s.status == lastTileStatus &&
            desiredLabel == lastTileLabel &&
            desiredSubtitle == lastTileSubtitle
        ) {
            return
        }
        lastTileState = desiredState
        lastTileStatus = s.status
        lastTileLabel = desiredLabel
        lastTileSubtitle = desiredSubtitle

        tile.state = desiredState
        tile.label = desiredLabel
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = desiredSubtitle
        }
        tile.updateTile()
    }
}
