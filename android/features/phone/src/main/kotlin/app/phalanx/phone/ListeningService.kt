package app.phalanx.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.phalanx.designsystem.R as DesignR

/**
 * Keeps the app running while it listens. People compare the code in a call or another app, and Android would soon stop
 * this one. It does nothing itself, and ends with the listening or when the app is swiped away.
 */
class ListeningService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Listening", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(DesignR.drawable.ic_launcher_foreground)
            .setContentTitle("Listening for messages")
            .setContentText("Tap to open. Switch it off in the app.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(1, notification)
            }
        } catch (_: IllegalStateException) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "listening"

        fun set(context: Context, isOn: Boolean) {
            val intent = Intent(context, ListeningService::class.java)
            try {
                if (isOn) context.startService(intent) else context.stopService(intent)
            } catch (_: IllegalStateException) {
                // The app isn't on screen any more. It listens until Android stops it.
            }
        }
    }
}
