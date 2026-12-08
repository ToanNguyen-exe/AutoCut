"""Bộ ghi tiến độ phân tích AI ra tệp JSON định kỳ mỗi 5 giây (atomic write).

Thiết kế an toàn cho Windows + Spring Boot SSE:
- Luồng nền daemon tự động ghi snapshot mới nhất ra tệp mỗi `interval_sec` giây (mặc định 5s).
- Đồng thời ghi ngay lập tức mỗi khi đổi `stage` hoặc kết thúc (`done` / `error`) để không bỏ lỡ
  các bước chạy nhanh.
- Ghi nguyên tử (.tmp -> os.replace) có retry ngắn khi Windows tạm khóa file lúc Java đang đọc.
- Dùng `contextvars.ContextVar` để các tầng sâu (`whisper_service`, `groq_service`, `transcript_refiner`)
  cập nhật tiến độ bằng 1 dòng `report_progress(...)` mà không thay đổi chữ ký hàm cũ.
"""

from __future__ import annotations

import contextvars
import json
import logging
import os
import threading
import time
from pathlib import Path
from typing import Dict, Optional, Tuple, Union

logger = logging.getLogger("AutoCut.AI.Progress")

DEFAULT_INTERVAL_SEC: float = 5.0

# Khớp 100% thang chặng F10 & Frontend Hybrid Engine (analysisProgress.ts).
STAGE_RANGES: Dict[str, Tuple[int, int]] = {
    "probe": (0, 5),
    "extract": (5, 10),
    "whisper": (10, 70),
    "refine": (70, 85),
    "segment": (85, 98),
    "done": (100, 100),
}

_ACTIVE_REPORTER: contextvars.ContextVar[Optional["FileProgressReporter"]] = contextvars.ContextVar(
    "autocut_ai_progress_reporter", default=None
)

_WINDOWS_REPLACE_RETRIES = 4
_WINDOWS_REPLACE_BACKOFF_SEC = 0.04


def _clamp(value: float, low: float, high: float) -> float:
    return max(low, min(high, value))


