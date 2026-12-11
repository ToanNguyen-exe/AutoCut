"""Kiểm thử TDD cho F23 (AI Pipeline): mốc từng từ (word_timestamps), giữ words qua post_processor & refiner, và cờ include_words."""

import json
import sys
import types
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import pytest

from backend.ai.models import Sentence, TranscriptOutput, Word
from backend.ai.post_processor import merge_fragmented_segments, post_process_transcript
from backend.ai.transcript_refiner import TranscriptRefiner, _align_sentences_to_words
from backend.ai.whisper_service import WhisperTranscriber


def test_transcript_export_include_words_flag():
    """F23 §6.4: mặc định model_dump / model_dump_json gọn (không có words); include_words=True thì xuất đủ words."""
    sent = Sentence(
        id="S0001",
        start=0.0,
        end=2.0,
        text="Xin chào các bạn.",
        words=[
            Word(word="Xin", start=0.0, end=0.4),
            Word(word="chào", start=0.4, end=0.9),
            Word(word="các", start=0.9, end=1.3),
            Word(word="bạn", start=1.3, end=2.0),
        ],
    )
    tr = TranscriptOutput(video="demo.mp4", duration=2.0, sentences=[sent])

    compact_dict = tr.model_dump(exclude_none=True)
    assert "words" not in compact_dict["sentences"][0]

    compact_json = tr.model_dump_json(exclude_none=True)
    assert '"words"' not in compact_json

    full_dict = tr.model_dump(exclude_none=True, include_words=True)
    assert "words" in full_dict["sentences"][0]
    assert len(full_dict["sentences"][0]["words"]) == 4
    assert full_dict["sentences"][0]["words"][0]["word"] == "Xin"

    full_json = tr.model_dump_json(exclude_none=True, include_words=True)
    parsed = json.loads(full_json)
    assert len(parsed["sentences"][0]["words"]) == 4


def test_whisper_words_attached_to_sentences(tmp_path):
    """F23 FR-1 & §8: WhisperTranscriber bật word_timestamps=True và gắn Word vào từng Sentence + lưu words vào cache."""
    media = tmp_path / "bai_giang.mp4"
    media.write_bytes(b"fake-video-bytes")
    cache_dir = tmp_path / "cache"
    cache_dir.mkdir()

    captured_kwargs = {}

    class FakeWhisperModel:
        def transcribe(self, path, **kwargs):
            captured_kwargs.update(kwargs)
            seg1 = SimpleNamespace(
                start=0.0,
                end=2.2,
                text="Xin chào các bạn.",
                words=[
                    SimpleNamespace(word=" Xin", start=0.05, end=0.45),
                    SimpleNamespace(word=" chào", start=0.45, end=0.95),
                    SimpleNamespace(word=" các", start=0.95, end=1.40),
                    SimpleNamespace(word=" bạn.", start=1.40, end=2.15),
                ],
            )
            seg2 = SimpleNamespace(
                start=2.5,
                end=5.0,
                text="Hôm nay học vòng lặp for.",
                words=[
                    SimpleNamespace(word=" Hôm", start=2.50, end=2.90),
                    SimpleNamespace(word=" nay", start=2.90, end=3.20),
                    SimpleNamespace(word=" học", start=3.20, end=3.60),
                    SimpleNamespace(word=" vòng", start=3.60, end=4.00),
                    SimpleNamespace(word=" lặp", start=4.00, end=4.40),
                    SimpleNamespace(word=" for.", start=4.40, end=5.00),
                ],
            )
            info = SimpleNamespace(duration=5.0)
            return iter([seg1, seg2]), info

    transcriber = WhisperTranscriber(cache_dir=str(cache_dir), device="cpu", compute_type="int8")
    transcriber._model = FakeWhisperModel()

    with patch("backend.ai.whisper_service.default_ai_config.whisper_api_key", None), patch.dict(
        "os.environ", {"WHISPER_API_KEY": ""}, clear=False
    ):
        result = transcriber.transcribe(str(media), force_recompute=True, release_after_use=False)

    assert captured_kwargs.get("word_timestamps") is True
    assert len(result.sentences) == 2
    assert result.sentences[0].words is not None
    assert len(result.sentences[0].words) == 4
    assert result.sentences[0].words[0].word == "Xin"
    assert result.sentences[0].words[0].start == pytest.approx(0.05, abs=1e-3)
    assert result.sentences[1].words is not None
    assert len(result.sentences[1].words) == 6

    # Cache phải lưu cả words (FR-1b #4)
    cache_files = list(cache_dir.glob("*_transcript.json"))
    assert len(cache_files) == 1
    cached_json = json.loads(cache_files[0].read_text(encoding="utf-8"))
    assert "words" in cached_json["sentences"][0]
    assert len(cached_json["sentences"][0]["words"]) == 4


