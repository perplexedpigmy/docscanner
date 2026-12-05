package com.picpocket.app.ui.screens.sync

import androidx.test.core.app.ApplicationProvider
import com.picpocket.app.domain.storage.FolderAccess
import com.picpocket.app.drive.DriveAuthManager
import com.picpocket.app.drive.DriveAuthState
import com.picpocket.app.drive.EncryptionManager
import com.picpocket.app.drive.PassphraseStore
import com.picpocket.app.drive.SyncState
import com.picpocket.app.drive.sync.DeviceRegistry
import com.picpocket.app.drive.sync.LocalDriveIndex
import com.picpocket.app.drive.sync.LocalRetentionManager
import com.picpocket.app.drive.sync.SyncManager
import com.picpocket.app.drive.sync.SyncSettings
import com.picpocket.app.util.MainCoroutineRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@ExperimentalCoroutinesApi
class SyncViewModelTest {

    @get:Rule
    val coroutineRule = MainCoroutineRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val driveAuthManager = mockk<DriveAuthManager>(relaxed = true)
    private val syncManager = mockk<SyncManager>()
    private val syncSettings = mockk<SyncSettings>(relaxed = true)
    private val localDriveIndex = mockk<LocalDriveIndex>()
    private val deviceRegistry = mockk<DeviceRegistry>()
    private val encryptionManager = mockk<EncryptionManager>(relaxed = true)
    private val passphraseStore = mockk<PassphraseStore>(relaxed = true)
    private val retentionManager = mockk<LocalRetentionManager>(relaxed = true)
    private val folderAccess = mockk<FolderAccess>()
    private val appScope = CoroutineScope(SupervisorJob() + coroutineRule.dispatcher)

    private lateinit var viewModel: SyncViewModel

    @Before
    fun setUp() {
        every { driveAuthManager.authState } returns MutableStateFlow(DriveAuthState.Disconnected)
        every { syncManager.syncState } returns MutableStateFlow(SyncState.Idle)
        every { syncSettings.syncEnabled } returns false
        every { localDriveIndex.hasValidFolder() } returns false
        every { localDriveIndex.getRootFolderName() } returns ""
        every { localDriveIndex.passphraseCount } returns 0
        every { localDriveIndex.passphraseCount = any() } returns Unit
        every { deviceRegistry.getMyDeleted() } returns emptyList()
        every { deviceRegistry.getOthersDeleted() } returns emptyList()
        every { passphraseStore.getPassphrase() } returns null
        every { syncManager.isSyncConfigured() } returns false
        every { folderAccess.takePersistable(any()) } returns true
        every { syncManager.startSync(any()) } returns Unit
        coEvery { syncManager.materializeCloudOnly() } returns Result.success(0)
        coEvery { retentionManager.summary() } returns LocalRetentionManager.Summary(0, 0, 0)

        viewModel = SyncViewModel(
            app,
            driveAuthManager,
            syncManager,
            syncSettings,
            localDriveIndex,
            deviceRegistry,
            encryptionManager,
            passphraseStore,
            retentionManager,
            folderAccess,
            appScope,
        )
    }

    @Test
    fun `initial state is Disconnected when not authenticated`() {
        assertEquals(ConnectionState.Disconnected, viewModel.uiState.value.connectionState)
    }

    @Test
    fun `verifyConnection sets Disconnected when not authenticated`() {
        every { driveAuthManager.authState } returns MutableStateFlow(DriveAuthState.Disconnected)
        viewModel.verifyConnection()
        assertEquals(ConnectionState.Disconnected, viewModel.uiState.value.connectionState)
    }

    @Test
    fun `verifyConnection sets Disconnected when no folder`() {
        every { driveAuthManager.authState } returns MutableStateFlow(DriveAuthState.Connected)
        viewModel.verifyConnection()
        assertEquals(ConnectionState.Disconnected, viewModel.uiState.value.connectionState)
    }

    @Test
    fun `verifyConnection sets Connected when authenticated and folder exists`() {
        every { driveAuthManager.authState } returns MutableStateFlow(DriveAuthState.Connected)
        every { localDriveIndex.hasValidFolder() } returns true
        every { localDriveIndex.getRootFolderName() } returns "My Drive Folder"

        viewModel.verifyConnection()

        val state = viewModel.uiState.value
        assertEquals(ConnectionState.Connected, state.connectionState)
        assertEquals("My Drive Folder", state.folderName)
    }

