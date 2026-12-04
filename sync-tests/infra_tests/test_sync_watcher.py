"""Regression tests for SyncWatcher's arm/wait protocol.

A sync can finish in well under a second (local SAF folder, small native PDF).
wait_for_sync used to clear logcat and sample lastSeen only after the trigger,
so both success signals were already in the past and the test timed out on a
sync that had succeeded.
"""

import json

import pytest

from devices.tracing import SyncWatcher

DEVICE_ID = "fake-device"


class FakeDevice:
    def __init__(self, last_seen: int = 1_000_000, lines=None):
        self.last_seen = last_seen
        self.lines = list(lines or [])

    def shell(self, command: str, timeout: int = 5) -> str:
        if "drive_index.json" in command:
            return json.dumps({
                "localDeviceId": DEVICE_ID,
                "devices": {DEVICE_ID: {"lastSeen": self.last_seen}},
            })
        return ""

    def logcat_clear(self) -> None:
        self.lines = []

    def logcat_filtered(self, tag: str) -> str:
        return "\n".join(self.lines)

    def logcat(self) -> str:
        return "\n".join(self.lines)


def test_armed_wait_accepts_subsecond_index_advance():
    device = FakeDevice(last_seen=1_000_000)
    watcher = SyncWatcher(device)

    since = watcher.arm()
    assert since == 1_000_000
    assert device.lines == []  # arm() cleared the buffer

    # Sync finished 500 ms after arming; no logcat line survived.
    device.last_seen += 500

    result = watcher.wait_for_sync(timeout=2.0)
    assert "index lastSeen" in result


def test_armed_wait_matches_completion_line():
    device = FakeDevice()
    watcher = SyncWatcher(device)
    watcher.arm()

    device.lines = ["I/SyncManager: performSync: complete root='x'"]

    result = watcher.wait_for_sync(timeout=2.0)
    assert "performSync: complete" in result


def test_armed_wait_still_raises_on_terminal_failure():
    device = FakeDevice()
    watcher = SyncWatcher(device)
    watcher.arm()

    device.lines = ["I/SyncManager: performSync: error boom"]

    with pytest.raises(TimeoutError, match="Sync ended in failure"):
        watcher.wait_for_sync(timeout=2.0)
