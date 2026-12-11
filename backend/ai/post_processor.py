"""Module hậu xử lý và làm sạch Transcript (Làm sạch ảo giác, tách câu đơn & chuẩn hóa thuật ngữ chuyên ngành).

Giải quyết triệt để các lỗi thường gặp của Whisper:
1. Lặp từ vô tận (Repetition Loop / Hallucination): 'kênh kênh kênh...' -> 'kênh'
2. Ký tự ngoại ngữ rác (Korean/Chinese/Japanese tokens do ảo giác âm lượng nhỏ: 습니다, 로...)
3. Chuẩn hóa các thuật ngữ CNTT / Web3 / Lập trình bị nhận dạng sai âm tiếng Việt.
4. Gộp các segment quá ngắn bị ngắt giữa chừng và tách các đoạn văn dài thành từng câu đơn độc lập kèm nội suy thời gian.
5. Luôn viết hoa chữ cái đầu câu và kết thúc câu bằng đúng 1 dấu chấm câu.
"""

import re
import unicodedata
from pathlib import Path
from typing import Any, List, Optional
from .models import Sentence, TranscriptOutput, Word


# Từ điển chuẩn hóa các thuật ngữ công nghệ thông tin thông dụng
DOMAIN_TERM_MAPPINGS = [
    (r"\b(?:javascript)\b", "JavaScript"),
    (r"\b(?:nodejs|node\s*js)\b", "Node.js"),
    (r"\b(?:html)\b", "HTML"),
    (r"\b(?:css)\b", "CSS"),
    (r"\b(?:vscode|vs\s*code)\b", "VS Code"),
    (r"\b(?:document\s*chấm\s*write)\b", "document.write"),
    (r"\b(?:console\s*chấm\s*log)\b", "console.log"),
    (r"\b(?:blockchain)\b", "Blockchain"),
    (r"\b(?:web3)\b", "Web3"),
]

# Chỉ coi dấu kết thúc câu hoặc mệnh đề hoàn chỉnh (., ?, !, …, ,, ;, :) là ranh giới đóng segment
SENTENCE_END_PUNCTUATION = ('.', '?', '!', '…', '...', ',', ';', ':')

# Biểu thức chính quy tách câu tại dấu ., ?, !, … nhưng KHÔNG tách bên trong tên kỹ thuật như Node.js, document.write, console.log, v.v.
SENTENCE_BOUNDARY_RE = re.compile(r'(?<=[.?!…])\s+(?=[A-ZÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ"\'“‘(\[])')


def clean_hallucination_and_artifacts(text: str) -> str:
    """Loại bỏ triệt để ảo giác lặp từ, ký tự ngoại ngữ rác (Hàn, Trung, Nhật)."""
    if not text:
        return ""

    cleaned = re.sub(r"[\uac00-\ud7a3\u4e00-\u9fff\u3040-\u30ff]+", "", text)
    cleaned = re.sub(r"(?:kênh|kên)(\s+(?:kênh|kên)){2,}", "kênh", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"\b(\w+)(?:\s+\1){2,}\b", r"\1", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"xin lỗimillion", "", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"asingly number thôi", "", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"\s{2,}", " ", cleaned)
    cleaned = re.sub(r"\s+([,.\?!])", r"\1", cleaned)
    return cleaned.strip()


def correct_domain_terminology(text: str) -> str:
    """Chuẩn hóa các thuật ngữ chuyên ngành công nghệ / lập trình / Web3."""
    if not text:
        return ""

    result = text
    for pattern, replacement in DOMAIN_TERM_MAPPINGS:
        result = re.sub(pattern, replacement, result, flags=re.IGNORECASE)

    return result


def ensure_sentence_casing_and_punctuation(text: str) -> str:
    """Đảm bảo trong 1 câu thì chữ ở đầu câu luôn viết hoa, và cuối câu luôn có đúng 1 dấu chấm (hoặc dấu hỏi/than)."""
    if not text:
        return ""

    text = text.strip()
    if not text:
        return ""

    start_idx = 0
    while start_idx < len(text) and text[start_idx] in ('"', "'", '“', '‘', '(', '[', '{', ' '):
        start_idx += 1

    if start_idx < len(text) and text[start_idx].isalpha():
        text = text[:start_idx] + text[start_idx].upper() + text[start_idx + 1:]

    text = text.rstrip(" \t,;:-")

    if text.endswith("?"):
        text = text.rstrip("?").rstrip() + "?"
    elif text.endswith("!"):
        text = text.rstrip("!").rstrip() + "!"
    elif text.endswith("..."):
        text = text.rstrip(".").rstrip() + "."
    elif text.endswith("…"):
        text = text.rstrip("…").rstrip() + "."
    elif text.endswith("."):
        text = text.rstrip(".").rstrip() + "."
    else:
        text = text + "."

    return text


