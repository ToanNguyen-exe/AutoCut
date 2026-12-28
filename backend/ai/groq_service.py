"""
Module tích hợp Groq Cloud Whisper API (whisper-large-v3) cho AutoCut.
Bóc băng âm thanh siêu tốc (~1-3 giây) trực tiếp từ Groq Cloud mà không cần tải model nặng về máy.
"""

import os
import re
import math
import json
import logging
import shutil
import tempfile
import urllib.request
import urllib.error
import subprocess
from pathlib import Path
from typing import Optional, Dict, Any, List

from .models import TranscriptOutput, Sentence, Word
from .config_loader import atomic_write_text, default_ai_config, log_ai_api_error, resolve_work_dir
from .post_processor import (
    clean_hallucination_and_artifacts,
    correct_domain_terminology,
    normalize_word_items,
    sanitize_transcript_stem,
)
from .prompt_builder import build_initial_prompt

logger = logging.getLogger("AutoCut.AI.Groq")

PROJECT_ROOT = resolve_work_dir()
CACHE_DIR = PROJECT_ROOT / "cache"
TRANSCRIPTS_DIR = PROJECT_ROOT / "transcripts"
DEFAULT_GROQ_WHISPER_URL = "https://api.groq.com/openai/v1/audio/transcriptions"


def is_hallucinated_segment(seg: Dict[str, Any]) -> bool:
    """Cờ ảo giác của Whisper: đoạn gần như không có tiếng nói thật hoặc lặp word loop."""
    try:
        no_speech_prob = float(seg.get("no_speech_prob") or 0.0)
    except (TypeError, ValueError):
        no_speech_prob = 0.0
    try:
        compression_ratio = float(seg.get("compression_ratio") or 0.0)
    except (TypeError, ValueError):
        compression_ratio = 0.0
    return no_speech_prob > 0.6 or compression_ratio > 2.4


def _resolve_ffmpeg_exe() -> str:
    """Tìm binary ffmpeg (ưu tiên PATH hệ thống, fallback sang imageio-ffmpeg có sẵn trong venv)."""
    configured = os.getenv("FFMPEG_PATH")
    if configured and Path(configured).exists():
        return configured
    found = shutil.which("ffmpeg")
    if found:
        return found
    try:
        import imageio_ffmpeg
        bundled = imageio_ffmpeg.get_ffmpeg_exe()
        if bundled and Path(bundled).exists():
            return bundled
    except Exception:
        pass
    return "ffmpeg"


def _resolve_ffprobe_exe() -> str:
    """Tìm binary ffprobe (ưu tiên FFMPEG/FFPROBE env hoặc PATH hệ thống)."""
    configured = os.getenv("FFPROBE_PATH")
    if configured and Path(configured).exists():
        return configured
    found = shutil.which("ffprobe")
    if found:
        return found
    return "ffprobe"


def _resolve_groq_whisper_model(explicit_model: Optional[str] = None) -> str:
    if explicit_model:
        return explicit_model
    env_model = (os.getenv("GROQ_WHISPER_MODEL") or "").strip()
    if env_model:
        return env_model
    raw_cfg = getattr(default_ai_config, "raw_config", None) or {}
    cfg_model = str(raw_cfg.get("transcript", {}).get("model") or "").strip()
    if cfg_model and "whisper" in cfg_model.lower():
        return cfg_model
    return "whisper-large-v3"


def get_video_duration_seconds(video_path: str) -> float:
    try:
        cmd = [
            _resolve_ffprobe_exe(), "-v", "error",
            "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1",
            str(video_path)
        ]
        out = subprocess.check_output(cmd, creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0)
        return float(out.decode().strip())
    except Exception:
        return 0.0


