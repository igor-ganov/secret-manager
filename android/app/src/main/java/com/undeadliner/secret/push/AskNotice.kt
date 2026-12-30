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
import com.undeadliner.secret.R

private const val CHANNEL = "requests"
private const val ID = 1
private const val TERMINAL_ID = 3

@StringRes
private fun titleOf(kind: AskKind): Int = when (kind) {
    AskKind.Request -> R.string.push_request
    AskKind.Computer -> R.string.push_computer
    AskKind.Terminal -> R.string.push_terminal
}

@StringRes
private fun textOf(kind: AskKind): Int = if (kind == AskKind.Terminal) R.string.push_terminal_text else R.string.push_text

private fun doorOf(kind: AskKind): String = if (kind == AskKind.Terminal) AskNotice.TERMINAL_DOOR else AskNotice.DOOR

private fun idOf(kind: AskKind): Int = if (kind == AskKind.Terminal) TERMINAL_ID else ID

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
        val open = Intent().setClassName(context, doorOf(kind))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        manager.notify(
            idOf(kind),
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_key)
                .setContentTitle(context.getString(titleOf(kind)))
                .setContentText(context.getString(textOf(kind)))
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun clear(): Unit = manager.cancel(ID)

    fun clearTerminal(): Unit = manager.cancel(TERMINAL_ID)

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || context.checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED

    companion object {
        /** Another name of the main window in the manifest, not exported. */
        const val DOOR: String = "com.undeadliner.secret.FromNotification"
        const val TERMINAL_DOOR: String = "com.undeadliner.secret.FromTerminalNotification"
    }
}
