import logging
import time
from pathlib import Path

import pytest

from devices.pdf_utils import generate_and_push
from devices.tracing import sync_with_false_mutex_retry
from scenarios._integrity import assert_drive_verified

logger = logging.getLogger(__name__)

DAY_MS = 24 * 60 * 60 * 1000


def _wait_for_description(emu, text: str, timeout: float = 30.0) -> bool:
    """Wait for a content description using a fresh hierarchy snapshot.

    uiautomator's descriptionContains selector can miss a Compose semantics
    node that was just added until a new snapshot is forced. Reading the
    hierarchy directly still asserts the real UI, without the selector race.
    """
    needle = f'content-desc="{text}"'
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            if needle in (emu.d.dump_hierarchy() or ""):
                return True
        except Exception:  # noqa: BLE001 - retry until deadline
            pass
        time.sleep(1)
    return False


class TestLocalRetention:
    """Per-device local retention: auto-evict, pin, explicit stash, on-open download."""

    @pytest.fixture(autouse=True)
    def setup(self, reset_state, ensure_drive_configured, emu_a, oracle):
        self.emu_a = emu_a
        self.oracle = oracle

    def test_auto_evict_pin_stash_and_download_on_open(self, emu_a, watcher_a, oracle):
        generate_and_push(emu_a.adb, "retention", pages=1)
        emu_a.import_pdf("retention.pdf")
        time.sleep(3)
        sync_with_false_mutex_retry(emu_a, watcher_a)
        assert_drive_verified(oracle, drive_finality=True)
        # The import navigates into the document; leave it so the document is
        # not considered "open" and exempt from the retention pass.
        emu_a._go_home(timeout=10.0)

        name, doc_id = self._find_doc("retention")
        meta = emu_a.read_device_metadata(doc_id)
        assert meta and meta.get("pages"), "Imported doc has no local metadata"
        page = meta["pages"][0]["filename"]
        assert emu_a.page_file_size(doc_id, page), "Page did not land locally"

        emu_a.debug_set_retention(7)
        emu_a.debug_set_access(doc_id, int(time.time() * 1000) - 8 * DAY_MS)
        sync_with_false_mutex_retry(emu_a, watcher_a)

        assert emu_a.page_file_size(doc_id, page) is None, (
            "AUTO document older than the retention window was not evicted"
        )
        assert emu_a.read_device_metadata(doc_id) is not None, "Metadata was removed with the content"
        emu_a._go_home(timeout=10.0)
        assert _wait_for_description(emu_a, "Cloud only"), "Cloud badge missing on home card"

        # Opening the cloud-only document downloads the latest content.
        emu_a.d(text=name).click()
        assert emu_a.page_file_exists(doc_id, page, timeout=90.0), (
            "Opening a cloud-only document did not download its page"
        )
        assert emu_a.page_file_size(doc_id, page) > 0

        # Pinned documents survive the same retention pass.
        emu_a._go_home(timeout=10.0)
        emu_a.debug_set_policy(doc_id, "PINNED")
        emu_a.debug_set_access(doc_id, int(time.time() * 1000) - 8 * DAY_MS)
        sync_with_false_mutex_retry(emu_a, watcher_a)
        assert emu_a.page_file_size(doc_id, page) > 0, "PINNED document was evicted"
        emu_a._go_home(timeout=10.0)
        assert _wait_for_description(emu_a, "Pinned"), "Pinned badge missing on home card"

        # Explicit STASH removes the content again; opening re-downloads it.
        pid_before = emu_a.adb.shell("pidof com.picpocket.app 2>/dev/null").strip()
        emu_a.debug_set_policy(doc_id, "STASHED")
        sync_with_false_mutex_retry(emu_a, watcher_a)
        assert emu_a.page_file_size(doc_id, page) is None, (
            "STASHED document kept its local content"
        )
        emu_a._go_home(timeout=10.0)
        if not _wait_for_description(emu_a, "Cloud only"):
            raise AssertionError(
                "Cloud badge missing after stash; "
                + self._state_dump(emu_a, doc_id, name, pid_before)
            )
        emu_a.d(text=name).click()
        assert emu_a.page_file_exists(doc_id, page, timeout=90.0), (
            "STASHED document did not re-download on open"
        )

    @staticmethod
    def _state_dump(emu, doc_id: str, name: str, pid_before: str) -> str:
        """Capture the state that distinguishes a stale UI from a missing row."""
        try:
            texts = [
                tv.get_text()
                for tv in emu.d(className="android.widget.TextView")
                if tv.get_text()
            ]
        except Exception as exc:  # noqa: BLE001 - diagnostics only
            texts = [f"<texts error: {exc}>"]

        def shell(cmd: str) -> str:
            try:
                return emu.adb.shell(cmd).strip()
            except Exception as exc:  # noqa: BLE001 - diagnostics only
                return f"<shell error: {exc}>"

        policy = shell(
            "run-as com.picpocket.app cat shared_prefs/document_content_policy.xml 2>/dev/null"
        )
        files = shell(
            f"run-as com.picpocket.app ls -a files/documents/{doc_id} 2>/dev/null"
        )
        pid_now = shell("pidof com.picpocket.app 2>/dev/null")
        try:
            hierarchy = emu.d.dump_hierarchy()
        except Exception as exc:  # noqa: BLE001 - diagnostics only
            hierarchy = f"<hierarchy error: {exc}>"
        dump_path = Path(__file__).resolve().parent.parent / "tmp" / "test15-failure-hierarchy.xml"
        try:
            dump_path.write_text(hierarchy)
        except Exception:  # noqa: BLE001 - diagnostics only
            pass

        return (
            f"doc={name!r} pid_before={pid_before!r} pid_now={pid_now!r} "
            f"policy={policy!r} files={files!r} texts={texts} "
            f"hierarchy={dump_path}"
        )

    def _find_doc(self, needle: str):
        for name, doc_id in self.emu_a.list_local_docs():
            if needle in name:
                return name, doc_id
        raise AssertionError(f"Local document containing {needle!r} not found")
