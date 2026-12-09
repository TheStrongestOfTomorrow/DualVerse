package com.dualverse.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import timber.log.Timber

/**
 * Receives device boot broadcasts so DualVerse can restore its state
 * (notification channels are recreated by [com.dualverse.DualVerseApplication]).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                Timber.i("Device boot completed — DualVerse is ready")
            }
            else -> {
                Timber.d("BootReceiver received action=${intent.action}")
            }
        }
    }
}
