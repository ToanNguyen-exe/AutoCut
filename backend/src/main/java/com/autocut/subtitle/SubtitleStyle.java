package com.autocut.subtitle;

import java.util.Locale;

/**
 * Kiểu hiển thị khi ghi cứng phụ đề bằng FFmpeg libass (F23 FR-6).
 */
public enum SubtitleStyle {
    DEFAULT("default"),
    LARGE("large"),
    BOXED("boxed");

    private final String code;

    SubtitleStyle(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static SubtitleStyle parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (SubtitleStyle style : values()) {
            if (style.code.equals(normalized) || style.name().equalsIgnoreCase(normalized)) {
                return style;
            }
        }
        return DEFAULT;
    }

    /**
     * Trả về chuỗi {@code force_style} cho bộ lọc FFmpeg {@code subtitles=...}.
     */
    public String toAssForceStyle(String fontName) {
        String safeFont = (fontName != null && !fontName.isBlank())
                ? fontName.replace("'", "").replace(",", "").trim()
                : "Noto Sans";
        return switch (this) {
            case LARGE -> "FontName=" + safeFont
                    + ",FontSize=28,Bold=1,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,BorderStyle=1,Outline=2,Shadow=1,MarginV=28";
            case BOXED -> "FontName=" + safeFont
                    + ",FontSize=22,PrimaryColour=&H00FFFFFF,BackColour=&H60000000,OutlineColour=&H60000000,BorderStyle=3,Outline=6,Shadow=0,MarginV=26";
            case DEFAULT -> "FontName=" + safeFont
                    + ",FontSize=20,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,BorderStyle=1,Outline=2,Shadow=1,MarginV=24";
        };
    }
}
