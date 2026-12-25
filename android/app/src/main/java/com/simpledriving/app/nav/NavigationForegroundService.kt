package com.simpledriving.app.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.simpledriving.app.MainActivity
import com.simpledriving.app.R
import com.simpledriving.app.SimpleDrivingApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Foreground location service keeping GPS tracking & calm voice guidance active
 * when the phone screen locks or while connected to Android Auto.
 */
class NavigationForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as SimpleDrivingApp).container.navigationController.stopNavigation()
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val initialNotif = buildNotification("Simple Driving", "Navigation active")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        observerJob?.cancel()
        val navController = (application as SimpleDrivingApp).container.navigationController
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        observerJob = serviceScope.launch {
            navController.state.collect { nav ->
                if (!nav.isActive) {
                    stopSelf()
                    return@collect
                }
                val distLabel = formatNavDistance(nav.distanceToNextM)
                val title = nav.nextManeuver?.text?.ifBlank { nav.destLabel } ?: nav.destLabel
                val etaMin = (nav.remainingDurationS / 60.0).roundToInt().coerceAtLeast(1)
                val body = "$distLabel · $etaMin min remaining"
                nm.notify(NOTIF_ID, buildNotification(title, body))
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Turn-by-Turn Navigation",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Active Simple Driving turn-by-turn guidance"
                setShowBadge(false)
            }
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, NavigationForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "End", stopIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.simpledriving.app.action.START_NAV"
        const val ACTION_STOP = "com.simpledriving.app.action.STOP_NAV"
        private const val CHANNEL_ID = "sd_nav_channel"
        private const val NOTIF_ID = 4101
    }
}

fun formatNavDistance(meters: Double): String {
    val m = meters.roundToInt().coerceAtLeast(0)
    return when {
        m >= 10_000 -> "${(m / 1000.0).roundToInt()} km"
        m >= 1_000 -> "%.1f km".format(m / 1000.0)
        m >= 200 -> "${(m / 50) * 50} m"
        else -> "${(m / 10) * 10} m"
    }
}
