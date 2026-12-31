"""Thread-safe stdin/stdout JSON-lines bridge to browseros-core.jar.

Spawns the shared pure-Java core (`desktop/build/browseros-core.jar`) as a child
process with zero open TCP ports and exchanges UTF-8 JSON-lines over stdio.
"""

from __future__ import annotations

import atexit
import json
import os
import re
import shutil
import subprocess
import threading
from pathlib import Path
from typing import Any, Callable, Optional

DEFAULT_TIMEOUT_SEC = 10.0
MIN_JAVA_MAJOR = 17
_JAVA_VERSION_RE = re.compile(r'version\s+"(?P<ver>[^"]+)"')


def _parse_java_major(version_output: str) -> Optional[int]:
    match = _JAVA_VERSION_RE.search(version_output)
    if not match:
        return None
    raw = match.group("ver")
    parts = raw.split(".")
    try:
        first = int(parts[0])
        if first == 1 and len(parts) > 1:
            return int(parts[1])
        return first
    except ValueError:
        return None


def _java_major_version(java_path: str) -> Optional[int]:
    try:
        proc = subprocess.run(
            [java_path, "-version"],
            capture_output=True,
            text=True,
            timeout=3.0,
            check=False,
        )
        return _parse_java_major((proc.stderr or "") + "\n" + (proc.stdout or ""))
    except (OSError, subprocess.SubprocessError):
        return None


def find_java_executable(
    preferred: Optional[str] = None,
    min_major: int = MIN_JAVA_MAJOR,
) -> Optional[str]:
    """Locate a Java runtime executable, preferring JDK/JRE 17+."""
    candidates: list[str] = []
    if preferred:
        candidates.append(preferred)

    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidates.append(os.path.join(java_home, "bin", "java"))

    which_java = shutil.which("java")
    if which_java:
        candidates.append(which_java)

    # Common Linux and macOS JDK 17+ locations.
    candidates.extend(
        [
            "/usr/lib/jvm/java-21-openjdk-amd64/bin/java",
            "/usr/lib/jvm/java-17-openjdk-amd64/bin/java",
            "/usr/lib/jvm/java-21-openjdk-arm64/bin/java",
            "/usr/lib/jvm/java-17-openjdk-arm64/bin/java",
            "/usr/lib/jvm/java-21-openjdk/bin/java",
            "/usr/lib/jvm/java-17-openjdk/bin/java",
            "/usr/lib/jvm/default-runtime/bin/java",
            "/usr/lib/jvm/default-java/bin/java",
            "/opt/homebrew/opt/openjdk@17/bin/java",
            "/usr/local/opt/openjdk@17/bin/java",
            "/Library/Java/JavaVirtualMachines/amazon-corretto-17.jdk/Contents/Home/bin/java",
            "/private/tmp/amazon-corretto-17.jdk/Contents/Home/bin/java",
            "/usr/bin/java",
        ]
    )

    seen: set[str] = set()
    first_executable: Optional[str] = None
    for path in candidates:
        if not path or path in seen:
            continue
        seen.add(path)
        if not (os.path.isfile(path) and os.access(path, os.X_OK)):
            continue
        if first_executable is None:
            first_executable = path
        major = _java_major_version(path)
        if major is not None and major >= min_major:
            return path
    return first_executable


def default_core_paths() -> tuple[Path, Path]:
    """Return default (jar_path, filters_path) relative to this repository layout."""
    linux_dir = Path(__file__).resolve().parent
    desktop_dir = linux_dir.parent
    repo_root = desktop_dir.parent

    jar_candidates = [
        linux_dir / "browseros-core.jar",
        desktop_dir / "build" / "browseros-core.jar",
        linux_dir / "rachana-core.jar",
        desktop_dir / "build" / "rachana-core.jar",
    ]
    filter_candidates = [
        linux_dir / "light.txt",
        repo_root / "common" / "assets" / "light.txt",
    ]

    jar_path = next((p for p in jar_candidates if p.is_file()), desktop_dir / "build" / "browseros-core.jar")
    filters_path = next((p for p in filter_candidates if p.is_file()), filter_candidates[-1])
    return jar_path, filters_path


class CoreBridgeError(RuntimeError):
    """Raised when a strict helper expects an ok core response."""


class _PendingSlot:
    __slots__ = ("event", "response")

    def __init__(self) -> None:
        self.event = threading.Event()
        self.response: Optional[dict[str, Any]] = None


