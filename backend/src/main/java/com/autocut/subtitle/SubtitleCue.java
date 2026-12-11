package com.autocut.subtitle;

import java.util.List;

/**
 * Một cue phụ đề hoàn chỉnh (tối đa 2 dòng, mỗi dòng <= 42 ký tự) theo F23.
 */
public record SubtitleCue(
        int index,
        double start,
        double end,
        List<String> lines,
        boolean fast,
        boolean approximate
) {
    public SubtitleCue {
        lines = lines != null ? List.copyOf(lines) : List.of();
    }

    /** Nội dung ghép trên một dòng (cách nhau bởi dấu cách) để tính ký tự và tốc độ đọc. */
    public String plainText() {
        return String.join(" ", lines);
    }

    /** Nội dung hiển thị nhiều dòng cho SRT/VTT. */
    public String formattedText() {
        return String.join("\n", lines);
    }
}
