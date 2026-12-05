package com.picpocket.app.drive.sync

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncSettings @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("sync_settings", 0)

    var syncEnabled: Boolean
        get() = prefs.getBoolean(KEY_SYNC_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_SYNC_ENABLED, value).apply()

    var syncIntervalHours: Int
        get() = prefs.getInt(KEY_SYNC_INTERVAL, 1)
        set(value) = prefs.edit().putInt(KEY_SYNC_INTERVAL, value).apply()

    /** Days to keep AUTO documents locally; 0 disables age-based eviction. */
    var localRetentionDays: Int
        get() = prefs.getInt(KEY_LOCAL_RETENTION_DAYS, 0)
        set(value) = prefs.edit().putInt(KEY_LOCAL_RETENTION_DAYS, value.coerceAtLeast(0)).apply()

    /** Epoch millis of the last fully successful sync; 0 when never synced. */
    var lastSyncedAt: Long
        get() = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNCED_AT, value).apply()

    companion object {
        private const val KEY_SYNC_ENABLED = "sync_enabled"
        private const val KEY_SYNC_INTERVAL = "sync_interval_hours"
        private const val KEY_LOCAL_RETENTION_DAYS = "local_retention_days"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
    }
}
