package com.partofcosmos.lookout.capture

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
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

    override fun onStartListening() {
        super.onStartListening()
        tileScope?.cancel()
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
                val launch = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        4042,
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
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val s = LookoutCaptureService.state.value
        when (s.status) {
            SessionLifecycleStatus.ACTIVE -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "REC ${SessionTimerRatchet.formatDuration(s.displaySeconds)}"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "${s.screenshotCount} frames \u00B7 Tap to pause"
                }
            }
            SessionLifecycleStatus.PAUSED -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Lookout Paused"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "${SessionTimerRatchet.formatDuration(s.displaySeconds)} \u00B7 Tap to resume"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Lookout"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Tap to start timelapse"
                }
            }
        }
        tile.updateTile()
    }
}
