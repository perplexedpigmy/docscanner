package com.picpocket.app.ui.screens.sync

import android.app.Application
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.picpocket.app.drive.DriveAuthManager
import com.picpocket.app.drive.EncryptionManager
import com.picpocket.app.drive.PassphraseStore
import com.picpocket.app.drive.SyncState
import com.picpocket.app.drive.sync.DeviceRegistry
import com.picpocket.app.drive.sync.FolderLocator
import com.picpocket.app.drive.sync.LocalDriveIndex
import com.picpocket.app.drive.sync.LocalRetentionManager
import com.picpocket.app.drive.sync.RetryHandler
import com.picpocket.app.drive.sync.SyncManager
import com.picpocket.app.drive.sync.SyncSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SyncUiState(
    val connectionState: ConnectionState = ConnectionState.Loading,
    val syncEnabled: Boolean = false,
    val syncState: SyncState = SyncState.Idle,
    val folderName: String = "",
    val trashCount: Int = 0,
    val removedByOthersCount: Int = 0,
    val encryptionEnabled: Boolean = false,
    val retentionDays: Int = 0,
    val localBytes: Long = 0,
    val cloudOnlyCount: Int = 0,
    val message: String? = null,
)

sealed interface ConnectionState {
    data object Loading : ConnectionState
    data object Disconnected : ConnectionState
    data object Connected : ConnectionState
}

sealed interface SyncActionState {
    data object Idle : SyncActionState
    data class Error(val message: String) : SyncActionState
}

@HiltViewModel
class SyncViewModel @Inject constructor(
    application: Application,
    private val driveAuthManager: DriveAuthManager,
    private val syncManager: SyncManager,
    private val syncSettings: SyncSettings,
    private val localDriveIndex: LocalDriveIndex,
    private val deviceRegistry: DeviceRegistry,
    private val retryHandler: RetryHandler,
    private val encryptionManager: EncryptionManager,
    private val passphraseStore: PassphraseStore,
    private val retentionManager: LocalRetentionManager,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(SyncUiState())
    val uiState: StateFlow<SyncUiState> = _uiState.asStateFlow()

    private val _actionState = MutableStateFlow<SyncActionState>(SyncActionState.Idle)
    val actionState: StateFlow<SyncActionState> = _actionState.asStateFlow()

    init {
        viewModelScope.launch {
            syncManager.syncState.collect { state ->
                _uiState.update { it.copy(syncState = state) }
                if (state !is SyncState.Syncing) refreshStorageSummary()
            }
        }
        val savedPassphrase = passphraseStore.getPassphrase()
        if (!savedPassphrase.isNullOrBlank()) {
            encryptionManager.setPassphrase(savedPassphrase)
        }
        verifyConnection()
    }

    fun verifyConnection() {
        if (!localDriveIndex.hasValidFolder()) {
            _uiState.update { it.copy(connectionState = ConnectionState.Disconnected) }
            return
        }
        driveAuthManager.setConnected()
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Connected,
                folderName = localDriveIndex.getRootFolderName(),
                syncEnabled = syncSettings.syncEnabled,
                trashCount = deviceRegistry.getMyDeleted().size,
                removedByOthersCount = deviceRegistry.getOthersDeleted().size,
                encryptionEnabled = encryptionManager.isEncryptionEnabled,
                retentionDays = syncSettings.localRetentionDays,
            )
        }
        refreshStorageSummary()
    }

    fun refreshStorageSummary() {
        viewModelScope.launch {
            val summary = retentionManager.summary()
            _uiState.update {
                it.copy(localBytes = summary.localBytes, cloudOnlyCount = summary.cloudOnlyCount)
            }
        }
    }

    fun setRetentionDays(days: Int) {
        syncSettings.localRetentionDays = days
        _uiState.update { it.copy(retentionDays = days) }
    }

    fun freeUpSpaceNow() {
        if (syncManager.syncState.value is SyncState.Syncing) return
        viewModelScope.launch {
            retryHandler.reset()
            syncManager.performSync(forceEvict = true)
            refreshStorageSummary()
        }
    }

    fun setEncryptionPassphrase(passphrase: String) {
        if (syncManager.syncState.value is SyncState.Syncing) return
        if (passphrase == passphraseStore.getPassphrase()) return
        viewModelScope.launch {
            // Stashed pages still use the old key; pull them before installing
            // the new passphrase, otherwise they can never be re-encrypted.
            val materialized = syncManager.materializeCloudOnly()
            if (materialized.isFailure) {
                showMessage(
                    "Could not prepare cloud-only documents: " +
                        (materialized.exceptionOrNull()?.message ?: "download failed"),
                )
                return@launch
            }
            localDriveIndex.passphraseCount = localDriveIndex.passphraseCount + 1
            encryptionManager.setPassphrase(passphrase)
            passphraseStore.savePassphrase(passphrase)
            _uiState.update { it.copy(encryptionEnabled = true) }
            syncManager.performSync()
            refreshStorageSummary()
        }
    }

    fun disableEncryption() {
        if (syncManager.syncState.value is SyncState.Syncing) return
        viewModelScope.launch {
            val materialized = syncManager.materializeCloudOnly()
            if (materialized.isFailure) {
                showMessage(
                    "Could not prepare cloud-only documents: " +
                        (materialized.exceptionOrNull()?.message ?: "download failed"),
                )
                return@launch
            }
            localDriveIndex.passphraseCount = localDriveIndex.passphraseCount + 1
            encryptionManager.clearPassphrase()
            passphraseStore.clearPassphrase()
            _uiState.update { it.copy(encryptionEnabled = false) }
            syncManager.performSync()
            refreshStorageSummary()
        }
    }

    fun handleFolderPickerResult(uri: Uri?) {
        if (uri == null) {
            _actionState.value = SyncActionState.Error("Folder selection cancelled")
            return
        }
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        retryHandler.reset()
        localDriveIndex.setRootTreeUri(uri.toString())
        val folderName = DocumentFile.fromTreeUri(app, uri)?.name ?: "Folder"
        localDriveIndex.setRootFolderName(folderName)
        localDriveIndex.setRootFolderId(
            FolderLocator.fromTreeUri(uri.toString(), folderName)?.documentId ?: "",
        )
        _actionState.value = SyncActionState.Idle
        verifyConnection()
    }

    fun syncNow() {
        viewModelScope.launch {
            retryHandler.reset()
            syncManager.performSync()
        }
    }

    fun toggleSync(enabled: Boolean) {
        syncSettings.syncEnabled = enabled
        _uiState.update { it.copy(syncEnabled = enabled) }
    }

    fun disconnect() {
        localDriveIndex.clearFolder()
        driveAuthManager.signOut()
        _uiState.update { it.copy(connectionState = ConnectionState.Disconnected) }
    }

    fun dismissAction() {
        _actionState.value = SyncActionState.Idle
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun showMessage(text: String) {
        _uiState.update { it.copy(message = text) }
    }
}
