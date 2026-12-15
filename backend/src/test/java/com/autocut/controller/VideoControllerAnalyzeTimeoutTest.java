package com.autocut.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phân tích video dài không được tự dừng.
 *
 * <p>Lỗi gốc: hai trần cứng 10 phút.
 * <ul>
 *   <li>{@code VideoController} gọi {@code process.waitFor(10, MINUTES)} → giết tiến
 *       trình Python khi video 2 giờ cần 8–14 phút.</li>
 *   <li>{@code AnalyzeProgressService} tạo {@code SseEmitter} 10 phút → trình duyệt
 *       thấy stream đứt và hiện "đã dừng" dù máy chủ vẫn chạy.</li>
 * </ul>
 *
 * <p>Test này khoá lại quy tắc tính trần thời gian theo độ dài video.
 */
class VideoControllerAnalyzeTimeoutTest {

    @Test
    @DisplayName("Video 2 giờ được ít nhất 60 phút, không còn kẹt ở 10 phút")
    void twoHourVideoGetsAtLeastOneHour() {
        long actual = VideoController.analyzeTimeoutMinutes(7191);
        assertEquals(60L, actual,
                "Video 7191 giây phải được 60 phút nhưng là " + actual);
        assertTrue(actual > 10L, "Phải nhiều hơn trần 10 phút cũ");
    }

    @Test
    @DisplayName("Video ngắn vẫn được tối thiểu 20 phút")
    void shortVideoGetsFloor() {
        assertEquals(20L, VideoController.analyzeTimeoutMinutes(60), "Video 1 phút");
        assertEquals(20L, VideoController.analyzeTimeoutMinutes(600), "Video 10 phút");
        assertEquals(20L, VideoController.analyzeTimeoutMinutes(2400), "Video 40 phút");
    }

    @Test
    @DisplayName("Video rất dài tăng trần theo độ dài, không có mức trần cố định")
    void veryLongVideoScales() {
        assertEquals(90L, VideoController.analyzeTimeoutMinutes(3 * 3600), "Video 3 giờ");
        assertEquals(120L, VideoController.analyzeTimeoutMinutes(4 * 3600), "Video 4 giờ");
    }

    @Test
    @DisplayName("Độ dài không hợp lệ (0, âm, NaN) rơi về mức tối thiểu chứ không treo")
    void invalidDurationFallsBackToFloor() {
        assertEquals(20L, VideoController.analyzeTimeoutMinutes(0));
        assertEquals(20L, VideoController.analyzeTimeoutMinutes(-100));
        assertEquals(20L, VideoController.analyzeTimeoutMinutes(Double.NaN));
    }
}
