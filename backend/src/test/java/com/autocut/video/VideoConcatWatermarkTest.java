package com.autocut.video;

import com.autocut.watermark.WatermarkSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * F44 — logo phải được overlay SAU bước concat, không phải trên từng clip.
 *
 * <p>Overlay từng clip rồi ghép sẽ làm logo nhấp nháy ở mối nối và tốn N lượt
 * encode. Vì vậy nhãn concat là {@code [vc][ac]}, logo lấy từ input số
 * {@code n} (đứng sau n clip), và nhãn cuối vẫn là {@code [v]}.
 */
class VideoConcatWatermarkTest {

    @TempDir
    Path tempDir;

    private File touch(String name) throws Exception {
        Path p = tempDir.resolve(name);
        Files.write(p, new byte[]{0});
        return p.toFile();
    }

    private WatermarkSpec spec(String filter) throws Exception {
        return new WatermarkSpec(touch("logo.png").toPath(), filter);
    }

    /** Vị trí lần xuất hiện thứ {@code nth} (1-based) của {@code token} trong lệnh. */
    private static int nthIndexOf(List<String> cmd, String token, int nth) {
        int seen = 0;
        for (int i = 0; i < cmd.size(); i++) {
            if (token.equals(cmd.get(i)) && ++seen == nth) {
                return i;
            }
        }
        return -1;
    }

    /** Giá trị ngay sau lần xuất hiện thứ {@code nth} của {@code token}. */
    private static String valueAfter(List<String> cmd, String token, int nth) {
        int idx = nthIndexOf(cmd, token, nth);
        return idx >= 0 && idx + 1 < cmd.size() ? cmd.get(idx + 1) : null;
    }

    @Test
    @DisplayName("Co watermark: them -i logo sau cac clip, filter overlay dat SAU concat")
    void filterAppliesOverlayAfterConcat() throws Exception {
        VideoConcat concat = new VideoConcat(new VideoProps());
        List<File> clips = List.of(touch("a.mp4"), touch("b.mp4"));
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> cmd = concat.buildCommandFilter(clips, out,
                spec("[1:v]scale=-1:65:flags=lanczos[wm];[0:v][wm]overlay=16:16:format=auto"));

        String filter = cmd.get(cmd.indexOf("-filter_complex") + 1);
        assertTrue(filter.contains("concat=n=2:v=1:a=1[vc][ac]"),
                "concat phải xuất nhãn trung gian [vc][ac], không phải [v][a]: " + filter);
        assertTrue(filter.contains("[2:v]scale=-1:65"),
                "Logo là input thứ 2 (sau 2 clip) nên nhãn phải là [2:v]: " + filter);
        assertTrue(filter.contains("[vc][wm]overlay=16:16"),
                "Overlay phải nhận [vc] (kết quả concat) làm nền: " + filter);
        assertTrue(filter.endsWith("[v]"), "Nhãn cuối phải là [v] để -map [v]: " + filter);

        assertEquals("[v]", valueAfter(cmd, "-map", 1));
        assertEquals("[ac]", valueAfter(cmd, "-map", 2),
                "Audio lấy từ nhãn trung gian [ac]");
    }

    @Test
    @DisplayName("Co watermark: so input = so clip + 1 (logo)")
    void logoIsExtraInput() throws Exception {
        VideoConcat concat = new VideoConcat(new VideoProps());
        List<File> clips = List.of(touch("a.mp4"), touch("b.mp4"), touch("c.mp4"));
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> cmd = concat.buildCommandFilter(clips, out,
                spec("[1:v]scale=-1:65[wm];[0:v][wm]overlay=16:16:format=auto"));

        long inputs = cmd.stream().filter("-i"::equals).count();
        assertEquals(4, inputs, "3 clip + 1 logo = 4 lần -i: " + cmd);

        String filter = cmd.get(cmd.indexOf("-filter_complex") + 1);
        assertTrue(filter.contains("[3:v]"), "Logo của 3 clip là input số 3: " + filter);
    }

    @Test
    @DisplayName("Khong watermark: loc giu nguyen nhu cu, khong co input logo")
    void noWatermarkKeepsOriginalFilter() throws Exception {
        VideoConcat concat = new VideoConcat(new VideoProps());
        List<File> clips = List.of(touch("a.mp4"), touch("b.mp4"));
        File out = tempDir.resolve("out.mp4").toFile();

        List<String> cmd = concat.buildCommandFilter(clips, out, null);

        assertEquals(2, cmd.stream().filter("-i"::equals).count());
        String filter = cmd.get(cmd.indexOf("-filter_complex") + 1);
        assertTrue(filter.contains("concat=n=2:v=1:a=1[v][a]"), filter);
        assertFalse(filter.contains("[vc]"));
        assertEquals("[a]", valueAfter(cmd, "-map", 2));
    }

    @Test
    @DisplayName("Overload cu (khong watermark) cho ket qua y het truoc khi them F44")
    void legacyOverloadUnchanged() throws Exception {
        VideoConcat concat = new VideoConcat(new VideoProps());
        List<File> clips = List.of(touch("a.mp4"));
        File out = tempDir.resolve("out.mp4").toFile();

        assertEquals(concat.buildCommandFilter(clips, out),
                concat.buildCommandFilter(clips, out, null));
    }
}
