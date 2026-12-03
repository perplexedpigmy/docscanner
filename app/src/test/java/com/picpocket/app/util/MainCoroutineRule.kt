package com.picpocket.app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@ExperimentalCoroutinesApi
class MainCoroutineRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        // Drain test-dispatcher work a ViewModel leaked out of its test
        // (viewModelScope coroutines are not cancelled by runTest). This only
        // covers dispatches queued on the test dispatcher. Work that hops to a
        // REAL dispatcher (Dispatchers.IO/Default) is not visible here: when its
        // continuation resumes onto Main during resetMain(), it still trips
        // "Dispatchers.Main is used concurrently with setting it". Tests that
        // exercise such code must inject the test dispatcher into it (see
        // DocumentStore's @IoDispatcher constructor parameter).
        try {
            dispatcher.scheduler.advanceUntilIdle()
        } catch (_: Throwable) {
            // best-effort drain: never mask the test's own outcome
        }
        Dispatchers.resetMain()
    }
}