def test_merge_fragmented_segments_keeps_words_aligned():
    """F23 §6.4 & §8: merge_fragmented_segments giữ và căn chỉnh words khi gộp lẫn khi tách câu."""
    raw = [
        # Hai mảnh bị ngắt giữa câu -> sẽ được gộp thành 1 câu
        {
            "start": 0.0,
            "end": 1.2,
            "text": "Hôm nay chúng ta",
            "words": [
                {"word": "Hôm", "start": 0.0, "end": 0.3},
                {"word": "nay", "start": 0.3, "end": 0.6},
                {"word": "chúng", "start": 0.6, "end": 0.9},
                {"word": "ta", "start": 0.9, "end": 1.2},
            ],
        },
        {
            "start": 1.3,
            "end": 2.6,
            "text": "học bài vòng lặp.",
            "words": [
                {"word": "học", "start": 1.3, "end": 1.6},
                {"word": "bài", "start": 1.6, "end": 1.9},
                {"word": "vòng", "start": 1.9, "end": 2.2},
                {"word": "lặp.", "start": 2.2, "end": 2.6},
            ],
        },
        # Một segment gồm 2 câu -> sẽ được tách thành 2 câu, chia words đúng theo ranh giới từ
        {
            "start": 4.0,
            "end": 8.0,
            "text": "Đây là câu thứ nhất. Còn đây là câu thứ hai.",
            "words": [
                {"word": "Đây", "start": 4.0, "end": 4.4},
                {"word": "là", "start": 4.4, "end": 4.7},
                {"word": "câu", "start": 4.7, "end": 5.1},
                {"word": "thứ", "start": 5.1, "end": 5.5},
                {"word": "nhất.", "start": 5.5, "end": 6.0},
                {"word": "Còn", "start": 6.2, "end": 6.5},
                {"word": "đây", "start": 6.5, "end": 6.8},
                {"word": "là", "start": 6.8, "end": 7.1},
                {"word": "câu", "start": 7.1, "end": 7.4},
                {"word": "thứ", "start": 7.4, "end": 7.7},
                {"word": "hai.", "start": 7.7, "end": 8.0},
            ],
        },
    ]

    merged = merge_fragmented_segments(raw)
    assert len(merged) == 3

    # Câu 1 là kết quả gộp 4 + 4 = 8 từ
    assert len(merged[0]["words"]) == 8
    assert merged[0]["words"][0]["word"] == "Hôm"
    assert merged[0]["words"][-1]["word"] == "lặp."

    # Câu 2 và Câu 3 là kết quả tách từ segment 2: tổng 11 từ, mốc biên trùng ranh giới từ
    assert len(merged[1]["words"]) > 0
    assert len(merged[2]["words"]) > 0
    assert len(merged[1]["words"]) + len(merged[2]["words"]) == 11
    assert merged[1]["start"] == pytest.approx(merged[1]["words"][0]["start"], abs=1e-2)
    assert merged[1]["end"] == pytest.approx(merged[1]["words"][-1]["end"], abs=1e-2)
    assert merged[2]["start"] == pytest.approx(merged[2]["words"][0]["start"], abs=1e-2)
    assert merged[2]["end"] == pytest.approx(merged[2]["words"][-1]["end"], abs=1e-2)


