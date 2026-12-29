package com.undeadliner.secret.signin

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.undeadliner.secret.R

private const val CHANNEL = "sign-in"
private const val ID = 2

/**
 * Keeps the application awake behind the browser. Without it the system freezes a hidden application after about a minute, and the
 * browser's answer finds nobody. The system itself ends it after three minutes.
 */
class SignInWait : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(ID, notice(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else {
                startForeground(ID, notice())
            }
        } catch (_: ForegroundServiceStartNotAllowedException) {
            /* The application is hidden already: the sign-in goes on for as long as the system lets it. */
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int): Unit = stopSelf()

    private fun notice(): Notification {
        val name = getString(R.string.channel_sign_in)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_sign_in).setContentTitle(getString(R.string.sign_in_waits)).build()
    }

    companion object {
        /** Only while the application is on the screen. */
        fun start(context: Context) {
            context.startService(Intent(context, SignInWait::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SignInWait::class.java))
        }
    }
}
