package ai.engiloop.app.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps the app process alive and holds a wake-lock while the engine runs,
 * preventing OEM battery managers from suspending background tasks.
 */
class EngineService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "engiloop:engine_service")?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L) // 6 hours safety timeout
            }
        }
        promoteToForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForeground()
        return START_NOT_STICKY
    }

    private fun promoteToForeground() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Engine", NotificationManager.IMPORTANCE_LOW))
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("EngiLoop engine is running")
                .setContentText("The local OpenCode engine stays active while you work.")
                .setOngoing(true)
                .build()
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        }
    }

    /**
     * Android 15+ allows a dataSync foreground service about 6 hours a day. When that runs
     * out the system calls this, and the service must leave the foreground within seconds
     * or the app crashes (ForegroundServiceDidNotStopInTimeException). The engine process
     * keeps running; Android may just reclaim it sooner while the app is in the background.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "engine"
        private const val NOTIFICATION_ID = 42
    }
}