def extract_audio_mp3(video_path: str, output_mp3_path: str) -> bool:
    """
    Trích xuất âm thanh từ video sang định dạng mp3 mono bằng ffmpeg.
    Tự động tính toán bitrate (16k - 64k) để đảm bảo file luôn < 22MB,
    hoàn toàn an toàn trong giới hạn 25MB của Groq Whisper Cloud API.
    """
    dur = get_video_duration_seconds(video_path)
    if dur > 0:
        # Nhắm tới dung lượng file ~20MB để an toàn tuyệt đối dưới ngưỡng 25MB của Groq
        calculated_bitrate = int((20 * 1024 * 8) / dur)
        bitrate = f"{max(16, min(64, calculated_bitrate))}k"
    else:
        bitrate = "32k"

    cmd = [
        _resolve_ffmpeg_exe(),
        "-y",
        "-i", str(video_path),
        "-vn",
        "-ar", "16000",
        "-ac", "1",
        "-b:a", bitrate,
        str(output_mp3_path)
    ]
    try:
        proc = subprocess.run(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
            check=True
        )
        return Path(output_mp3_path).exists() and Path(output_mp3_path).stat().st_size > 0
    except Exception as e:
        logger.warning(f"Khong the trich xuat mp3 bang ffmpeg: {e}. Se dung file goc.")
        return False


def call_groq_whisper_api(
    audio_path: str,
    api_key: str,
    model: str = "whisper-large-v3",
    language: str = "vi",
    prompt: Optional[str] = None,
    api_url: Optional[str] = None,
    request_word_timestamps: bool = True,
) -> Dict[str, Any]:
    """
    Gửi file âm thanh đến Groq Whisper API qua multipart/form-data.
    Dùng SpooledTemporaryFile stream từng chunk 64KB thay vì nhân đôi bytes trong RAM.
    """
    url = (
        api_url
        or getattr(default_ai_config, "whisper_api_url", None)
        or DEFAULT_GROQ_WHISPER_URL
    )
    boundary = "----WebKitFormBoundary7MA4YWxkTrZu0gW"

    with tempfile.SpooledTemporaryFile(max_size=512 * 1024, mode="w+b") as payload:
        def add_field(name: str, val: str):
            payload.write(f"--{boundary}\r\n".encode("utf-8"))
            payload.write(f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode("utf-8"))
            payload.write(f"{val}\r\n".encode("utf-8"))

        def add_file(name: str, filepath: str):
            filename = Path(filepath).name
            payload.write(f"--{boundary}\r\n".encode("utf-8"))
            payload.write(f'Content-Disposition: form-data; name="{name}"; filename="{filename}"\r\n'.encode("utf-8"))
            payload.write(b"Content-Type: audio/mpeg\r\n\r\n")
            with open(filepath, "rb") as f:
                shutil.copyfileobj(f, payload, length=65536)
            payload.write(b"\r\n")

        add_field("model", model)
        add_field("response_format", "verbose_json")
        if request_word_timestamps:
            add_field("timestamp_granularities[]", "segment")
            add_field("timestamp_granularities[]", "word")
        if language:
            add_field("language", language)
        if prompt:
            add_field("prompt", prompt)
        add_file("file", audio_path)
        payload.write(f"--{boundary}--\r\n".encode("utf-8"))

        content_length = payload.tell()
        payload.seek(0)

        req = urllib.request.Request(url, data=payload, method="POST")
        req.add_header("Authorization", f"Bearer {api_key}")
        req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
        req.add_header("Content-Length", str(content_length))
        # Header User-Agent để vượt qua Cloudflare (tránh lỗi 403 error code 1010)
        req.add_header(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        )

        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                data = resp.read().decode("utf-8")
                logger.info(f"[GROQ] Model: {model}")
                return json.loads(data)
        except urllib.error.HTTPError as http_err:
            err_body = http_err.read().decode("utf-8", errors="ignore")
            # F23 §6.4: nếu endpoint Groq/proxy không hỗ trợ timestamp_granularities[], thử lại không có tham số này (FR-3).
            if request_word_timestamps and http_err.code == 400 and "timestamp_granularities" in err_body.lower():
                logger.warning("[GROQ] API khong ho tro timestamp_granularities[]=word, thu lai khong co moc tu.")
                return call_groq_whisper_api(
                    audio_path=audio_path,
                    api_key=api_key,
                    model=model,
                    language=language,
                    prompt=prompt,
                    api_url=api_url,
                    request_word_timestamps=False,
                )
            wrapped = RuntimeError(f"Groq API tra ve loi {http_err.code}: {err_body}")
            log_ai_api_error(logger, "GROQ", model, wrapped, is_fatal=True)
            raise wrapped
        except Exception as e:
            log_ai_api_error(logger, "GROQ", model, e, is_fatal=True)
            raise e


