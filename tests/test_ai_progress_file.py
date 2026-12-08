import json
import os
import time
from pathlib import Path
from unittest.mock import patch

import pytest

from backend.ai.progress_reporter import (
    DEFAULT_INTERVAL_SEC,
    STAGE_RANGES,
    FileProgressReporter,
    get_active_reporter,
    report_progress,
)


def _read_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def test_default_interval_is_5_seconds_and_stage_ranges_match_contract():
    assert DEFAULT_INTERVAL_SEC == 5.0
    assert STAGE_RANGES["probe"] == (0, 5)
    assert STAGE_RANGES["extract"] == (5, 10)
    assert STAGE_RANGES["whisper"] == (10, 70)
    assert STAGE_RANGES["refine"] == (70, 85)
    assert STAGE_RANGES["segment"] == (85, 98)


def test_periodic_thread_writes_latest_progress_and_stops_cleanly(tmp_path: Path):
    progress_file = tmp_path / "progress" / "job-123.json"

    with FileProgressReporter(progress_file, interval_sec=0.05) as reporter:
        assert progress_file.exists(), "Phải ghi ngay mốc khởi đầu khi mở reporter"
        initial = _read_json(progress_file)
        assert initial["status"] == "running"
        assert initial["stage"] == "probe"

        # Cập nhật trong cùng 1 chặng (không đổi stage) -> để thread nền tự ghi định kỳ
        reporter.update("whisper", 0.0, "Bắt đầu bóc băng")
        reporter.update("whisper", 0.5, "Đã bóc băng 05:00 / 10:00")

        time.sleep(0.14)
        snap = _read_json(progress_file)
        assert snap["status"] == "running"
        assert snap["stage"] == "whisper"
        assert snap["percent"] == pytest.approx(40.0, abs=0.5)
        assert snap["stageEnd"] == 70
        assert "05:00 / 10:00" in snap["message"]
        assert isinstance(snap["updatedAt"], (int, float))

    assert reporter._thread is None or not reporter._thread.is_alive()


def test_percent_is_monotonic_and_stage_change_flushes_immediately(tmp_path: Path):
    progress_file = tmp_path / "mono.json"

    # interval rất lớn (60s) để chứng minh đổi stage ghi ra file NGAY LẬP TỨC không phải chờ 60s
    with FileProgressReporter(progress_file, interval_sec=60.0) as reporter:
        reporter.update("whisper", 0.6, "Bóc băng 60%")
        snap1 = _read_json(progress_file)
        assert snap1["stage"] == "whisper"
        assert snap1["percent"] == pytest.approx(46.0, abs=0.5)

        # Thử gửi tỉ lệ nhỏ hơn (segment chồng lấn) -> percent không được giảm
        reporter.update("whisper", 0.2, "Chồng lấn nhẹ", force_flush=True)
        snap2 = _read_json(progress_file)
        assert snap2["percent"] >= snap1["percent"]

        # Chuyển sang refine -> ghi ngay ra file
        reporter.update("refine", 0.0, "Đang tinh chỉnh câu thoại")
        snap3 = _read_json(progress_file)
        assert snap3["stage"] == "refine"
        assert snap3["percent"] == pytest.approx(70.0, abs=0.5)
        assert snap3["stageEnd"] == 85


def test_mark_done_and_mark_error_semantics(tmp_path: Path):
    done_file = tmp_path / "done.json"
    with FileProgressReporter(done_file, interval_sec=60.0) as reporter:
        reporter.update("segment", 0.5, "Đang phân đoạn")
        reporter.mark_done("Hoàn tất 5 phân đoạn")
    done_data = _read_json(done_file)
    assert done_data["status"] == "done"
    assert done_data["stage"] == "done"
    assert done_data["percent"] == 100
    assert "5 phân đoạn" in done_data["message"]

    err_file = tmp_path / "err.json"
    with FileProgressReporter(err_file, interval_sec=60.0) as reporter:
        reporter.update("whisper", 0.5, "Đang bóc băng")
        reporter.mark_error("Thiếu kênh âm thanh")
    err_data = _read_json(err_file)
    assert err_data["status"] == "error"
    assert err_data["percent"] < 100, "Khi lỗi không được nhảy giả lên 100%"
    assert "Thiếu kênh âm thanh" in err_data["message"]


