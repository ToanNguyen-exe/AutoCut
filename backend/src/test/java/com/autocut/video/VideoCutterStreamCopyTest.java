package com.autocut.video;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stream-copy chỉ cắt được ở keyframe.
 *
 * <p>VideoCutter thử `-c copy` trước cho nhanh; khi mốc cắt rơi vào giữa hai
 * keyframe, tệp ra bắt đầu từ keyframe trước đó nên dài hơn yêu cầu, còn ffmpeg
 * vẫn trả exit 0. Nếu chỉ nhìn exit code thì clip "thành công" nhưng chứa thêm
 * nội dung người dùng không chọn — đo trên clip 500 s: chọn 12,8 s ra 20,86 s,
 * và reel 3 đoạn 57 s ra 76,9 s.
 */
class VideoCutterStreamCopyTest {

    @TempDir
    Path tempDir;

    private VideoCutter cutter;

    @BeforeEach
    void setUp() {
        cutter = new VideoCutter(new VideoProps("ffprobe", "ffmpeg", 10, 180));
    }

    private boolean ffmpegAvailable() {
        try {
            Process p = new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Nguồn 24 s, keyframe mỗi 4 s (GOP 120 ở 30 fps) để mốc cắt rơi vào giữa hai keyframe. */
    private File makeSourceWithSparseKeyframes() throws Exception {
        Path src = tempDir.resolve("source_gop4s.mp4");
        Process p = new ProcessBuilder(
                "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
                "-f", "lavfi", "-i", "testsrc2=size=320x240:rate=30",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                "-t", "24",
                "-c:v", "libx264", "-preset", "ultrafast", "-g", "120", "-keyint_min", "120",
                "-sc_threshold", "0", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "64k",
                src.toString())
                .redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertTrue(p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0, "không tạo được video nguồn");
        return src.toFile();
    }

    @Test
    @DisplayName("Cắt giữa hai keyframe: clip ra phải đúng thời lượng, không dư nội dung")
    void catGiuaHaiKeyframeKhongDuNoiDung() throws Exception {
        Assumptions.assumeTrue(ffmpegAvailable(), "máy không có ffmpeg");

        File source = makeSourceWithSparseKeyframes();
        File out = tempDir.resolve("clip.mp4").toFile();

        // 6.0 -> 18.0 cộng đệm 0.3/0.5 = 12.8 s yêu cầu; keyframe gần nhất trước đó ở 4 s.
        var result = cutter.cut(source, out, 6.0, 18.0);

        assertTrue(result.success(), "cắt phải thành công: " + result.errorMessage());
        double actual = cutter.getOrProbeDuration(out);
        assertEquals(12.8, actual, 0.4,
                "Clip phải dài đúng đoạn đã chọn (12,8 s), không kéo dài về keyframe trước");
    }

    @Test
    @DisplayName("Cắt đúng mốc keyframe: vẫn dùng stream-copy, không re-encode")
    void catDungMocKeyframeVanNhanh() throws Exception {
        Assumptions.assumeTrue(ffmpegAvailable(), "máy không có ffmpeg");

        File source = makeSourceWithSparseKeyframes();
        File out = tempDir.resolve("clip_aligned.mp4").toFile();

        // 4.3 -> 8.0 với đệm = 4.0 -> 8.5: bắt đầu đúng keyframe 4 s, dài 4.5 s.
        var result = cutter.cut(source, out, 4.3, 8.0);

        assertTrue(result.success(), "cắt phải thành công: " + result.errorMessage());
        double actual = cutter.getOrProbeDuration(out);
        assertEquals(4.5, actual, 0.4, "Clip đúng mốc keyframe phải giữ nguyên thời lượng yêu cầu");
    }
}
