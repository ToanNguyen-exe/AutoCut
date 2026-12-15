package com.autocut.subtitle;

import java.util.List;

/**
 * Kết quả sinh danh sách cue phụ đề kèm thống kê chất lượng (F23).
 */
public record CueBuildResult(
        List<SubtitleCue> cues,
        boolean approximate,
        int fastCueCount
) {
    public CueBuildResult {
        cues = cues != null ? List.copyOf(cues) : List.of();
    }
}
