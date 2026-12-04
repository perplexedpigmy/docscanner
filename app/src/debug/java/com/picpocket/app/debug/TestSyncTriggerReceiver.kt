package com.picpocket.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.picpocket.app.data.model.LocalContentPolicy
import com.picpocket.app.data.store.DocumentAccessStore
import com.picpocket.app.data.store.DocumentContentPolicyStore
import com.picpocket.app.drive.sync.RetryHandler
import com.picpocket.app.drive.sync.SyncManager
import com.picpocket.app.drive.sync.SyncSettings
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-build-only hook: an `am broadcast` from a test harness triggers a real
 * sync without driving the UI. This lives in the `debug` source set so release
 * builds never ship a trigger channel.
 *
 * Usage from adb:
 *   am broadcast -a com.picpocket.app.action.SYNC_NOW
 *
 * The sync runs off the main thread (same as the scheduler path) and is
 * observable via the SyncManager logcat lines the test suite waits on.
 *
 * An explicitly triggered sync is always meant to run NOW, so the retry
 * backoff (exponential sleep before each sync after failures) is reset first;
 * otherwise a backoff sleep would hold `isSyncing` and silently swallow the
 * broadcast ("already syncing"). Debug-only: production syncs keep their
 * backoff semantics.
 */
class TestSyncTriggerReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface SyncManagerEntryPoint {
        fun syncManager(): SyncManager
        fun retryHandler(): RetryHandler
        fun documentAccessStore(): DocumentAccessStore
        fun contentPolicyStore(): DocumentContentPolicyStore
        fun syncSettings(): SyncSettings
    }

    override fun onReceive(context: Context, intent: Intent) {
        val entryPoint = EntryPointAccessors
            .fromApplication(context.applicationContext, SyncManagerEntryPoint::class.java)
        when (intent.action) {
            ACTION_SYNC_NOW -> CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                entryPoint.retryHandler().reset()
                entryPoint.syncManager().performSync()
            }
            ACTION_EVICT_NOW -> CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                entryPoint.retryHandler().reset()
                entryPoint.syncManager().performSync(forceEvict = true)
            }
            ACTION_SET_ACCESS -> {
                val documentId = intent.getStringExtra(EXTRA_DOCUMENT_ID) ?: return
                entryPoint.documentAccessStore().setTimestamp(
                    documentId,
                    intent.getLongExtra(EXTRA_AT, 0L),
                )
            }
            ACTION_SET_RETENTION -> {
                entryPoint.syncSettings().localRetentionDays =
                    intent.getIntExtra(EXTRA_DAYS, 0)
            }
            ACTION_SET_POLICY -> {
                val documentId = intent.getStringExtra(EXTRA_DOCUMENT_ID) ?: return
                val policy = intent.getStringExtra(EXTRA_POLICY)
                    ?.let { runCatching { LocalContentPolicy.valueOf(it) }.getOrNull() }
                    ?: return
                entryPoint.contentPolicyStore().setPolicy(documentId, policy)
            }
        }
    }

    companion object {
        const val ACTION_SYNC_NOW = "com.picpocket.app.action.SYNC_NOW"
        const val ACTION_EVICT_NOW = "com.picpocket.app.action.TEST_EVICT_NOW"
        const val ACTION_SET_ACCESS = "com.picpocket.app.action.TEST_SET_ACCESS"
        const val ACTION_SET_RETENTION = "com.picpocket.app.action.TEST_SET_RETENTION"
        const val ACTION_SET_POLICY = "com.picpocket.app.action.TEST_SET_POLICY"
        const val EXTRA_DOCUMENT_ID = "document_id"
        const val EXTRA_AT = "at"
        const val EXTRA_DAYS = "days"
        const val EXTRA_POLICY = "policy"
    }
}