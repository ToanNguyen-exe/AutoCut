package com.autocut.video;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * F44 — canh chốt "có watermark thì KHÔNG được stream-copy".
 *
 * <h2>Vì sao phải render thật mới canh được</h2>
 * Điều kiện quyết định nằm ở {@code VideoCutter.executeFfmpegCut}:
 * {@code if (allowFastCopy && !applyWatermark)}. Test kiểm
 * {@code buildCommandWithWatermark} chỉ nhìn lệnh dựng ra, không đi qua chốt đó —
 * nên xoá {@code && !applyWatermark} thì chúng vẫn xanh (đã kiểm chứng: 5/5 pass).
 *
 * <p>{@code watermarkCutMustNotStreamCopy} bắt được vì nó <b>đếm pixel</b>:
 * stream-copy giữ nguyên khung gốc (không logo), re-encode mới có logo. Khung nguồn
 * là màu trơn nên pixel trắng trong vùng góc chỉ có thể đến từ logo.
 */
class VideoWatermarkFastCopyGuardTest {

    @TempDir
    Path tempDir;

    private static boolean ffmpegReady() {
        try {
            for (String bin : new String[]{"ffmpeg", "ffprobe"}) {
                Process p = new ProcessBuilder(bin, "-version")
                        .redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                if (!p.waitFor(10, TimeUnit.SECONDS) || p.exitValue() != 0) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Video nguồn màu trơn: mọi pixel trắng trong output chắc chắn là logo. */
    private Path solidSource() throws Exception {
        Path src = tempDir.resolve("solid.mp4");
        ProcessBuilder pb = new ProcessBuilder(
                "ffmpeg", "-y",
                "-f", "lavfi", "-i", "color=c=0x223344:s=640x360:r=24:d=2",
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                src.toAbsolutePath().toString()
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes());
        assertTrue(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0,
                "Không tạo được video nguồn: " + out);
        return src;
    }

    /** Đếm pixel gần trắng tuyệt đối trong một vùng ảnh. */
    private static int nearWhite(BufferedImage img, int x0, int y0, int w, int h) {
        int count = 0;
        for (int y = y0; y < Math.min(y0 + h, img.getHeight()); y++) {
            for (int x = x0; x < Math.min(x0 + w, img.getWidth()); x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
                if (r >= 250 && g >= 250 && b >= 250) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    @DisplayName("Khong watermark: buildCommandFast van dung -c copy (hanh vi cu giu nguyen)")
    void fastCopyStillAvailableWithoutWatermark() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> fast = cutter.buildCommandFast("/videos/in.mp4", out, "0.000", "5.000");

        assertTrue(fast.contains("copy"), "Không có watermark thì stream-copy phải còn: " + fast);
    }

    @Test
    @DisplayName("Co watermark: khong sinh lenh stream-copy tren bat ky encoder nao")
    void watermarkNeverProducesCopyCommand() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        File out = tempDir.resolve("out.mp4").toFile();
        VideoWatermark.OverlaySpec spec = VideoWatermark.resolveSpec(1920, 1080);

        for (String encoder : List.of("libx264", "h264_nvenc")) {
            List<String> cmd = cutter.buildCommandWithWatermark(
                    "/videos/in.mp4", out, "0.000", "5.000", encoder, spec);

            assertFalse(cmd.contains("copy"),
                    "Có watermark thì KHÔNG được stream-copy (encoder=" + encoder + "): " + cmd);
            assertTrue(cmd.contains("-filter_complex"),
                    "Có watermark thì phải có filter_complex (encoder=" + encoder + "): " + cmd);
        }
    }

    @Test
    @DisplayName("Logo nam SAU video trong danh sach -i, va co format=auto")
    void logoIsSecondInputWithAlphaBlending() {
        VideoCutter cutter = new VideoCutter(new VideoProps(), null);
        VideoWatermark.OverlaySpec spec = VideoWatermark.resolveSpec(1920, 1080);
        List<String> cmd = cutter.buildCommandWithWatermark(
                "in.mp4", tempDir.resolve("o.mp4").toFile(), "0.000", "5.000", "libx264", spec);

        int videoIdx = cmd.indexOf("in.mp4");
        int logoIdx = cmd.indexOf(spec.watermarkFile().toAbsolutePath().toString());
        assertTrue(videoIdx >= 0 && logoIdx > videoIdx,
                "-i logo phải đứng sau -i video, nếu không -ss/-to cắt nhầm sang ảnh: " + cmd);

        String filter = cmd.get(cmd.indexOf("-filter_complex") + 1);
        assertTrue(filter.contains("format=auto"),
                "Thiếu format=auto thì vùng trong suốt của PNG thành đen: " + filter);
    }

    @Test
    @DisplayName("CHOT CHAN: cat voi watermark phai re-encode — stream-copy thi output khong co logo")
    void watermarkCutMustNotStreamCopy() throws Exception {
        Assumptions.assumeTrue(ffmpegReady(), "Bỏ qua: ffmpeg/ffprobe không có trên PATH");

        Path src = solidSource();
        File out = tempDir.resolve("out_wm.mp4").toFile();
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 30, 120, 0.0, 0.0);
        VideoCutter cutter = new VideoCutter(props);

        CutResult result = cutter.cutWithWatermark(src.toFile(), out, 0.0, 2.0, 2.0);
        assertTrue(result.success(), "Cắt có watermark phải thành công: " + result.errorMessage());

        Path frame = tempDir.resolve("frame.png");
        ProcessBuilder pb = new ProcessBuilder(
                "ffmpeg", "-y", "-i", out.getAbsolutePath(),
                "-vf", "select=eq(n\\,5)", "-frames:v", "1",
                frame.toAbsolutePath().toString()
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String log = new String(p.getInputStream().readAllBytes());
        assertTrue(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0,
                "Không trích được khung hình: " + log);

        BufferedImage img = ImageIO.read(frame.toFile());
        assertNotNull(img, "Không đọc được khung hình");

        int logoWhite = nearWhite(img, 2, 2, 180, 30);
        int ctrlWhite = nearWhite(img, img.getWidth() / 2, 2, 180, 30);

        assertTrue(logoWhite > 150,
                "Vùng logo phải có nét trắng của watermark (thấy " + logoWhite + "). "
                        + "Nếu ~0 nghĩa là clip bị stream-copy nên không có logo — "
                        + "chốt `allowFastCopy && !applyWatermark` đã bị mở.");
        assertTrue(logoWhite > ctrlWhite * 5,
                "Vùng logo (" + logoWhite + ") phải nổi hơn hẳn vùng đối chứng ("
                        + ctrlWhite + ")");
    }

    @Test
    @DisplayName("Doi chung: KHONG watermark thi van cat duoc (khong pha hanh vi cu)")
    void withoutWatermarkStillWorks() throws Exception {
        Assumptions.assumeTrue(ffmpegReady(), "Bỏ qua: ffmpeg/ffprobe không có trên PATH");

        Path src = solidSource();
        File out = tempDir.resolve("out_clean.mp4").toFile();
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 30, 120, 0.0, 0.0);
        VideoCutter cutter = new VideoCutter(props);

        CutResult result = cutter.cut(src.toFile(), out, 0.0, 2.0, 2.0);
        assertTrue(result.success(), "Cắt không watermark phải thành công: " + result.errorMessage());
        assertTrue(out.length() > 0);
    }
}
