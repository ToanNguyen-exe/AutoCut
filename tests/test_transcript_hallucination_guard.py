"""Chặn ảo giác bóc băng: prompt lập trình bị bơm vô điều kiện + đoạn no_speech cao."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from backend.ai.prompt_builder import build_initial_prompt
from backend.ai.groq_service import is_hallucinated_segment


def test_khong_co_de_cuong_thi_khong_bom_tu_dien_lap_trinh():
    assert build_initial_prompt(None) == ""
    assert build_initial_prompt("") == ""
    assert build_initial_prompt("   ") == ""


def test_co_de_cuong_van_sinh_prompt():
    prompt = build_initial_prompt("Lý thuyết: biến, hàm, vòng lặp for, dictionary")
    assert "Bài giảng lập trình:" in prompt
    assert "dictionary" in prompt


def test_loc_doan_ao_giac_no_speech_cao():
    assert is_hallucinated_segment({"no_speech_prob": 0.82, "compression_ratio": 0.8}) is True
    assert is_hallucinated_segment({"no_speech_prob": 0.19, "compression_ratio": 1.2}) is False
    assert is_hallucinated_segment({"no_speech_prob": 0.3, "compression_ratio": 2.6}) is True
    assert is_hallucinated_segment({"text": "thiếu chỉ số"}) is False
