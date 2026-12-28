package com.undeadliner.secret.push

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import androidx.annotation.StringRes
import com.undeadliner.secret.MainActivity
import com.undeadliner.secret.R

private const val CHANNEL = "requests"
private const val ID = 1

@StringRes
private fun titleOf(kind: AskKind): Int = when (kind) {
    AskKind.Request -> R.string.push_request
    AskKind.Computer -> R.string.push_computer
}

/** The notification: a request or a new computer, and nothing about whose or for what (AP-3.1). */
class AskNotice(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun isAllowed(): Boolean = manager.areNotificationsEnabled() && hasPermission()

    fun show(kind: AskKind) {
        if (!isAllowed()) {
            return
        }
        val name = context.getString(R.string.channel_requests)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_HIGH))
        val open = Intent(context, MainActivity::class.java)
            .setAction(SHOW_REQUESTS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        manager.notify(
            ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_key)
                .setContentTitle(context.getString(titleOf(kind)))
                .setContentText(context.getString(R.string.push_text))
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clear(): Unit = manager.cancel(ID)

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || context.checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED

    companion object {
        const val SHOW_REQUESTS: String = "com.undeadliner.secret.SHOW_REQUESTS"
    }
}
