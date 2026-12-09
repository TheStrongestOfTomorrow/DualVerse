package com.dualverse.core.accounts

import android.app.Service
import android.content.Intent
import android.os.IBinder
import timber.log.Timber

/**
 * Service that performs account/clone synchronization requests.
 *
 * Actual syncing is currently handled in-process by [com.dualverse.core.cloudsync.CloudSyncManager];
 * this service exists so background sync requests have a proper Android component
 * to bind the workflow to (and so the manifest declaration resolves).
 */
class AccountSyncService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Timber.d("AccountSyncService: sync request received")
        // Nothing persistent to do yet — finish the single request and stop.
        stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