def test_refine_keeps_words_and_snaps_boundaries_to_words():
    """F23 AC-1c & §8: sau Gemini refine, mọi câu vẫn có words không rỗng và biên trùng biên từ Whisper."""
    w1 = [
        Word(word="chao", start=0.10, end=0.40),
        Word(word="cac", start=0.42, end=0.70),
        Word(word="ban", start=0.72, end=1.05),
        Word(word="hom", start=1.20, end=1.50),
        Word(word="nay", start=1.52, end=1.80),
        Word(word="hoc", start=1.85, end=2.20),
    ]
    w2 = [
        Word(word="vong", start=2.25, end=2.60),
        Word(word="lap", start=2.62, end=3.00),
        Word(word="for", start=3.05, end=3.50),
        Word(word="trong", start=3.55, end=3.90),
        Word(word="java", start=3.95, end=4.50),
    ]
    all_word_starts = {round(w.start, 2) for w in (w1 + w2)}
    all_word_ends = {round(w.end, 2) for w in (w1 + w2)}

    transcript = TranscriptOutput(
        video="lecture.mp4",
        duration=5.0,
        sentences=[
            Sentence(id="S0001", start=0.10, end=2.20, text="chao cac ban hom nay hoc", words=w1),
            Sentence(id="S0002", start=2.25, end=4.50, text="vong lap for trong java", words=w2),
        ],
    )

    refiner = object.__new__(TranscriptRefiner)
    refiner.models_to_try = ["gemini-2.5-flash"]
    refiner._generate_with_fallback = lambda *args, **kwargs: SimpleNamespace(
        text=json.dumps(
            {
                "merged_sentences": [
                    {
                        "start_id": "S0001",
                        "end_id": "S0002",
                        "text": "Chào các bạn. Hôm nay học vòng lặp for trong Java.",
                    }
                ]
            },
            ensure_ascii=False,
        )
    )

    result = TranscriptRefiner.refine_transcript(refiner, transcript, max_workers=1)

    assert len(result.sentences) == 2
    for sent in result.sentences:
        assert sent.words is not None and len(sent.words) > 0
        assert round(sent.start, 2) in all_word_starts
        assert round(sent.end, 2) in all_word_ends
    assert sum(len(s.words or []) for s in result.sentences) == len(w1) + len(w2)
    assert result.approximate is not True


def test_refine_without_words_marks_approximate():
    """F23 FR-1b #3 & §8: transcript không có words thì refine giữ nội suy và đặt approximate=True."""
    transcript = TranscriptOutput(
        video="legacy.mp4",
        duration=6.0,
        sentences=[
            Sentence(id="S0001", start=0.0, end=3.0, text="chao cac ban hom nay chung ta"),
            Sentence(id="S0002", start=3.0, end=6.0, text="tim hieu ve kieu du lieu python"),
        ],
    )

    refiner = object.__new__(TranscriptRefiner)
    refiner.models_to_try = ["gemini-2.5-flash"]
    refiner._generate_with_fallback = lambda *args, **kwargs: SimpleNamespace(
        text=json.dumps(
            {
                "merged_sentences": [
                    {
                        "start_id": "S0001",
                        "end_id": "S0002",
                        "text": "Chào các bạn. Hôm nay chúng ta tìm hiểu về kiểu dữ liệu Python.",
                    }
                ]
            },
            ensure_ascii=False,
        )
    )

    result = TranscriptRefiner.refine_transcript(refiner, transcript, max_workers=1)

    assert len(result.sentences) == 2
    assert result.approximate is True
    assert all(s.approximate is True for s in result.sentences)
    assert all(not s.words for s in result.sentences)