    @Test
    fun `verifyConnection populates counts when connected`() {
        every { driveAuthManager.authState } returns MutableStateFlow(DriveAuthState.Connected)
        every { localDriveIndex.hasValidFolder() } returns true
        every { localDriveIndex.getRootFolderName() } returns "Folder"
        every { syncSettings.syncEnabled } returns true
        every { deviceRegistry.getMyDeleted() } returns listOf(mockk())
        every { deviceRegistry.getOthersDeleted() } returns listOf(mockk(), mockk())

        viewModel.verifyConnection()

        val state = viewModel.uiState.value
        assertTrue(state.syncEnabled)
        assertEquals(1, state.trashCount)
        assertEquals(2, state.removedByOthersCount)
    }

    @Test
    fun `toggleSync updates sync enabled state`() {
        viewModel.toggleSync(true)
        assertTrue(viewModel.uiState.value.syncEnabled)

        viewModel.toggleSync(false)
        assertFalse(viewModel.uiState.value.syncEnabled)
    }

    @Test
    fun `syncNow asks SyncManager to start a sync`() {
        viewModel.syncNow()

        verify { syncManager.startSync() }
    }

    @Test
    fun `retention days persist in sync settings and state`() {
        viewModel.setRetentionDays(30)

        assertEquals(30, viewModel.uiState.value.retentionDays)
        verify { syncSettings.localRetentionDays = 30 }
    }

    @Test
    fun `disconnect clears folder and signs out`() {
        every { localDriveIndex.clearFolder() } returns Unit

        viewModel.disconnect()

        assertEquals(ConnectionState.Disconnected, viewModel.uiState.value.connectionState)
        verify { localDriveIndex.clearFolder() }
    }

    @Test
    fun `handleFolderPickerResult accepts valid SAF URI`() {
        val uri = android.net.Uri.parse("content://org.nextcloud.documents/tree/abc")
        every { localDriveIndex.setRootTreeUri(any()) } returns Unit
        every { localDriveIndex.setRootFolderName(any()) } returns Unit
        every { localDriveIndex.setRootFolderId(any()) } returns Unit
        every { localDriveIndex.hasValidFolder() } returns true
        every { localDriveIndex.getRootFolderName() } returns "My Folder"
        every { driveAuthManager.authState } returns MutableStateFlow(DriveAuthState.Connected)

        viewModel.handleFolderPickerResult(uri)

        assertEquals(SyncActionState.Idle, viewModel.actionState.value)
        verify { localDriveIndex.setRootFolderId("abc") }
        verify { syncManager.startSync() }
    }

    @Test
    fun `handleFolderPickerResult reports a failed persistent grant`() {
        val uri = android.net.Uri.parse("content://org.nextcloud.documents/tree/abc")
        every { folderAccess.takePersistable(uri) } returns false

        viewModel.handleFolderPickerResult(uri)

        assertTrue(viewModel.actionState.value is SyncActionState.Error)
        verify(exactly = 0) { localDriveIndex.setRootTreeUri(any()) }
        verify(exactly = 0) { syncManager.startSync() }
    }

    @Test
    fun `handleFolderPickerResult handles null URI as cancelled`() {
        viewModel.handleFolderPickerResult(null)

        assertTrue(viewModel.actionState.value is SyncActionState.Error)
    }

    @Test
    fun `dismissAction resets action state to Idle`() {
        viewModel.dismissAction()
        assertEquals(SyncActionState.Idle, viewModel.actionState.value)
    }

    @Test
    fun `setEncryptionPassphrase does nothing when syncing`() {
        every { syncManager.syncState } returns MutableStateFlow(SyncState.Syncing)
        viewModel.verifyConnection()
        viewModel.setEncryptionPassphrase("new-passphrase")
        verify(inverse = true) { syncManager.startSync(any()) }
    }

    @Test
    fun `disableEncryption does nothing when syncing`() {
        every { syncManager.syncState } returns MutableStateFlow(SyncState.Syncing)
        viewModel.verifyConnection()
        viewModel.disableEncryption()
        verify(inverse = true) { syncManager.startSync(any()) }
    }

    @Test
    fun `a failed cloud-only materialization aborts the passphrase change`() = runTest {
        every { passphraseStore.getPassphrase() } returns "old"
        coEvery { syncManager.materializeCloudOnly() } returns Result.failure(Exception("offline"))

        viewModel.setEncryptionPassphrase("new")
        advanceUntilIdle()

        verify(inverse = true) { encryptionManager.setPassphrase("new") }
        verify(inverse = true) { syncManager.startSync(any()) }
        assertTrue(viewModel.uiState.value.message?.contains("cloud-only") == true)
    }

    @Test
    fun `disableEncryption calls startSync when not syncing`() = runTest {
        viewModel.disableEncryption()
        advanceUntilIdle()
        verify { syncManager.startSync() }
    }
}
