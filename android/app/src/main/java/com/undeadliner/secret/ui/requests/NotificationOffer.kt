package com.undeadliner.secret.ui.requests

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import android.os.Build.VERSION_CODES.TIRAMISU
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.undeadliner.secret.R
import com.undeadliner.secret.push.AskNotice
import com.undeadliner.secret.ui.Banner
import kotlinx.coroutines.launch

/** Asked for here, where the owner sees what it is for. A phone that no longer asks by itself opens its own settings. */
@Composable
fun NotificationOffer(notice: AskNotice) {
    val context = LocalContext.current
    var isAllowed by remember { mutableStateOf(notice.isAllowed()) }
    LifecycleResumeEffect(Unit) {
        isAllowed = notice.isAllowed()
        onPauseOrDispose {}
    }
    val asking = rememberLauncherForActivityResult(RequestPermission()) { isGiven ->
        isAllowed = isGiven && notice.isAllowed()
        if (!isAllowed) {
            context.startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    if (!isAllowed) {
        Banner(
            text = stringResource(R.string.notify_ask),
            container = MaterialTheme.colorScheme.secondaryContainer,
            icon = R.drawable.ic_bell,
            actionLabel = stringResource(R.string.notify_allow),
            onAction = { if (SDK_INT >= TIRAMISU) asking.launch(POST_NOTIFICATIONS) else context.startActivity(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName)) },
        )
    }
}