def _overlap_token_set(text: str) -> set[str]:
    norm = re.sub(r"[^\w\s]", " ", (text or "").lower(), flags=re.UNICODE)
    return {tok for tok in norm.split() if len(tok) > 1}


def _is_duplicate_overlap_segment(
    seg_start: float,
    seg_end: float,
    seg_text: str,
    tail_segments: List[Dict[str, Any]],
) -> bool:
    """Phát hiện câu bị lặp lại ở vùng overlap giữa 2 chunk Groq liên tiếp."""
    if not tail_segments:
        return False
    last_end = float(tail_segments[-1].get("end") or 0.0)
    if seg_start > last_end + 1.0:
        return False

    # Nếu hoàn toàn nằm gọn trong khoảng thời gian đã bóc băng trước đó
    if seg_end <= last_end - 0.3:
        return True

    cand_norm = re.sub(r"\s+", " ", re.sub(r"[^\w\s]", " ", (seg_text or "").lower())).strip()
    cand_tokens = _overlap_token_set(seg_text)

    for prev in tail_segments[-3:]:
        p_start = float(prev.get("start") or 0.0)
        p_end = float(prev.get("end") or 0.0)
        if seg_start > p_end + 1.0 or seg_end < p_start - 1.0:
            continue
        prev_norm = re.sub(r"\s+", " ", re.sub(r"[^\w\s]", " ", str(prev.get("text") or "").lower())).strip()
        if cand_norm and prev_norm and (cand_norm == prev_norm or cand_norm in prev_norm or prev_norm in cand_norm):
            return True
        prev_tokens = _overlap_token_set(str(prev.get("text") or ""))
        if cand_tokens and prev_tokens:
            inter = len(cand_tokens & prev_tokens)
            smaller = min(len(cand_tokens), len(prev_tokens))
            if smaller > 0 and (inter / smaller) >= 0.6:
                return True
    return False


