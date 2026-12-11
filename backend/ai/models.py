"""Data models for AutoCut AI according to Project Specification Section 5.
"""

from typing import Any, List, Optional
from pydantic import BaseModel, Field, field_validator


class Word(BaseModel):
    """Mốc thời gian chi tiết của từng từ."""
    word: str
    start: float
    end: float


class Sentence(BaseModel):
    """Một câu phát biểu (segment từ Whisper) kèm mã câu định danh chuẩn S0001."""
    id: str = Field(..., description="Mã câu định danh: S + 4 chữ số (hoặc 5 chữ số nếu > 9999 câu)")
    start: float = Field(..., description="Thời điểm bắt đầu câu (giây)")
    end: float = Field(..., description="Thời điểm kết thúc câu (giây)")
    text: str = Field(..., description="Nội dung văn bản của câu")
    words: Optional[List[Word]] = Field(default=None, description="Mốc thời gian từng từ (F23)")
    approximate: Optional[bool] = Field(
        default=None,
        description="True nếu không có mốc từng từ và thời gian câu được nội suy theo ký tự",
    )

    @field_validator("id")
    @classmethod
    def validate_sentence_id(cls, v: str) -> str:
        if not v.startswith("S") or not v[1:].isdigit():
            raise ValueError(f"Sentence ID phải có định dạng 'S' theo sau là các chữ số (ví dụ S0001), nhận được: {v}")
        return v


class TranscriptOutput(BaseModel):
    """Cấu trúc tệp transcript.json (Mục 5.1)."""
    video: str = Field(..., description="Tên tệp video gốc (ví dụ: Bai05_VongLap.mp4)")
    duration: float = Field(..., description="Tổng thời lượng video (giây)")
    sentences: List[Sentence] = Field(default_factory=list, description="Danh sách các câu đã được đánh số tăng dần")
    approximate: Optional[bool] = Field(
        default=None,
        description="True nếu transcript không có mốc từng từ (nội suy gần đúng)",
    )

    @staticmethod
    def _merge_exclude_words(exclude: Any) -> Any:
        words_excl: dict[str, Any] = {"sentences": {"__all__": {"words"}}}
        if exclude is None:
            return words_excl
        if isinstance(exclude, set):
            merged: dict[str, Any] = {k: True for k in exclude}
            if "sentences" not in merged:
                merged["sentences"] = {"__all__": {"words"}}
            return merged
        if isinstance(exclude, dict):
            merged = dict(exclude)
            sent_excl = merged.get("sentences")
            if sent_excl is None:
                merged["sentences"] = {"__all__": {"words"}}
            elif isinstance(sent_excl, dict):
                sent_copy = dict(sent_excl)
                all_excl = sent_copy.get("__all__")
                if all_excl is None:
                    sent_copy["__all__"] = {"words"}
                elif isinstance(all_excl, set):
                    sent_copy["__all__"] = all_excl | {"words"}
                elif isinstance(all_excl, dict):
                    all_copy = dict(all_excl)
                    all_copy["words"] = True
                    sent_copy["__all__"] = all_copy
                merged["sentences"] = sent_copy
            return merged
        return exclude

    def model_dump(self, *args: Any, include_words: bool = False, **kwargs: Any) -> dict[str, Any]:
        """Xuất dict; mặc định gọn (include_words=False), truyền include_words=True để giữ mốc từng từ (F23)."""
        if not include_words:
            kwargs["exclude"] = self._merge_exclude_words(kwargs.get("exclude"))
        return super().model_dump(*args, **kwargs)

    def model_dump_json(self, *args: Any, include_words: bool = False, **kwargs: Any) -> str:
        """Xuất JSON; mặc định gọn (include_words=False), truyền include_words=True để giữ mốc từng từ (F23)."""
        if not include_words:
            kwargs["exclude"] = self._merge_exclude_words(kwargs.get("exclude"))
        return super().model_dump_json(*args, **kwargs)


# --- Models cho đầu ra của LLM (Mục 5.3) và thẩm định kết quả (Mục B5) ---

class Topic(BaseModel):
    """Chủ đề con bên trong một Phần lớn."""
    title: str = Field(..., description="Tên chủ đề hiển thị (ví dụ: Vòng lặp for)")
    slug: str = Field(default="", description="Tên rút gọn không dấu dùng để đặt tên file (ví dụ: for)")
    start_id: str = Field(..., description="Mã câu bắt đầu (ví dụ: S0012)")
    end_id: str = Field(..., description="Mã câu kết thúc (ví dụ: S0142)")

    @field_validator("title")
    @classmethod
    def validate_title(cls, v: str) -> str:
        cleaned = str(v or "").strip()
        if not cleaned:
            raise ValueError("Tiêu đề chủ đề (title) không được để trống")
        return cleaned

    @field_validator("start_id", "end_id")
    @classmethod
    def validate_topic_sentence_ref(cls, v: str) -> str:
        cleaned = str(v or "").strip()
        if not cleaned or not any(ch.isdigit() for ch in cleaned):
            raise ValueError(f"Mã câu tham chiếu trong Topic không hợp lệ: {v!r}")
        return cleaned


class Section(BaseModel):
    """Phần lớn trong bài giảng (ví dụ: Lý thuyết, Thực hành ví dụ, Bài tập)."""
    label: str = Field(..., description="Tên nhãn phần lớn")
    topics: List[Topic] = Field(default_factory=list, description="Danh sách các chủ đề thuộc phần này")


class LLMOutput(BaseModel):
    """Cấu trúc JSON đầu ra của LLM phân đoạn 2 cấp (Mục 5.3)."""
    sections: List[Section] = Field(default_factory=list, description="Danh sách các phần lớn")