def test_atomic_write_retries_on_windows_permission_error_and_leaves_no_tmp(tmp_path: Path):
    progress_file = tmp_path / "win_lock.json"
    real_replace = os.replace
    attempts = {"count": 0}

    def flaky_replace(src, dst):
        attempts["count"] += 1
        if attempts["count"] <= 2:
            raise PermissionError("Simulated Windows file lock while Java reads")
        return real_replace(src, dst)

    with patch("backend.ai.progress_reporter.os.replace", side_effect=flaky_replace):
        with FileProgressReporter(progress_file, interval_sec=60.0) as reporter:
            reporter.mark_done("Xong")

    assert attempts["count"] >= 3
    assert _read_json(progress_file)["status"] == "done"
    leftover_tmps = list(tmp_path.glob("*.tmp"))
    assert leftover_tmps == [], f"Không được để sót file .tmp: {leftover_tmps}"


def test_noop_reporter_when_path_is_none_and_contextvar_helper(tmp_path: Path):
    assert get_active_reporter() is None
    report_progress("whisper", 0.5, "noop")  # không ném lỗi

    with FileProgressReporter(None) as noop:
        assert noop._thread is None
        noop.update("whisper", 0.5, "ignored")
        noop.mark_done("ignored")

    progress_file = tmp_path / "ctx.json"
    with FileProgressReporter(progress_file, interval_sec=60.0):
        assert get_active_reporter() is not None
        report_progress("refine", 0.5, "Đang sửa lô 1/2", stage_end=80, force_flush=True)
        snap = _read_json(progress_file)
        assert snap["stage"] == "refine"
        assert snap["stageEnd"] == 80
        assert "1/2" in snap["message"]

    assert get_active_reporter() is None


def test_cli_run_backend_analysis_writes_progress_file_to_done(tmp_path: Path, monkeypatch):
    from backend.ai import cli
    from backend.ai.models import Sentence, TranscriptOutput

    out_file = tmp_path / "out.json"
    prog_file = tmp_path / "prog.json"

    fake_transcript = TranscriptOutput(
        video="demo.mp4",
        duration=60.0,
        sentences=[
            Sentence(id="S0001", start=0.0, end=20.0, text="Xin chào các bạn."),
            Sentence(id="S0002", start=20.0, end=60.0, text="Nội dung chính của bài học."),
        ],
    )
    fake_segments = {
        "video": "demo.mp4",
        "lesson": "Demo",
        "mode": "analyzed",
        "reviewed": False,
        "segments": [
            {
                "section_no": 1,
                "section": "01_Demo",
                "topic_no": 1,
                "topic": "Giới thiệu",
                "slug": "gioi-thieu",
                "start_id": "S0001",
                "end_id": "S0002",
                "start": 0.0,
                "end": 60.0,
                "parts": [],
            }
        ],
    }

    monkeypatch.setattr(cli, "_find_matching_transcript_or_video", lambda **kw: fake_transcript)
    monkeypatch.setattr(cli, "save_segments_to_segments_folder", lambda *a, **kw: tmp_path / "seg.json")

    class DummyRefiner:
        model_name = "dummy"

        def __init__(self, **kw):
            pass

        def segment_transcript(self, transcript, **kw):
            return fake_segments

        def get_metrics_summary(self):
            return {"models_used": ["dummy"], "calls": 1, "total_tokens": 10, "prompt_tokens": 5, "completion_tokens": 5}

    monkeypatch.setattr("backend.ai.transcript_refiner.TranscriptRefiner", DummyRefiner)

    cli.run_backend_analysis(
        video_name="demo.mp4",
        lesson="Demo",
        file_hash=None,
        duration=60.0,
        output_path=str(out_file),
        force=False,
        url=None,
        progress_file=str(prog_file),
    )

    assert out_file.exists()
    assert prog_file.exists()
    final_prog = _read_json(prog_file)
    assert final_prog["status"] == "done"
    assert final_prog["percent"] == 100