def transcribe_audio_in_chunks(
    audio_path: str,
    api_key: str,
    total_duration: float,
    model: str = "whisper-large-v3",
    language: str = "vi",
    chunk_len_sec: float = 1200.0,
    prompt: Optional[str] = None,
    overlap_sec: float = 5.0,
    bitrate: str = "48k",
) -> Dict[str, Any]:
    """
    Chia nhỏ tệp media dài thành các chunk 20 phút ở bitrate rõ nét (48kbps mono 16kHz)
    kèm vùng đệm overlap 5s và khử trùng lặp biên, gọi Groq Whisper tuần tự và cộng dồn offset thời gian.
    """
    if total_duration <= 0:
        total_duration = get_video_duration_seconds(audio_path)

    if total_duration <= chunk_len_sec:
        return call_groq_whisper_api(audio_path, api_key, model=model, language=language, prompt=prompt)

    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    all_segments: List[Dict[str, Any]] = []
    all_words: List[Dict[str, Any]] = []
    chunk_idx = 0
    start_sec = 0.0
    eff_overlap = max(0.0, min(overlap_sec, chunk_len_sec * 0.25))

    total_chunks = max(1, math.ceil(total_duration / chunk_len_sec))
    try:
        from .progress_reporter import report_progress
    except (ImportError, ValueError):
        from progress_reporter import report_progress

    while start_sec < total_duration:
        chunk_start = max(0.0, start_sec - (eff_overlap if chunk_idx > 0 else 0.0))
        nominal_end = min(total_duration, start_sec + chunk_len_sec)
        curr_len = max(0.1, nominal_end - chunk_start)
        chunk_file = CACHE_DIR / f"chunk_{os.getpid()}_{chunk_idx}.mp3"

        display_chunk_no = min(chunk_idx + 1, total_chunks)
        chunk_start_ratio = min(1.0, chunk_idx / total_chunks)
        chunk_end_percent = 10.0 + 60.0 * min(1.0, display_chunk_no / total_chunks)
        report_progress(
            "whisper",
            chunk_start_ratio,
            f"Đang bóc băng phần {display_chunk_no}/{total_chunks}...",
            stage_end=chunk_end_percent,
            force_flush=(chunk_idx == 0),
        )

        cmd = [
            _resolve_ffmpeg_exe(), "-y",
            "-nostats", "-loglevel", "error",
            "-ss", f"{chunk_start:.2f}",
            "-i", str(audio_path),
            "-t", f"{curr_len:.2f}",
            "-vn",
            "-ar", "16000",
            "-ac", "1",
            "-b:a", bitrate,
            str(chunk_file)
        ]
        try:
            # Không dùng PIPE: ffmpeg ghi tiến trình ra stderr liên tục, pipe 64KB đầy
            # là ffmpeg block còn Python thì chờ tới hết process → treo, và buffer
            # stderr tích trong RAM.
            subprocess.run(
                cmd,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                creationflags=subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0,
                check=True
            )
            logger.info(
                f"[GROQ CHUNK] Dang boc bang chunk {chunk_idx + 1} "
                f"({chunk_start:.1f}s -> {nominal_end:.1f}s / tong {total_duration:.1f}s)..."
            )
            chunk_res = call_groq_whisper_api(
                audio_path=str(chunk_file),
                api_key=api_key,
                model=model,
                language=language,
                prompt=prompt,
            )
            chunk_prev_end = float(all_segments[-1].get("end") or 0.0) if all_segments else 0.0
            for seg in chunk_res.get("segments", []):
                abs_start = round(float(seg.get("start") or 0.0) + chunk_start, 2)
                abs_end = round(float(seg.get("end") or 0.0) + chunk_start, 2)
                seg_text = str(seg.get("text") or "").strip()
                if not seg_text:
                    continue
                if chunk_idx > 0 and _is_duplicate_overlap_segment(abs_start, abs_end, seg_text, all_segments):
                    continue
                if all_segments:
                    prev_end = float(all_segments[-1].get("end") or 0.0)
                    if abs_start < prev_end:
                        abs_start = round(prev_end, 2)
                if abs_end <= abs_start:
                    abs_end = round(abs_start + 0.5, 2)
                seg_copy = dict(seg)
                seg_copy["start"] = abs_start
                seg_copy["end"] = abs_end
                if isinstance(seg.get("words"), list):
                    shifted_seg_words = []
                    for w in seg["words"]:
                        w_text = str(w.get("word") or "").strip()
                        if not w_text:
                            continue
                        ws = round(float(w.get("start") or 0.0) + chunk_start, 3)
                        we = round(max(float(w.get("end") or 0.0) + chunk_start, ws), 3)
                        shifted_seg_words.append({"word": w_text, "start": ws, "end": we})
                    seg_copy["words"] = shifted_seg_words
                all_segments.append(seg_copy)

            for w in chunk_res.get("words", []) or []:
                w_text = str(w.get("word") or "").strip()
                if not w_text:
                    continue
                ws = round(float(w.get("start") or 0.0) + chunk_start, 3)
                we = round(max(float(w.get("end") or 0.0) + chunk_start, ws), 3)
                if chunk_idx > 0 and ((ws + we) * 0.5) <= chunk_prev_end:
                    continue
                all_words.append({"word": w_text, "start": ws, "end": we})
            del chunk_res
        finally:
            if chunk_file.exists():
                try:
                    chunk_file.unlink()
                except Exception:
                    pass

        start_sec += chunk_len_sec
        chunk_idx += 1
        report_progress(
            "whisper",
            min(1.0, chunk_idx / total_chunks),
            f"Đã bóc băng xong phần {min(chunk_idx, total_chunks)}/{total_chunks}",
            force_flush=True,
        )

    return {
        "segments": all_segments,
        "words": all_words,
        "duration": total_duration,
        "text": " ".join(s.get("text", "") for s in all_segments)
    }