class FileProgressReporter:
    """Quản lý trạng thái tiến độ phân tích AI và ghi JSON nguyên tử định kỳ ra đĩa."""

    def __init__(
        self,
        progress_file: Optional[Union[str, Path]],
        interval_sec: float = DEFAULT_INTERVAL_SEC,
    ) -> None:
        raw = str(progress_file).strip() if progress_file is not None else ""
        self.progress_path: Optional[Path] = Path(raw) if raw else None
        self.interval_sec: float = max(0.02, float(interval_sec))

        self._lock = threading.Lock()
        self._io_lock = threading.Lock()
        self._stop_event = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._ctx_token: Optional[contextvars.Token] = None

        self._status: str = "running"
        self._stage: str = "probe"
        self._percent: float = 2.0
        self._stage_end: float = float(STAGE_RANGES["probe"][1])
        self._message: str = "Đang kiểm tra media & chuẩn bị phân tích AI..."
        self._updated_at: float = time.time()

    def start(self) -> "FileProgressReporter":
        self._ctx_token = _ACTIVE_REPORTER.set(self)
        if self.progress_path is None:
            return self

        self._flush_snapshot()
        self._stop_event.clear()
        self._thread = threading.Thread(
            target=self._periodic_loop,
            name="autocut-ai-progress-writer",
            daemon=True,
        )
        self._thread.start()
        return self

    def __enter__(self) -> "FileProgressReporter":
        return self.start()

    def __exit__(self, exc_type, exc_val, exc_tb) -> None:
        if exc_type is not None and self._status == "running":
            err_msg = str(exc_val).strip() if exc_val else exc_type.__name__
            self.mark_error(err_msg or "Lỗi không xác định trong pipeline AI")
        self.close()

    def update(
        self,
        stage: str,
        ratio: float = 0.0,
        message: str = "",
        *,
        stage_end: Optional[float] = None,
        force_flush: bool = False,
    ) -> None:
        if self.progress_path is None:
            return

        stage_key = (stage or "whisper").strip().lower()
        low, high = STAGE_RANGES.get(stage_key, (0, 98))
        clamped_ratio = _clamp(float(ratio), 0.0, 1.0)
        computed = round(low + (high - low) * clamped_ratio, 1)

        should_flush = force_flush
        with self._lock:
            if self._status != "running":
                return
            stage_changed = stage_key != self._stage
            self._stage = stage_key
            self._percent = max(self._percent, min(99.0, computed))
            if stage_end is not None:
                self._stage_end = _clamp(float(stage_end), self._percent, 100.0)
            else:
                self._stage_end = max(self._percent, float(high))
            if message:
                self._message = str(message).strip()
            self._updated_at = time.time()
            if stage_changed:
                should_flush = True

        if should_flush:
            self._flush_snapshot()

    def mark_done(self, message: str = "Hoàn tất phân tích AI!") -> None:
        if self.progress_path is None:
            return
        with self._lock:
            self._status = "done"
            self._stage = "done"
            self._percent = 100.0
            self._stage_end = 100.0
            if message:
                self._message = str(message).strip()
            self._updated_at = time.time()
        self._flush_snapshot()
        self._stop_thread()

    def mark_error(self, message: str) -> None:
        if self.progress_path is None:
            return
        with self._lock:
            self._status = "error"
            self._message = (str(message).strip() or "Phân tích AI gặp lỗi.")[:300]
            self._updated_at = time.time()
        self._flush_snapshot()
        self._stop_thread()

    def close(self) -> None:
        self._stop_thread()
        if self._ctx_token is not None:
            try:
                _ACTIVE_REPORTER.reset(self._ctx_token)
            except ValueError as exc:
                logger.debug("[Progress] Bo qua loi reset ContextVar khi dong o luong khac: %s", exc)
            self._ctx_token = None

    def _stop_thread(self) -> None:
        self._stop_event.set()
        thread = self._thread
        if thread is not None and thread.is_alive() and thread is not threading.current_thread():
            thread.join(timeout=1.0)

    def _periodic_loop(self) -> None:
        while not self._stop_event.wait(self.interval_sec):
            with self._lock:
                if self._status != "running":
                    return
                self._updated_at = time.time()
            self._flush_snapshot()

    def _build_payload(self) -> Dict[str, object]:
        with self._lock:
            percent_val: Union[int, float] = (
                100 if self._status == "done" else round(self._percent, 1)
            )
            stage_end_val: Union[int, float] = (
                int(self._stage_end) if float(self._stage_end).is_integer() else round(self._stage_end, 1)
            )
            return {
                "status": self._status,
                "stage": self._stage,
                "percent": percent_val,
                "stageEnd": stage_end_val,
                "message": self._message,
                "updatedAt": round(self._updated_at, 3),
            }

    def _flush_snapshot(self) -> None:
        target = self.progress_path
        if target is None:
            return

        # Tuần tự hóa cặp đọc snapshot -> ghi .tmp -> os.replace để luồng định kỳ 5s
        # không bao giờ ghi đè snapshot cũ lên trạng thái mới hơn (vd: done/error).
        with self._io_lock:
            serialized = json.dumps(self._build_payload(), ensure_ascii=False, separators=(",", ":"))
            tmp_path = target.parent / f".{target.name}.{os.getpid()}.{threading.get_ident()}.tmp"
            try:
                target.parent.mkdir(parents=True, exist_ok=True)
                with open(tmp_path, "w", encoding="utf-8") as f:
                    f.write(serialized)
                    f.flush()

                last_err: Optional[OSError] = None
                for attempt in range(_WINDOWS_REPLACE_RETRIES):
                    try:
                        os.replace(tmp_path, target)
                        last_err = None
                        break
                    except OSError as exc:
                        last_err = exc
                        if attempt < _WINDOWS_REPLACE_RETRIES - 1:
                            time.sleep(_WINDOWS_REPLACE_BACKOFF_SEC * (attempt + 1))
                if last_err is not None:
                    logger.debug("[Progress] Khong the cap nhat file tien do (%s): %s", target.name, last_err)
            except OSError as exc:
                logger.debug("[Progress] Bo qua loi ghi file tien do (%s): %s", target.name, exc)
            finally:
                if tmp_path.exists():
                    try:
                        tmp_path.unlink()
                    except OSError as exc:
                        logger.debug("[Progress] Khong the xoa file tam %s: %s", tmp_path.name, exc)


def get_active_reporter() -> Optional[FileProgressReporter]:
    return _ACTIVE_REPORTER.get()


def report_progress(
    stage: str,
    ratio: float = 0.0,
    message: str = "",
    *,
    stage_end: Optional[float] = None,
    force_flush: bool = False,
) -> None:
    """Ghi nhận tiến độ vào FileProgressReporter hiện hành (no-op nếu không bật `--progress-file`)."""
    reporter = _ACTIVE_REPORTER.get()
    if reporter is None:
        return
    reporter.update(stage, ratio, message, stage_end=stage_end, force_flush=force_flush)
