package com.undeadliner.secret.device

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val LOCK_AFTER = "lock_after_seconds"
private const val BLOCK_SCREENSHOTS = "block_screenshots"
private const val DEFAULT_SECONDS = 60

class AppSettings(context: Context) {
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val seconds = MutableStateFlow(stored.getInt(LOCK_AFTER, DEFAULT_SECONDS).takeIf(LOCK_CHOICES::contains) ?: DEFAULT_SECONDS)

    val lockAfterSeconds: StateFlow<Int> = seconds.asStateFlow()

    fun lockAfter(choice: Int) {
        seconds.value = choice
        stored.edit { putInt(LOCK_AFTER, choice) }
    }

    private val isBlocking = MutableStateFlow(stored.getBoolean(BLOCK_SCREENSHOTS, false))

    val blocksScreenshots: StateFlow<Boolean> = isBlocking.asStateFlow()

    fun blockScreenshots(isOn: Boolean) {
        isBlocking.value = isOn
        stored.edit { putBoolean(BLOCK_SCREENSHOTS, isOn) }
    }

    companion object {
        val LOCK_CHOICES: List<Int> = listOf(15, 60, 300, 900)
    }
}