def transcribe_with_groq(
    media_path: str,
    api_key: Optional[str] = None,
    output_file: Optional[str] = None,
    save_to_transcripts: bool = True,
    outline_text: Optional[str] = None,
    language: Optional[str] = None,
    model: Optional[str] = None,
) -> TranscriptOutput:
    """Thực thi bóc băng hoàn chỉnh với Groq Whisper và lưu kết quả vào file."""
    p = Path(media_path)
    if not p.exists():
        raise FileNotFoundError(f"Không tìm thấy file: {media_path}")

    groq_key = (
        api_key
        or os.getenv("WHISPER_API_KEY")
        or os.getenv("GROQ_API_KEY")
        or getattr(default_ai_config, "whisper_api_key", "")
    )
    if not groq_key or not groq_key.startswith("gsk_"):
        logger.error("[GROQ-API_KEY_ERROR] Thieu/sai GROQ_API_KEY trong .env")
        raise ValueError("Chưa cấu hình GROQ_API_KEY hoặc WHISPER_API_KEY của Groq (bắt đầu bằng gsk_...) trong .env!")

    eff_language = language or getattr(default_ai_config, "whisper_language", "vi") or "vi"
    eff_model = _resolve_groq_whisper_model(model)
    use_outline = getattr(default_ai_config, "use_outline_as_prompt", True)
    initial_prompt = build_initial_prompt(outline_text if use_outline else None)

    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    TRANSCRIPTS_DIR.mkdir(parents=True, exist_ok=True)

    # 1. Nếu video dài (> 20 phút): cắt chunk trực tiếp ở 48kbps mono kèm overlap 5s
    # thay vì nén cả video dài xuống 16kbps gây nghẹt tiếng.
    dur = get_video_duration_seconds(str(p))
    chunk_len_sec = 1200.0
    if dur > chunk_len_sec:
        logger.info(
            f"[GROQ] Video dai ({dur:.1f}s > {chunk_len_sec:.0f}s) -> "
            "Cat chunk truc tiep 20 phut o 48kbps kem overlap 5s..."
        )
        api_res = transcribe_audio_in_chunks(
            audio_path=str(p),
            api_key=groq_key,
            total_duration=dur,
            model=eff_model,
            language=eff_language,
            chunk_len_sec=chunk_len_sec,
            prompt=initial_prompt,
        )
    else:
        temp_mp3 = CACHE_DIR / f"groq_audio_{p.stem}_{os.getpid()}.mp3"
        logger.info(f"[GROQ] Nen audio: {p.name}")
        extracted = extract_audio_mp3(str(p), str(temp_mp3))
        target_audio = str(temp_mp3) if extracted else str(p)

        try:
            target_path_obj = Path(target_audio)
            target_size_mb = (target_path_obj.stat().st_size / (1024 * 1024)) if target_path_obj.exists() else 0.0

            if target_size_mb > 20.0:
                logger.info(
                    f"[GROQ] File audio lon ({target_size_mb:.1f}MB) -> "
                    "Kich hoat tu dong chia chunk de dam bao an toan duoi 25MB..."
                )
                api_res = transcribe_audio_in_chunks(
                    audio_path=target_audio,
                    api_key=groq_key,
                    total_duration=dur,
                    model=eff_model,
                    language=eff_language,
                    prompt=initial_prompt,
                )
            else:
                logger.info(f"[GROQ] Goi API: {p.name}")
                api_res = call_groq_whisper_api(
                    audio_path=target_audio,
                    api_key=groq_key,
                    model=eff_model,
                    language=eff_language,
                    prompt=initial_prompt,
                )
        finally:
            if temp_mp3.exists():
                try:
                    temp_mp3.unlink()
                except Exception:
                    pass

    raw_segments = api_res.get("segments", [])
    top_words = normalize_word_items(api_res.get("words"))
    total_duration = float(api_res.get("duration") or 0.0)

    # 2. Xử lý và trích xuất TOÀN BỘ câu thực tế từ Groq Whisper (không dùng dữ liệu cứng)
    clean_name = p.name
    clean_name = re.sub(r"^[0-9a-fA-F]{64}_", "", clean_name)
    stem = Path(clean_name).stem

    sentences: List[Sentence] = []
    idx = 1
    word_cursor = 0
    has_any_words = False

    for seg in raw_segments:
        raw_text = str(seg.get("text") or "").strip()
        if not raw_text or len(raw_text) < 2:
            continue
        # Lọc bỏ các câu watermark/ảo giác vô nghĩa thường gặp trong nhạc nền của Whisper
        if re.search(r"subscribe|hãy đăng ký|ghiền mì gõ", raw_text, re.I) and seg.get("no_speech_prob", 0) > 0.2:
            continue
        if is_hallucinated_segment(seg):
            continue
        cleaned_text = correct_domain_terminology(clean_hallucination_and_artifacts(raw_text)).strip()
        if not cleaned_text or len(cleaned_text) < 2:
            continue

        s_start = round(float(seg.get("start") or 0.0), 3)
        s_end = round(float(seg.get("end") or (s_start + 1.0)), 3)
        if s_end <= s_start:
            s_end = round(s_start + 1.0, 3)

        seg_words_raw = normalize_word_items(seg.get("words"))
        if not seg_words_raw and top_words:
            # Gắn đơn điệu các từ nằm trong khoảng [s_start, s_end] của segment hiện tại
            while word_cursor < len(top_words) and top_words[word_cursor]["end"] < s_start - 0.05:
                word_cursor += 1
            seg_words_slice: List[dict] = []
            scan = word_cursor
            while scan < len(top_words):
                w = top_words[scan]
                w_mid = (w["start"] + w["end"]) * 0.5
                if w_mid <= s_end + 0.05:
                    seg_words_slice.append(w)
                    scan += 1
                else:
                    break
            word_cursor = scan
            seg_words_raw = seg_words_slice

        word_models = [Word(**w) for w in seg_words_raw] if seg_words_raw else None
        if word_models:
            has_any_words = True

        sentences.append(
            Sentence(
                id=f"S{idx:04d}",
                start=s_start,
                end=s_end,
                text=cleaned_text,
                words=word_models,
                approximate=True if not word_models else None,
            )
        )
        idx += 1

    del api_res, raw_segments

    # Nếu video không có lời thoại (hoàn toàn là nhạc nền beat không lời)
    if not sentences and total_duration > 0:
        sentences.append(
            Sentence(
                id="S0001",
                start=0.0,
                end=round(total_duration, 2),
                text=f"Âm thanh nền / Nhạc cụ (Không phát hiện lời thoại)",
                approximate=True,
            )
        )

    transcript_out = TranscriptOutput(
        video=clean_name,
        duration=round(total_duration if total_duration > 0 else 180.0, 2),
        sentences=sentences,
        approximate=True if (sentences and not has_any_words) else None,
    )

    # 3. Ghi ra 1 file transcript duy nhất cho video (trừ khi cli gọi làm bước trung gian trước Gemini Refiner):
    # transcripts/<tên_video>_transcript.json (chuẩn hóa không dấu, không khoảng cách)
    safe_stem = sanitize_transcript_stem(stem)
    dedicated_file = TRANSCRIPTS_DIR / f"{safe_stem}_transcript.json"
    json_str = transcript_out.model_dump_json(indent=2, exclude_none=True)
    if save_to_transcripts:
        atomic_write_text(dedicated_file, json_str)
        logger.info(f"[+] Da luu transcript tai: {dedicated_file}")

    # File output chỉ định (nếu có và trùng path thì đã lưu, nếu khác thì lưu vào đích)
    if output_file:
        out_p = Path(output_file)
        if out_p.parent.resolve() == TRANSCRIPTS_DIR.resolve():
            clean_stem = sanitize_transcript_stem(out_p.name.replace("_transcript.json", "").replace(".json", ""))
            out_p = TRANSCRIPTS_DIR / f"{clean_stem}_transcript.json"
        if not save_to_transcripts or out_p.resolve() != dedicated_file.resolve():
            atomic_write_text(out_p, json_str)

    return transcript_out