def post_process_sentence(text: str) -> str:
    """Xử lý toàn diện một câu văn bản: dọn rác ảo giác + sửa từ chuyên ngành + viết hoa đầu câu & chấm cuối câu."""
    cleaned = clean_hallucination_and_artifacts(text)
    corrected = correct_domain_terminology(cleaned)
    formatted = ensure_sentence_casing_and_punctuation(corrected)
    return formatted


def is_ending_with_punctuation(text: str) -> bool:
    """Kiểm tra xem câu có kết thúc bằng dấu kết thúc câu (., ?, !, …) hay không."""
    t = text.strip().rstrip('"\'”)]{}')
    return bool(t) and t.endswith(SENTENCE_END_PUNCTUATION)


def split_text_into_sentences(text: str) -> List[str]:
    """Tách một đoạn văn bản dài chứa nhiều câu thành danh sách các câu đơn độc lập."""
    if not text or not text.strip():
        return []

    raw_parts = SENTENCE_BOUNDARY_RE.split(text.strip())
    sentences: List[str] = []

    for part in raw_parts:
        p = part.strip()
        if not p:
            continue
        word_count = len(p.split())
        # Nếu mảnh trước đó quá ngắn (<= 2 từ, ví dụ "OK!", "Nha!", "Rồi.") thì ghép vào câu kế tiếp
        if sentences and len(sentences[-1].split()) <= 2:
            sentences[-1] = f"{sentences[-1]} {p}"
        else:
            sentences.append(p)

    # Nếu mảnh cuối cùng quá ngắn (<= 2 từ) thì ghép vào câu liền trước
    if len(sentences) > 1 and len(sentences[-1].split()) <= 2:
        last_part = sentences.pop()
        sentences[-1] = f"{sentences[-1]} {last_part}"

    return [ensure_sentence_casing_and_punctuation(s) for s in sentences if s.strip()]


def normalize_word_items(words: Optional[list]) -> List[dict]:
    """Chuẩn hóa danh sách từ (Word hoặc dict) thành danh sách dict gọn và tăng dần theo start."""
    if not words:
        return []
    result: List[dict] = []
    for item in words:
        if isinstance(item, dict):
            raw_word = str(item.get("word") or "").strip()
            w_start = item.get("start")
            w_end = item.get("end")
        else:
            raw_word = str(getattr(item, "word", "") or "").strip()
            w_start = getattr(item, "start", None)
            w_end = getattr(item, "end", None)
        if not raw_word or w_start is None or w_end is None:
            continue
        s_val = round(max(0.0, float(w_start)), 3)
        e_val = round(max(float(w_end), s_val), 3)
        result.append({"word": raw_word, "start": s_val, "end": e_val})
    result.sort(key=lambda w: (w["start"], w["end"]))
    return result


def _normalized_alnum_len(text: str) -> int:
    """Đếm số ký tự chữ/số sau khi bỏ dấu tiếng Việt và khoảng trắng (F23 FR-1b)."""
    if not text:
        return 1
    s = text.replace("đ", "d").replace("Đ", "D")
    s = unicodedata.normalize("NFD", s)
    count = sum(1 for ch in s if unicodedata.category(ch) != "Mn" and ch.isalnum())
    return max(1, count)


