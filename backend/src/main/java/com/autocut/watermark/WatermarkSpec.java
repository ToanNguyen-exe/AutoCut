package com.autocut.watermark;

import java.nio.file.Path;

/**
 * Thông số chèn logo bản quyền cho MỘT lệnh FFmpeg.
 *
 * <p>Tách thành record thay vì truyền hai tham số rời: nơi gọi chỉ cần truyền
 * {@code null} (không chèn) hoặc một spec — không thể quên một nửa cấu hình
 * kiểu "có logo nhưng không có filter".
 *
 * @param logoFile  đường dẫn thật tới file PNG trên đĩa (FFmpeg không đọc được
 *                  tài nguyên trong jar)
 * @param filter    chuỗi {@code filter_complex} đã tính sẵn theo chiều cao video
 */
public record WatermarkSpec(Path logoFile, String filter) {

    public WatermarkSpec {
        if (logoFile == null || filter == null || filter.isBlank()) {
            throw new IllegalArgumentException("WatermarkSpec cần đủ logoFile và filter");
        }
    }
}