def test_concurrent_flush_cannot_overwrite_done_with_stale_running_snapshot(tmp_path: Path):
    """[Fix #5] Luồng ghi định kỳ 5s đang dở tay không được phép ghi đè `running` lên `done`."""
    import threading

    progress_file = tmp_path / "race.json"
    real_replace = os.replace
    periodic_entered = threading.Event()
    release_periodic = threading.Event()
    first_replace_done = {"flag": False}

    def slow_first_periodic_replace(src, dst):
        # Chặn duy nhất lượt ghi từ thread khác main (mô phỏng luồng nền 5s bị preempt trước os.replace)
        if threading.current_thread().name == "sim-periodic" and not first_replace_done["flag"]:
            first_replace_done["flag"] = True
            periodic_entered.set()
            release_periodic.wait(timeout=2.0)
        return real_replace(src, dst)

    with FileProgressReporter(progress_file, interval_sec=60.0) as reporter:
        reporter.update("whisper", 0.5, "Đang bóc băng")
        with patch("backend.ai.progress_reporter.os.replace", side_effect=slow_first_periodic_replace):
            bg = threading.Thread(target=reporter._flush_snapshot, name="sim-periodic")
            bg.start()
            assert periodic_entered.wait(timeout=1.0)

            done_thread = threading.Thread(target=lambda: reporter.mark_done("Hoàn tất"), name="sim-done")
            done_thread.start()
            # Cho done_thread có cơ hội chạy tới lock rồi thả luồng periodic
            time.sleep(0.05)
            release_periodic.set()
            bg.join(timeout=2.0)
            done_thread.join(timeout=2.0)

    final_data = _read_json(progress_file)
    assert final_data["status"] == "done", f"Snapshot cũ đã ghi đè done: {final_data}"
    assert final_data["percent"] == 100


def test_groq_chunk_count_handles_tiny_fractional_remainder_without_overflow(tmp_path: Path, monkeypatch):
    """[Fix #9] Thời lượng vượt bội số chunk_len_sec < 0.001s không được báo sai 'phần 3/2'."""
    from backend.ai import groq_service

    audio_file = tmp_path / "tiny_over.mp3"
    audio_file.write_bytes(b"fake")
    messages: list[str] = []

    monkeypatch.setattr(groq_service.subprocess, "run", lambda *a, **kw: None)
    monkeypatch.setattr(
        groq_service,
        "call_groq_whisper_api",
        lambda *a, **kw: {"segments": [{"start": 0.0, "end": 1.0, "text": "ok"}]},
    )

    prog_file = tmp_path / "groq_prog.json"
    with FileProgressReporter(prog_file, interval_sec=60.0) as rep:
        orig_update = rep.update

        def spy_update(stage, ratio=0.0, message="", **kw):
            if message:
                messages.append(message)
            return orig_update(stage, ratio, message, **kw)

        monkeypatch.setattr(rep, "update", spy_update)
        groq_service.transcribe_audio_in_chunks(
            audio_path=str(audio_file),
            api_key="dummy",
            total_duration=1200.0005,
            chunk_len_sec=600.0,
        )

    assert any("1/3" in m for m in messages), f"Phải tính đúng 3 phần, nhận: {messages}"
    assert any("3/3" in m for m in messages), f"Phần cuối phải là 3/3, nhận: {messages}"
    assert not any("/2" in m for m in messages), f"Không được báo sai mẫu số /2: {messages}"


def test_stage_end_never_drops_below_percent_on_late_previous_stage_update(tmp_path: Path):
    """[Fix #5] Lời gọi muộn từ chặng trước không được làm stageEnd < percent."""
    progress_file = tmp_path / "stage_end_invariant.json"
    with FileProgressReporter(progress_file, interval_sec=60.0) as reporter:
        reporter.update("refine", 0.4, "Đang tinh chỉnh")  # 70 + 15*0.4 = 76%
        reporter.update("whisper", 0.5, "Gói muộn của whisper", force_flush=True)
        snap = _read_json(progress_file)
        assert snap["percent"] >= 76.0
        assert snap["stageEnd"] >= snap["percent"], f"stageEnd không được nhỏ hơn percent: {snap}"
