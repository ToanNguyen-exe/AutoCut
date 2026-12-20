package com.autocut.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kênh SSE theo dõi tiến trình phân tích phải sống đủ lâu cho video dài.
 *
 * <p>Lỗi gốc: {@code DEFAULT_SSE_TIMEOUT_MS} hard-code 10 phút. Video 2 giờ mất 8–14
 * phút phân tích, nên emitter tự đóng giữa chừng; trình duyệt thấy stream đứt và hiện
 * "phân tích đã dừng" trong khi máy chủ vẫn chạy tiếp.
 */
class AnalyzeProgressSseTimeoutTest {

    @Test
    @DisplayName("Mặc định phải đủ rộng cho video 2 giờ (>= 60 phút)")
    void defaultTimeoutIsWideEnoughForLongVideos() {
        long minutes = AnalyzeProgressService.DEFAULT_SSE_TIMEOUT_MS / 60_000L;
        assertTrue(minutes >= 60,
                "Trần SSE mặc định chỉ " + minutes + " phút — video 2 giờ cần 8–14 phút,"
                        + " trần phải rộng hơn nhiều");
    }

    @Test
    @DisplayName("Setter đổi được trần theo phút, có sàn 1 phút")
    void setTimeoutMinutesAppliesWithFloor() {
        AnalyzeProgressService service = new AnalyzeProgressService(10, 2, 0L);
        service.setSseTimeoutMinutes(90);
        assertEquals(90 * 60_000L, service.getSseTimeoutMs());

        service.setSseTimeoutMinutes(0);
        assertEquals(60_000L, service.getSseTimeoutMs(), "Phải có sàn 1 phút, không được 0");
    }
}
