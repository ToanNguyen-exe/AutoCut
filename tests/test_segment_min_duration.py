"""Chặn clip rác: phân đoạn AI không được ngắn hơn duration.min_duration.

Lỗi thật gặp trên video 2 giờ (Vibe-Coding-4): 9 phân đoạn, trong đó 3 phân đoạn liền
nhau đúng 1,0 giây vì mỗi phân đoạn chỉ chứa MỘT câu (start_id == end_id):

    S0709 -> S0709   5798.03 -> 5799.03
    S0710 -> S0710   5799.03 -> 5800.03
    S0711 -> S0711   5800.03 -> 5801.03

config.yaml có ``duration.min_duration: 30`` đúng cho việc này nhưng nhánh Python chưa
bao giờ đọc, nên 3 clip rác lọt ra giao diện.
"""

import json
from pathlib import Path

from backend.ai.cli import enforce_min_segment_duration


REAL_SEGMENTS = Path("segments") / "segments_bai-giang-lap-trinh-web-full-khoa-2-gio-vibe-coding-4-mp4.json"


def _seg(start, end, start_id, end_id, topic="chủ đề"):
    return {
        "id": f"seg-{start_id}",
        "section_no": 1,
        "section": "Phần 1",
        "topic_no": 1,
        "topic": topic,
        "slug": topic.replace(" ", "-"),
        "start_id": start_id,
        "end_id": end_id,
        "start": start,
        "end": end,
        "parts": [{"file": "clip.mp4", "start": start, "end": end}],
    }


def test_gop_ba_doan_1_giay_lien_nhau():
    # Dựng đúng cấu trúc dữ liệu thật: 3 đoạn 1 giây nằm ngay SAU một đoạn dài và
    # TRƯỚC một đoạn dài khác. Hàm gộp vào đoạn trước (giống CutPointService bên Java).
    data = {
        "video": "v.mp4",
        "segments": [
            _seg(0.0, 1087.96, "S0001", "S0103", "tổng quan"),
            _seg(1087.96, 1457.56, "S0104", "S0149", "khảo sát"),
            _seg(1457.56, 5118.25, "S0150", "S0633", "kiến trúc"),
            _seg(5118.25, 5798.03, "S0634", "S0708", "gỡ lỗi"),
            _seg(5798.03, 5799.03, "S0709", "S0709", "supabase"),
            _seg(5799.03, 5800.03, "S0710", "S0710", "apps script"),
            _seg(5800.03, 5801.03, "S0711", "S0711", "trigger"),
            _seg(5801.03, 6753.49, "S0712", "S0804", "giải đáp"),
            _seg(6753.49, 7191.4, "S0805", "S0846", "thảo luận"),
        ],
    }

    out = enforce_min_segment_duration(data, 30)
    segs = out["segments"]

    assert len(segs) == 6, f"9 vào, 3 đoạn 1 giây phải gộp nên còn 6; thực tế {len(segs)}"
    for s in segs:
        assert s["end"] - s["start"] >= 30, f"còn đoạn ngắn: {s}"

    # "Gỡ lỗi" nuốt cả 3 đoạn rác: 5118.25 -> 5801.03
    merged = segs[3]
    assert merged["start"] == 5118.25
    assert merged["end"] == 5801.03
    assert merged["end_id"] == "S0711"
    assert "gỡ lỗi" in merged["topic"]
    assert "trigger" in merged["topic"], "phải giữ tên chủ đề đã gộp"

    # Đoạn sau vẫn bắt đầu đúng chỗ đoạn trước kết thúc
    assert segs[4]["start"] == 5801.03


def test_khong_co_khe_ho_sau_khi_gop():
    data = {
        "segments": [
            _seg(0.0, 100.0, "S0001", "S0010"),
            _seg(100.0, 101.0, "S0011", "S0011"),
            _seg(101.0, 200.0, "S0012", "S0020"),
        ]
    }
    out = enforce_min_segment_duration(data, 30)
    segs = out["segments"]
    for i in range(1, len(segs)):
        assert segs[i]["start"] == segs[i - 1]["end"], "phải liền mạch, không khe hở"


def test_doan_dau_ngan_gop_vao_sau_chu_khong_mo_coi():
    data = {
        "segments": [
            _seg(0.0, 1.0, "S0001", "S0001", "mở đầu"),
            _seg(1.0, 300.0, "S0002", "S0030", "nội dung chính"),
        ]
    }
    out = enforce_min_segment_duration(data, 30)
    segs = out["segments"]
    assert len(segs) == 1
    assert segs[0]["start"] == 0.0
    assert segs[0]["end"] == 300.0
    assert "mở đầu" in segs[0]["topic"]


def test_khong_doi_gi_khi_moi_doan_da_du_dai():
    data = {"segments": [_seg(0.0, 100.0, "S0001", "S0010"), _seg(100.0, 200.0, "S0011", "S0020")]}
    out = enforce_min_segment_duration(data, 30)
    assert len(out["segments"]) == 2


def test_du_lieu_that_tu_file_da_gay_loi():
    """Chạy trên tệp segments thật — chỉ kiểm khi tệp còn đúng dạng đã gây lỗi.

    Tệp ``segments/`` là dữ liệu sống: mỗi lần chạy app lại trên video này, nó bị ghi
    đè bằng kết quả phân đoạn mới (có thể 28 đoạn, không còn đoạn rác). Vì vậy test này
    tự bỏ qua khi dữ liệu không còn mang hình dạng lỗi ban đầu — bằng chứng chính đã
    được cố định trong ``test_gop_ba_doan_1_giay_lien_nhau`` ở trên.
    """
    if not REAL_SEGMENTS.exists():
        return
    data = json.loads(REAL_SEGMENTS.read_text(encoding="utf-8"))
    before = data.get("segments") or []
    short_before = [s for s in before if (s["end"] - s["start"]) < 30]
    if not short_before:
        return  # dữ liệu đã được sinh lại sạch, không còn gì để chứng minh

    out = enforce_min_segment_duration(data, 30)
    after = out["segments"]
    short_after = [s for s in after if (s["end"] - s["start"]) < 30]

    assert short_after == [], f"sau khi gộp vẫn còn {len(short_after)} đoạn < 30 giây"
    assert len(after) == len(before) - len(short_before), (
        f"mỗi đoạn ngắn phải gộp vào đoạn khác: {len(before)} vào, "
        f"{len(short_before)} ngắn, còn lại {len(after)}"
    )
