package com.autocut.subtitle;

/**
 * Tham số chuẩn hóa cho thuật toán chia cue phụ đề (F23 FR-2).
 */
public record CueRules(
        int maxLines,
        int maxCharsPerLine,
        double minDurationSec,
        double maxDurationSec,
        double maxCharsPerSec,
        double pauseBreakSec,
        double minGapBeforeNextSec
) {
    public static final CueRules DEFAULT = new CueRules(
            2,
            42,
            1.0,
            7.0,
            20.0,
            0.8,
            0.05
    );

    public int maxTotalChars() {
        return maxLines * maxCharsPerLine;
    }
}
