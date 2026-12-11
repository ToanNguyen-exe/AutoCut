package com.autocut.video;

import com.autocut.watermark.WatermarkSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * F44 — lệnh FFmpeg có logo phải đúng thứ tự tham số.
 *
 * <p>Ba điều dễ sai và đều KHÔNG làm FFmpeg báo lỗi:
 * <ol>
 *   <li>Đặt {@code -i logo} trước {@code -i video} → {@code -ss/-to} cắt nhầm sang ảnh.</li>
 *   <li>Thiếu {@code -filter_complex} → logo không xuất hiện, clip ra sạch.</li>
 *   <li>Vẫn để {@code -c copy} đi trước → stream-copy thắng và bỏ qua filter.</li>
 * </ol>
 */
class VideoCutterWatermarkTest {

    @TempDir
    Path tempDir;

    private WatermarkSpec spec() {
        Path logo = tempDir.resolve("logo.png");
        return new WatermarkSpec(logo, "[1:v]scale=-1:96[wm];[0:v][wm]overlay=24:24:format=auto");
    }

    @Test
    @DisplayName("Co watermark: them -i logo, -filter_complex, va van re-encode libx264")
    void buildCommandWithWatermark() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> cmd = cutter.buildCommand("/videos/in.mp4", out, "0.000", "10.000", spec());

        assertTrue(cmd.contains("-filter_complex"), "Thiếu filter_complex thì logo không được vẽ");
        int logoIdx = cmd.indexOf(spec().logoFile().toAbsolutePath().toString());
        int videoIdx = cmd.indexOf("/videos/in.mp4");
        assertTrue(logoIdx > videoIdx,
                "-i logo phải đứng SAU -i video, nếu không -ss/-to sẽ cắt nhầm sang ảnh: " + cmd);
        assertTrue(cmd.contains("libx264"));
        assertFalse(cmd.contains("copy"), "Có watermark thì không được stream-copy");
    }

    @Test
    @DisplayName("Khong watermark: lenh giu nguyen nhu cu, khong co filter_complex")
    void buildCommandWithoutWatermarkUnchanged() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> cmd = cutter.buildCommand("/videos/in.mp4", out, "0.000", "10.000", null);

        assertFalse(cmd.contains("-filter_complex"));
        assertTrue(cmd.contains("libx264"));
        assertEquals(List.of("ffmpeg", "-y", "-ss", "0.000", "-to", "10.000", "-i", "/videos/in.mp4"),
                cmd.subList(0, 8));
    }

    @Test
    @DisplayName("Co watermark thi buildCommandWithEncoder KHONG duoc tra ve lenh -c copy / NVENC thieu filter")
    void encoderPathKeepsFilter() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> cmd = cutter.buildCommandWithEncoder("/videos/in.mp4", out, "0.000", "10.000",
                "h264_nvenc", spec());

        assertTrue(cmd.contains("-filter_complex"),
                "Nhánh NVENC cũng phải mang filter, nếu không logo mất trên máy có GPU");
        assertFalse(cmd.contains("h264_nvenc"),
                "Có watermark thì đi qua libx264 để chắc chắn overlay được: " + cmd);
    }

    @Test
    @DisplayName("buildCommand nhieu tham so: overload cu van chay y nguyen (tuong thich nguoc)")
    void legacyOverloadStillWorks() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> legacy = cutter.buildCommand("/videos/in.mp4", out, "1.000", "2.000");
        List<String> explicitNull = cutter.buildCommand("/videos/in.mp4", out, "1.000", "2.000", null);

        assertEquals(explicitNull, legacy);
    }
}