def align_sentences_to_words(
    texts: List[str],
    words: Optional[list],
    fallback_start: Optional[float] = None,
    fallback_end: Optional[float] = None,
) -> List[dict]:
    """Căn chỉnh danh sách câu vào dãy mốc từ Whisper, dịch biên câu tới ranh giới từ gần nhất (F23 FR-1b)."""
    clean_texts = [ensure_sentence_casing_and_punctuation(t) for t in texts if t and t.strip()]
    if not clean_texts:
        return []

    norm_words = normalize_word_items(words)
    if not norm_words:
        start_val = float(fallback_start) if fallback_start is not None else 0.0
        end_val = float(fallback_end) if fallback_end is not None else max(start_val + 0.5, start_val)
        return _interpolate_texts_without_words(start_val, end_val, clean_texts)

    if len(clean_texts) == 1:
        return [{
            "start": norm_words[0]["start"],
            "end": norm_words[-1]["end"],
            "text": clean_texts[0],
            "words": list(norm_words),
        }]

    sent_lens = [_normalized_alnum_len(t) for t in clean_texts]
    total_sent_chars = sum(sent_lens)
    num_sents = len(clean_texts)
    num_words = len(norm_words)

    if num_words >= num_sents:
        word_lens = [_normalized_alnum_len(w["word"]) for w in norm_words]
        cum_word_chars = [0]
        for wl in word_lens:
            cum_word_chars.append(cum_word_chars[-1] + wl)
        total_word_chars = max(1, cum_word_chars[-1])

        aligned: List[dict] = []
        prev_idx = 0
        cum_sent = 0
        for idx in range(num_sents - 1):
            cum_sent += sent_lens[idx]
            target_pos = (cum_sent / total_sent_chars) * total_word_chars
            min_k = prev_idx + 1
            max_k = num_words - (num_sents - 1 - idx)
            best_k = min(
                range(min_k, max_k + 1),
                key=lambda k: abs(cum_word_chars[k] - target_pos),
            )
            w_slice = norm_words[prev_idx:best_k]
            aligned.append({
                "start": w_slice[0]["start"],
                "end": w_slice[-1]["end"],
                "text": clean_texts[idx],
                "words": list(w_slice),
            })
            prev_idx = best_k

        tail_slice = norm_words[prev_idx:]
        aligned.append({
            "start": tail_slice[0]["start"],
            "end": tail_slice[-1]["end"],
            "text": clean_texts[-1],
            "words": list(tail_slice),
        })
        return aligned

    # Trường hợp hiếm: ít từ hơn số câu -> nội suy mốc rồi gắn mỗi từ về câu gần nhất
    base_items = _interpolate_texts_without_words(
        norm_words[0]["start"], norm_words[-1]["end"], clean_texts
    )
    for item in base_items:
        item["words"] = []
    for w in norm_words:
        w_mid = (w["start"] + w["end"]) * 0.5
        best_item = min(
            base_items,
            key=lambda it: abs(((it["start"] + it["end"]) * 0.5) - w_mid),
        )
        best_item["words"].append(w)
    for item in base_items:
        if item["words"]:
            item["start"] = item["words"][0]["start"]
            item["end"] = item["words"][-1]["end"]
    return base_items


def _interpolate_texts_without_words(start: float, end: float, sentence_texts: List[str]) -> List[dict]:
    """Nội suy mốc thời gian [start, end] theo tỷ lệ độ dài ký tự khi không có words."""
    if not sentence_texts:
        return []
    if len(sentence_texts) == 1:
        return [{
            "start": round(float(start), 2),
            "end": round(float(end), 2),
            "text": sentence_texts[0],
        }]

    total_duration = max(0.01, float(end) - float(start))
    char_lengths = [max(1, len(s)) for s in sentence_texts]
    total_chars = sum(char_lengths)

    result: List[dict] = []
    curr_start = float(start)
    for idx, (s_text, c_len) in enumerate(zip(sentence_texts, char_lengths)):
        if idx == len(sentence_texts) - 1:
            curr_end = round(float(end), 2)
        else:
            ratio = c_len / total_chars
            curr_end = round(curr_start + total_duration * ratio, 2)
            if curr_end <= curr_start:
                curr_end = round(curr_start + 0.05, 2)

        result.append({
            "start": round(curr_start, 2),
            "end": curr_end,
            "text": s_text,
        })
        curr_start = curr_end

    return result


def split_segment_into_timed_sentences(
    start: float,
    end: float,
    text: str,
    words: Optional[list] = None,
) -> List[dict]:
    """Tách một segment có thể chứa nhiều câu thành các câu đơn kèm mốc từ (nếu có) hoặc nội suy."""
    sentence_texts = split_text_into_sentences(text)
    if not sentence_texts:
        return []

    norm_words = normalize_word_items(words)
    if norm_words:
        return align_sentences_to_words(
            sentence_texts,
            norm_words,
            fallback_start=start,
            fallback_end=end,
        )

    return _interpolate_texts_without_words(start, end, sentence_texts)