def test_groq_requests_word_timestamps_and_attaches_words(tmp_path):
    """F23 §6.4: Groq gửi timestamp_granularities[]=word và gắn words vào từng Sentence."""
    from backend.ai.groq_service import call_groq_whisper_api, transcribe_with_groq

    audio = tmp_path / "clip.mp3"
    audio.write_bytes(b"fake-mp3-bytes")

    captured_body = bytearray()

    class FakeResp:
        def __enter__(self):
            return self

        def __exit__(self, *a):
            return False

        def read(self):
            return json.dumps(
                {
                    "duration": 3.5,
                    "segments": [
                        {"start": 0.0, "end": 1.6, "text": "Xin chào các bạn."},
                        {"start": 1.7, "end": 3.5, "text": "Bắt đầu bài học."},
                    ],
                    "words": [
                        {"word": "Xin", "start": 0.0, "end": 0.4},
                        {"word": "chào", "start": 0.4, "end": 0.8},
                        {"word": "các", "start": 0.8, "end": 1.2},
                        {"word": "bạn", "start": 1.2, "end": 1.6},
                        {"word": "Bắt", "start": 1.7, "end": 2.1},
                        {"word": "đầu", "start": 2.1, "end": 2.5},
                        {"word": "bài", "start": 2.5, "end": 3.0},
                        {"word": "học", "start": 3.0, "end": 3.5},
                    ],
                }
            ).encode("utf-8")

    def fake_urlopen(req, timeout=120):
        data = req.data.read()
        captured_body.extend(data)
        return FakeResp()

    with patch("backend.ai.groq_service.urllib.request.urlopen", side_effect=fake_urlopen):
        api_res = call_groq_whisper_api(str(audio), api_key="gsk_test123")

    body_text = captured_body.decode("utf-8", errors="ignore")
    assert 'name="timestamp_granularities[]"' in body_text
    assert "\r\nword\r\n" in body_text
    assert len(api_res["words"]) == 8

    with patch("backend.ai.groq_service.get_video_duration_seconds", return_value=3.5), patch(
        "backend.ai.groq_service.extract_audio_mp3", return_value=False
    ), patch("backend.ai.groq_service.call_groq_whisper_api", return_value=api_res):
        tr = transcribe_with_groq(str(audio), api_key="gsk_test123", save_to_transcripts=False)

    assert len(tr.sentences) == 2
    assert tr.sentences[0].words is not None and len(tr.sentences[0].words) == 4
    assert tr.sentences[1].words is not None and len(tr.sentences[1].words) == 4
    assert tr.approximate is not True


def test_post_process_preserves_approximate_flag_when_words_missing():
    """Bug #11: post_process_transcript phải giữ cờ approximate=True khi transcript không có words."""
    tr = TranscriptOutput(
        video="legacy.mp4",
        duration=4.0,
        approximate=True,
        sentences=[
            Sentence(id="S0001", start=0.0, end=2.0, text="xin chào các bạn", approximate=True),
            Sentence(id="S0002", start=2.2, end=4.0, text="bắt đầu bài học.", approximate=True),
        ],
    )
    processed = post_process_transcript(tr)
    assert processed.approximate is True
    assert all(s.approximate is True for s in processed.sentences)


def test_groq_chunk_overlap_drops_straddling_boundary_word(tmp_path):
    """Bug #12: từ nằm vắt ngang biên overlap (tâm từ <= chunk_prev_end) phải bị loại khỏi chunk sau."""
    from backend.ai.groq_service import transcribe_audio_in_chunks

    audio = tmp_path / "long.mp3"
    audio.write_bytes(b"fake")

    chunk_responses = [
        {
            "segments": [{"start": 0.0, "end": 10.0, "text": "Đoạn một kết thúc."}],
            "words": [
                {"word": "Đoạn", "start": 0.0, "end": 3.0},
                {"word": "một", "start": 3.0, "end": 6.0},
                {"word": "kết", "start": 6.0, "end": 8.0},
                {"word": "thúc.", "start": 8.0, "end": 10.0},
            ],
        },
        {
            # chunk_start = 10 - 2 = 8.0s; từ "thúc." ở [1.8, 2.1] -> abs [9.8, 10.1] có tâm 9.95 <= 10.0 phải bị bỏ!
            "segments": [{"start": 2.2, "end": 6.0, "text": "Đoạn hai tiếp theo."}],
            "words": [
                {"word": "thúc.", "start": 1.8, "end": 2.1},
                {"word": "Đoạn", "start": 2.2, "end": 3.2},
                {"word": "hai", "start": 3.2, "end": 4.2},
                {"word": "tiếp", "start": 4.2, "end": 5.0},
                {"word": "theo.", "start": 5.0, "end": 6.0},
            ],
        },
    ]

    def fake_run(cmd, **kwargs):
        Path(cmd[-1]).write_bytes(b"chunk")
        return SimpleNamespace(returncode=0)

    with patch("backend.ai.groq_service.subprocess.run", side_effect=fake_run), patch(
        "backend.ai.groq_service.call_groq_whisper_api", side_effect=chunk_responses
    ):
        res = transcribe_audio_in_chunks(
            audio_path=str(audio),
            api_key="gsk_test",
            total_duration=16.0,
            chunk_len_sec=10.0,
            overlap_sec=2.0,
        )

    words_text = [w["word"] for w in res["words"]]
    assert words_text.count("thúc.") == 1, f"Từ ở biên overlap bị lặp: {words_text}"
    assert "Đoạn" in words_text and "theo." in words_text