class CoreBridge:
    """Thread-safe subprocess client for browseros-core.jar over stdin/stdout."""

    def __init__(
        self,
        jar_path: Optional[os.PathLike[str] | str] = None,
        filters_path: Optional[os.PathLike[str] | str] = None,
        data_dir: Optional[os.PathLike[str] | str] = None,
        java_bin: Optional[str] = None,
        default_timeout: float = DEFAULT_TIMEOUT_SEC,
        on_stderr: Optional[Callable[[str], None]] = None,
        auto_start: bool = True,
    ) -> None:
        default_jar, default_filters = default_core_paths()
        self.jar_path = Path(jar_path) if jar_path is not None else default_jar
        self.filters_path = Path(filters_path) if filters_path is not None else default_filters
        self.data_dir = Path(data_dir) if data_dir is not None else None
        self.java_bin = java_bin
        self.default_timeout = float(default_timeout)
        self._on_stderr = on_stderr

        self._state_lock = threading.Lock()
        self._write_lock = threading.Lock()
        self._proc: Optional[subprocess.Popen[bytes]] = None
        self._stdout_thread: Optional[threading.Thread] = None
        self._stderr_thread: Optional[threading.Thread] = None
        self._next_id = 1
        self._pending: dict[int, _PendingSlot] = {}
        self._closed = False
        self.filter_entries = 0
        self.core_version = ""
        self.data_path = ""
        self.last_error = ""

        atexit.register(self.shutdown)
        if auto_start:
            self.start()

    @property
    def is_running(self) -> bool:
        with self._state_lock:
            return self._proc is not None and self._proc.poll() is None

    def start(self) -> bool:
        """Start the Java core subprocess if it is not already running."""
        with self._state_lock:
            if self._proc is not None and self._proc.poll() is None:
                return True
            self._closed = False

            if not self.jar_path.is_file():
                self.last_error = f"Core JAR not found: {self.jar_path}"
                return False

            java_exec = find_java_executable(self.java_bin)
            if not java_exec:
                self.last_error = "Java runtime not found (install OpenJDK 17+)."
                return False

            cmd = [java_exec, "-jar", str(self.jar_path)]
            if self.filters_path and self.filters_path.is_file():
                cmd.extend(["--filters", str(self.filters_path)])
            if self.data_dir is not None:
                self.data_dir.mkdir(parents=True, exist_ok=True)
                cmd.extend(["--data-dir", str(self.data_dir)])

            try:
                proc = subprocess.Popen(
                    cmd,
                    stdin=subprocess.PIPE,
                    stdout=subprocess.PIPE,
                    stderr=subprocess.PIPE,
                    bufsize=0,
                    close_fds=True,
                )
            except OSError as exc:
                self.last_error = f"Failed to launch Java core: {exc}"
                return False

            self._proc = proc
            self.last_error = ""
            self._stdout_thread = threading.Thread(
                target=self._read_stdout_loop,
                args=(proc,),
                name="browseros-core-stdout",
                daemon=True,
            )
            self._stderr_thread = threading.Thread(
                target=self._read_stderr_loop,
                args=(proc,),
                name="browseros-core-stderr",
                daemon=True,
            )
            self._stdout_thread.start()
            self._stderr_thread.start()
            return True

    def _fail_all_pending(self, reason: str) -> None:
        with self._state_lock:
            slots = list(self._pending.values())
            self._pending.clear()
        for slot in slots:
            slot.response = {"ok": False, "error": reason}
            slot.event.set()

    def _read_stdout_loop(self, proc: subprocess.Popen[bytes]) -> None:
        stream = proc.stdout
        if stream is None:
            self._fail_all_pending("Core stdout stream closed.")
            return
        try:
            while True:
                raw_line = stream.readline()
                if not raw_line:
                    break
                text = raw_line.decode("utf-8", errors="replace").strip()
                if not text:
                    continue
                try:
                    obj = json.loads(text)
                except json.JSONDecodeError:
                    continue
                if not isinstance(obj, dict):
                    continue
                req_id = obj.get("id")
                if not isinstance(req_id, int) or isinstance(req_id, bool):
                    continue
                with self._state_lock:
                    slot = self._pending.pop(req_id, None)
                if slot is not None:
                    slot.response = obj
                    slot.event.set()
        except (OSError, ValueError):
            pass
        finally:
            exit_code = proc.poll()
            reason = (
                "Core bridge shut down."
                if self._closed
                else f"Core process exited unexpectedly (code={exit_code})."
            )
            self._fail_all_pending(reason)

    def _read_stderr_loop(self, proc: subprocess.Popen[bytes]) -> None:
        stream = proc.stderr
        if stream is None:
            return
        try:
            while True:
                raw_line = stream.readline()
                if not raw_line:
                    break
                line = raw_line.decode("utf-8", errors="replace").rstrip("\r\n")
                if line and self._on_stderr is not None:
                    try:
                        self._on_stderr(line)
                    except Exception:
                        pass
        except (OSError, ValueError):
            pass

    def call(
        self,
        cmd: str,
        payload: Optional[dict[str, Any]] = None,
        timeout: Optional[float] = None,
    ) -> dict[str, Any]:
        """Send one JSON-line request and wait for its matching response."""
        wait_timeout = self.default_timeout if timeout is None else float(timeout)
        with self._state_lock:
            proc = self._proc
            if proc is None or proc.poll() is not None or proc.stdin is None:
                return {
                    "ok": False,
                    "error": self.last_error or "Desktop Java core is not running.",
                }
            req_id = self._next_id
            self._next_id += 1
            slot = _PendingSlot()
            self._pending[req_id] = slot
            stdin = proc.stdin

        request: dict[str, Any] = dict(payload) if payload else {}
        request["id"] = req_id
        request["cmd"] = cmd

        try:
            encoded = (json.dumps(request, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8")
        except (TypeError, ValueError) as exc:
            with self._state_lock:
                self._pending.pop(req_id, None)
            return {"ok": False, "error": f"JSON encode error: {exc}"}

        try:
            with self._write_lock:
                stdin.write(encoded)
                stdin.flush()
        except (BrokenPipeError, OSError, ValueError) as exc:
            with self._state_lock:
                self._pending.pop(req_id, None)
            return {"ok": False, "error": f"Core write failed: {exc}"}

        if not slot.event.wait(timeout=wait_timeout):
            with self._state_lock:
                self._pending.pop(req_id, None)
            return {"id": req_id, "ok": False, "error": f"Timed out waiting for '{cmd}' response."}

        return slot.response if slot.response is not None else {
            "id": req_id,
            "ok": False,
            "error": "Empty core response.",
        }

    def shutdown(self) -> None:
        """Cleanly terminate the Java core subprocess and close all pipes."""
        with self._state_lock:
            proc = self._proc
            self._proc = None
            self._closed = True
            stdout_thread = self._stdout_thread
            stderr_thread = self._stderr_thread
            self._stdout_thread = None
            self._stderr_thread = None

        self._fail_all_pending("Core bridge shut down.")
        if proc is None:
            return

        try:
            if proc.stdin is not None and not proc.stdin.closed:
                proc.stdin.close()
        except OSError:
            pass

        if proc.poll() is None:
            try:
                proc.terminate()
                proc.wait(timeout=2.0)
            except subprocess.TimeoutExpired:
                try:
                    proc.kill()
                    proc.wait(timeout=1.0)
                except (OSError, subprocess.SubprocessError):
                    pass
            except OSError:
                pass

        for stream in (proc.stdout, proc.stderr):
            if stream is not None:
                try:
                    stream.close()
                except OSError:
                    pass

        for thread in (stdout_thread, stderr_thread):
            if thread is not None and thread is not threading.current_thread():
                thread.join(timeout=1.0)

    def __enter__(self) -> "CoreBridge":
        if not self.is_running:
            self.start()
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        self.shutdown()

    # ------------------------------------------------------------------
    # Typed convenience wrappers matching DesktopCoreMain.java (31 commands)
    # ------------------------------------------------------------------

    def ping(self) -> dict[str, Any]:
        res = self.call("ping")
        if res.get("ok"):
            self.filter_entries = int(res.get("filterEntries") or 0)
            self.core_version = str(res.get("version") or "")
            self.data_path = str(res.get("dataPath") or "")
        return res

    def check_url(self, url: str) -> dict[str, Any]:
        return self.call("check_url", {"url": url})

    def strip_think(self, text: str) -> dict[str, Any]:
        return self.call("strip_think", {"text": text})

    def bookmarks_list(self) -> dict[str, Any]:
        return self.call("bookmarks_list")

    def bookmarks_add(self, url: str, title: str = "", folder: str = "") -> dict[str, Any]:
        return self.call("bookmarks_add", {"url": url, "title": title, "folder": folder})

    def bookmarks_remove(self, url: str) -> dict[str, Any]:
        return self.call("bookmarks_remove", {"url": url})

    def bookmarks_toggle_favorite(self, url: str) -> dict[str, Any]:
        return self.call("bookmarks_toggle_favorite", {"url": url})

    def bookmarks_export_json(self) -> dict[str, Any]:
        return self.call("bookmarks_export_json")

    def bookmarks_import_json(self, raw_json: str) -> dict[str, Any]:
        return self.call("bookmarks_import_json", {"json": raw_json})

    def export_bookmarks_html(self) -> dict[str, Any]:
        return self.call("export_bookmarks_html")

    def bookmarks_import_html(self, html: str) -> dict[str, Any]:
        return self.call("bookmarks_import_html", {"html": html})

    def bookmarks_import_chromium(self, raw_json: str, source: str = "Chromium") -> dict[str, Any]:
        payload: dict[str, Any] = {"json": raw_json}
        if source:
            payload["source"] = source
        return self.call("bookmarks_import_chromium", payload)

    def history_list(self, query: str = "") -> dict[str, Any]:
        return self.call("history_list", {"query": query})

    def history_add(self, url: str, title: str = "") -> dict[str, Any]:
        return self.call("history_add", {"url": url, "title": title})

    def history_clear(self) -> dict[str, Any]:
        return self.call("history_clear")

    def download_info(
        self,
        filename: str,
        mime: str = "",
        total_bytes: int = -1,
        downloaded_bytes: int = 0,
        speed_bytes_per_sec: int = 0,
    ) -> dict[str, Any]:
        return self.call(
            "download_info",
            {
                "filename": filename,
                "mime": mime,
                "totalBytes": int(total_bytes),
                "downloadedBytes": int(downloaded_bytes),
                "speedBytesPerSec": int(speed_bytes_per_sec),
            },
        )

    def download_progress(
        self,
        total_bytes: int,
        downloaded_bytes: int,
        speed_bytes_per_sec: int = 0,
    ) -> dict[str, Any]:
        return self.call(
            "download_progress",
            {
                "totalBytes": int(total_bytes),
                "downloadedBytes": int(downloaded_bytes),
                "speedBytesPerSec": int(speed_bytes_per_sec),
            },
        )

    def search_offline(self, query: str, text: str) -> dict[str, Any]:
        return self.call("search_offline", {"query": query, "text": text})

    def site_perm_list(self, is_private: bool = False) -> dict[str, Any]:
        return self.call("site_perm_list", {"isPrivate": bool(is_private)})

    def site_perm_set(
        self,
        origin: str,
        perm_type: str,
        decision: str,
        is_private: bool = False,
    ) -> dict[str, Any]:
        return self.call(
            "site_perm_set",
            {
                "origin": origin,
                "type": perm_type.upper(),
                "decision": decision.upper(),
                "isPrivate": bool(is_private),
            },
        )

    def site_perm_revoke(
        self,
        origin: str,
        perm_type: str = "",
        is_private: bool = False,
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "origin": origin,
            "isPrivate": bool(is_private),
        }
        if perm_type:
            payload["type"] = perm_type.upper()
        return self.call("site_perm_revoke", payload)

    def site_perm_reset_all(self, is_private: bool = False) -> dict[str, Any]:
        return self.call("site_perm_reset_all", {"isPrivate": bool(is_private)})

    def extension_validate_manifest(self, manifest_json: str) -> dict[str, Any]:
        return self.call("extension_validate_manifest", {"manifestJson": manifest_json})

    def drop_pairing_pin(self) -> dict[str, Any]:
        return self.call("drop_pairing_pin")

    def drop_sanitize_file(
        self,
        filename: str,
        size_bytes: int = 0,
        expected_sha256: str = "",
    ) -> dict[str, Any]:
        return self.call(
            "drop_sanitize_file",
            {
                "filename": filename,
                "sizeBytes": int(size_bytes),
                "expectedSha256": expected_sha256,
            },
        )

    def sync_plan_bookmarks(
        self,
        local: list[dict[str, Any]],
        remote: list[dict[str, Any]],
        last_sync_ms: int = 0,
    ) -> dict[str, Any]:
        return self.call(
            "sync_plan_bookmarks",
            {
                "lastSyncMs": int(last_sync_ms),
                "local": list(local),
                "remote": list(remote),
            },
        )

    def research_brief(self, goal: str, sources: list[dict[str, Any]]) -> dict[str, Any]:
        return self.call(
            "research_brief",
            {"goal": goal, "sources": list(sources)},
        )

    def mcp_start(self, port: Optional[int] = None) -> dict[str, Any]:
        payload: dict[str, Any] = {}
        if port is not None and int(port) > 0:
            payload["port"] = int(port)
        return self.call("mcp_start", payload)

    def mcp_stop(self) -> dict[str, Any]:
        return self.call("mcp_stop")

    def mcp_status(self) -> dict[str, Any]:
        return self.call("mcp_status")

    def mcp_update_snapshot(
        self,
        active_tab_id: str,
        active_url: str,
        active_title: str,
        active_text: str,
        tabs: list[dict[str, Any]],
    ) -> dict[str, Any]:
        safe_tabs = [
            {
                "id": str(t.get("id") or ""),
                "title": str(t.get("title") or ""),
                "url": str(t.get("url") or ""),
                "spaceId": str(t.get("spaceId") or ""),
                "isPrivate": False,
            }
            for t in tabs
            if isinstance(t, dict) and not t.get("isPrivate", False)
        ]
        payload: dict[str, Any] = {
            "tabs": safe_tabs,
            "consoleErrors": [],
        }
        if active_url or active_text:
            payload["activePage"] = {
                "tabId": active_tab_id,
                "url": active_url,
                "title": active_title,
                "text": active_text,
                "isPrivate": False,
            }
        return self.call("mcp_update_snapshot", payload)