def merge_fragmented_segments(
    segments: list,
    max_merged_duration: float = 7.0,
    max_merged_words: int = 20
) -> list[dict]:
    """Hậu xử lý gộp các segment bị ngắt vụn quá ngắn, bảo toàn mốc từng từ (words) khi gộp hoặc tách."""
    merged: list[dict] = []
    current: dict[str, Any] | None = None

    for seg in segments:
        raw_text = getattr(seg, "text", "") if hasattr(seg, "text") else seg.get("text", "")
        s_start = getattr(seg, "start", 0.0) if hasattr(seg, "start") else seg.get("start", 0.0)
        s_end = getattr(seg, "end", 0.0) if hasattr(seg, "end") else seg.get("end", 0.0)
        raw_words = getattr(seg, "words", None) if hasattr(seg, "words") else seg.get("words")
        seg_words = normalize_word_items(raw_words)

        cleaned_text = clean_hallucination_and_artifacts(raw_text)
        cleaned_text = correct_domain_terminology(cleaned_text).strip()
        if not cleaned_text:
            continue

        if current is None:
            current = {
                "start": round(float(s_start), 3 if seg_words else 2),
                "end": round(float(s_end), 3 if seg_words else 2),
                "text": cleaned_text,
                "words": list(seg_words),
            }
        else:
            combined_duration = float(s_end) - float(current["start"])
            combined_words = len(current["text"].split()) + len(cleaned_text.split())
            gap = float(s_start) - float(current["end"])

            # Chỉ gộp nếu câu trước chưa có dấu kết thúc, khoảng nghỉ ngắn (<= 0.8s), đủ ngắn
            # và hai đoạn đồng nhất về trạng thái có/không có words (tránh gộp lẫn làm cụt mốc thời gian)
            should_merge = (
                not is_ending_with_punctuation(current["text"])
                and combined_duration <= max_merged_duration
                and combined_words <= max_merged_words
                and gap <= 0.8
                and bool(current["words"]) == bool(seg_words)
            )

            if should_merge:
                current["text"] = f"{current['text']} {cleaned_text}"
                current["end"] = round(float(s_end), 3 if (current["words"] or seg_words) else 2)
                if seg_words:
                    current["words"].extend(seg_words)
            else:
                merged.extend(
                    split_segment_into_timed_sentences(
                        current["start"],
                        current["end"],
                        current["text"],
                        words=current["words"] or None,
                    )
                )
                current = {
                    "start": round(float(s_start), 3 if seg_words else 2),
                    "end": round(float(s_end), 3 if seg_words else 2),
                    "text": cleaned_text,
                    "words": list(seg_words),
                }

    if current is not None:
        merged.extend(
            split_segment_into_timed_sentences(
                current["start"],
                current["end"],
                current["text"],
                words=current["words"] or None,
            )
        )

    return merged


def post_process_transcript(transcript: TranscriptOutput) -> TranscriptOutput:
    """Lọc rác, tách các đoạn văn dài thành câu đơn và chuẩn hóa mã định danh câu Sxxxx (giữ nguyên words & approximate)."""
    was_approximate = bool(transcript.approximate) or any(
        bool(getattr(s, "approximate", False)) for s in transcript.sentences
    )
    merged_items = merge_fragmented_segments(transcript.sentences)
    digit_count = 5 if len(merged_items) > 9999 else 4

    has_any_words = False
    new_sentences: list[Sentence] = []
    for idx, item in enumerate(merged_items, start=1):
        formatted_text = ensure_sentence_casing_and_punctuation(item["text"])
        raw_words = item.get("words")
        word_models = [Word(**w) if isinstance(w, dict) else w for w in raw_words] if raw_words else None
        if word_models:
            has_any_words = True
        new_sentences.append(
            Sentence(
                id=f"S{idx:0{digit_count}d}",
                start=item["start"],
                end=item["end"],
                text=formatted_text,
                words=word_models,
                approximate=True if (was_approximate and not word_models) else None,
            )
        )

    transcript.sentences = new_sentences
    if was_approximate and new_sentences and not has_any_words:
        transcript.approximate = True
    elif has_any_words:
        transcript.approximate = None
    return transcript


KNOWN_MEDIA_EXTENSIONS = {
    ".mp4", ".mkv", ".webm", ".mov", ".avi", ".flv", ".wmv", ".m4v", ".ts",
    ".mp3", ".wav", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wma",
    ".json", ".srt", ".vtt", ".txt",
}


def sanitize_transcript_stem(name: str) -> str:
    """Chuẩn hóa stem tên file transcript: không dấu tiếng Việt, không khoảng trắng, chỉ gồm ký tự ASCII an toàn."""
    if not name:
        return "video"
    p = Path(name)
    raw_stem = p.stem if p.suffix.lower() in KNOWN_MEDIA_EXTENSIONS else name
    # 1. Bỏ dấu tiếng Việt (đ/Đ và các dấu thanh Unicode)
    s = raw_stem.replace("đ", "d").replace("Đ", "D")
    s = unicodedata.normalize("NFD", s)
    s = "".join(ch for ch in s if unicodedata.category(ch) != "Mn")
    # 2. Thay thế khoảng trắng, dấu chấm và dấu ngoặc bằng gạch nối '-', giữ gạch dưới hợp lệ
    s = re.sub(r"[\s\.\(\)\[\]\{\}]+", "-", s)
    s = re.sub(r"[^a-zA-Z0-9_-]+", "", s)
    s = re.sub(r"-+", "-", s)
    s = re.sub(r"_+", "_", s)
    s = s.strip("-_").lower()
    return s or "video"