def test_refine_keeps_aligned_batches_when_only_one_sentence_missing_words():
    """Audit Pass #2 Bug #4: chỉ 1 câu thiếu words không được ghi đè căn chỉnh chính xác của các câu khác."""
    w1 = [
        Word(word="một", start=0.2, end=0.5),
        Word(word="hai", start=0.6, end=1.0),
        Word(word="ba", start=1.1, end=1.5),
    ]
    # Câu 1 có mốc từ chuẩn [0.2..1.5], sau đó im lặng dài rồi câu 2 ở [50.0..55.0] KHÔNG có words.
    transcript = TranscriptOutput(
        video="long_pause.mp4",
        duration=60.0,
        sentences=[
            Sentence(id="S0001", start=0.2, end=1.5, text="một hai ba", words=w1),
            Sentence(id="S0002", start=50.0, end=55.0, text="câu thứ hai ở rất xa không có mốc từ", words=None),
        ],
    )

    refiner = object.__new__(TranscriptRefiner)
    refiner.models_to_try = ["gemini-2.5-flash"]
    refiner._generate_with_fallback = lambda *args, **kwargs: SimpleNamespace(
        text=json.dumps(
            {
                "merged_sentences": [
                    {"start_id": "S0001", "end_id": "S0001", "text": "Một hai ba."},
                    {"start_id": "S0002", "end_id": "S0002", "text": "Câu thứ hai ở rất xa không có mốc từ."},
                ]
            },
            ensure_ascii=False,
        )
    )

    result = TranscriptRefiner.refine_transcript(refiner, transcript, max_workers=1)
    assert len(result.sentences) == 2
    # Câu 1 phải giữ nguyên mốc từ [0.2..1.5] và đủ 3 từ, KHÔNG bị kéo lệch bởi câu 2!
    assert result.sentences[0].start == 0.2
    assert result.sentences[0].end == 1.5
    assert result.sentences[0].words is not None and len(result.sentences[0].words) == 3
    # Câu 2 giữ mốc [50.0..55.0] và gắn approximate=True thay vì ăn nhầm từ của câu 1
    assert result.sentences[1].start == 50.0
    assert result.sentences[1].end == 55.0
    assert result.sentences[1].approximate is True


def test_post_processor_mixed_words_merge_and_normalize_word_order():
    """Audit Pass #2 Bug #5: không gộp lẫn đoạn có/không có words làm cụt thời gian, và chuẩn hóa words tăng dần >= 0."""
    from backend.ai.post_processor import merge_fragmented_segments, normalize_word_items

    normalized = normalize_word_items([
        {"word": "sau", "start": 2.0, "end": 2.5},
        {"word": "âm", "start": -0.3, "end": 0.4},
        {"word": "giữa", "start": 1.0, "end": 1.5},
    ])
    assert [w["word"] for w in normalized] == ["âm", "giữa", "sau"]
    assert normalized[0]["start"] == 0.0

    merged = merge_fragmented_segments([
        {"start": 0.0, "end": 2.0, "text": "đoạn một không có words"},
        {
            "start": 2.1,
            "end": 4.0,
            "text": "đoạn hai có words.",
            "words": [
                {"word": "đoạn", "start": 2.1, "end": 2.5},
                {"word": "hai", "start": 2.5, "end": 3.0},
                {"word": "có", "start": 3.0, "end": 3.5},
                {"word": "words.", "start": 3.5, "end": 4.0},
            ],
        },
    ])
    assert len(merged) == 2, f"Không được gộp lẫn đoạn thiếu words với đoạn có words: {merged}"
    assert merged[0]["start"] == 0.0 and merged[0]["end"] == 2.0
    assert merged[1]["start"] == 2.1 and merged[1]["end"] == 4.0
    assert len(merged[1]["words"]) == 4


