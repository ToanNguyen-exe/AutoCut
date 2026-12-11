package com.autocut.video;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD tests for F44 brand watermark selection, scaling rules, FFmpeg filter
 * generation in {@link VideoCutter} and {@link VideoConcat}, and real FFmpeg smoke execution.
 */
class VideoWatermarkTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Landscape video selects badge PNG and computes 6% height / 1.5% padding")
    void resolveSpec_landscapeUsesBadgeAndExpectedDimensions() throws Exception {
        VideoWatermark.OverlaySpec fullHd = VideoWatermark.resolveSpec(1920, 1080);
        assertFalse(fullHd.portrait());
        assertEquals("autocut-badge-alpha.png", fullHd.watermarkFile().getFileName().toString());
        assertTrue(Files.isRegularFile(fullHd.watermarkFile()));
        assertTrue(Files.size(fullHd.watermarkFile()) > 1000L);
        assertEquals(65, fullHd.wmHeight());
        assertEquals(16, fullHd.padding());

        VideoWatermark.OverlaySpec hd = VideoWatermark.resolveSpec(1280, 720);
        assertFalse(hd.portrait());
        assertEquals(43, hd.wmHeight());
        assertEquals(11, hd.padding());

        VideoWatermark.OverlaySpec fallback = VideoWatermark.resolveSpec(0, 0);
        assertFalse(fallback.portrait());
        assertEquals(65, fallback.wmHeight());
        assertEquals(16, fallback.padding());
    }

    @Test
    @DisplayName("Portrait video selects compact square mark PNG and scales against height")
    void resolveSpec_portraitUsesMarkAndExpectedDimensions() throws Exception {
        VideoWatermark.OverlaySpec shorts = VideoWatermark.resolveSpec(1080, 1920);
        assertTrue(shorts.portrait());
        assertEquals("autocut-mark-alpha.png", shorts.watermarkFile().getFileName().toString());
        assertTrue(Files.isRegularFile(shorts.watermarkFile()));
        assertTrue(Files.size(shorts.watermarkFile()) > 500L);
        assertEquals(115, shorts.wmHeight());
        assertEquals(29, shorts.padding());
    }

    @Test
    @DisplayName("VideoCutter watermark commands use single-pass filter_complex, never -c copy")
    void videoCutterBuildCommandWithWatermark_excludesCopyAndIncludesOverlayFilter() {
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 10, 60);
        VideoCutter cutter = new VideoCutter(props);
        VideoWatermark.OverlaySpec spec = VideoWatermark.resolveSpec(1920, 1080);
        File outFile = tempDir.resolve("clip_wm.mp4").toFile();

        for (String encoder : List.of("libx264", "h264_nvenc")) {
            List<String> cmd = cutter.buildCommandWithWatermark(
                    "input.mp4", outFile, "0.000", "5.000", encoder, spec);
            assertFalse(cmd.contains("copy"), "Watermark encode must never stream-copy for " + encoder);

            int inputIdx = cmd.indexOf("input.mp4");
            int wmIdx = cmd.indexOf(spec.watermarkFile().toAbsolutePath().toString());
            assertTrue(inputIdx > 0 && wmIdx > inputIdx,
                    "Watermark image must be second -i input after video source: " + cmd);

            int filterIdx = cmd.indexOf("-filter_complex");
            assertTrue(filterIdx >= 0 && filterIdx + 1 < cmd.size(), "Missing -filter_complex: " + cmd);
            String filter = cmd.get(filterIdx + 1);
            assertTrue(filter.contains("[1:v]scale=-1:65:flags=lanczos[wm]"), filter);
            assertTrue(filter.contains("[0:v][wm]overlay=16:16:format=auto[vout]"), filter);

            assertTrue(cmd.contains("[vout]"), "Expected mapped [vout]: " + cmd);
            assertTrue(cmd.contains("0:a?"), "Expected optional audio map 0:a?: " + cmd);
            if ("h264_nvenc".equals(encoder)) {
                assertTrue(cmd.contains("yuv420p"), "NVENC must set yuv420p pixel format: " + cmd);
            }
        }
    }

    @Test
    @DisplayName("VideoConcat buildCommandFilter with watermark appends badge input and overlays [vcat]")
    void videoConcatBuildCommandFilter_withWatermarkAppendsBadgeInput() {
        VideoConcat concat = new VideoConcat(new VideoProps("ffprobe", "ffmpeg", 10, 60));
        File clip1 = tempDir.resolve("c1.mp4").toFile();
        File clip2 = tempDir.resolve("c2.mp4").toFile();
        File out = tempDir.resolve("merged.mp4").toFile();

        List<String> cmd = concat.buildCommandFilter(List.of(clip1, clip2), out, true);

        long inputCount = cmd.stream().filter("-i"::equals).count();
        assertEquals(3L, inputCount, "Expected 2 clip inputs + 1 watermark PNG input: " + cmd);
        assertTrue(cmd.stream().anyMatch(arg -> arg.endsWith("autocut-badge-alpha.png")), cmd.toString());

        int filterIdx = cmd.indexOf("-filter_complex");
        assertTrue(filterIdx >= 0 && filterIdx + 1 < cmd.size(), cmd.toString());
        String filter = cmd.get(filterIdx + 1);
        assertTrue(filter.contains("concat=n=2:v=1:a=1[vcat][a]"), filter);
        assertTrue(filter.contains("[2:v]scale=-1:65:flags=lanczos[wm];[vcat][wm]overlay=16:16:format=auto[v]"), filter);
        assertTrue(cmd.contains("[v]"));
        assertTrue(cmd.contains("[a]"));
    }

    @Test
    @DisplayName("Real FFmpeg smoke test cuts and concats MP4 cleanly with watermark overlay when ffmpeg is installed")
    void realFfmpegSmokeTest_cutAndConcatWithWatermark() throws Exception {
        boolean ffmpegAvailable = isBinaryAvailable("ffmpeg") && isBinaryAvailable("ffprobe");
        Assumptions.assumeTrue(ffmpegAvailable, "Skipping real FFmpeg smoke test: ffmpeg/ffprobe not on PATH");

        Path source = tempDir.resolve("source.mp4");
        ProcessBuilder pb = new ProcessBuilder(
                "ffmpeg", "-y",
                "-f", "lavfi", "-i", "testsrc=duration=2:size=640x360:rate=24",
                "-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=44100",
                "-t", "2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
                source.toAbsolutePath().toString()
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output = new String(p.getInputStream().readAllBytes());
        assertTrue(p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0,
                "Failed generating synthetic test MP4: " + output);

        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 15, 60, 0.0, 0.0);
        VideoWatermark.OverlaySpec probedLandscape = VideoWatermark.resolveForVideo(props, source.toAbsolutePath().toString());
        assertFalse(probedLandscape.portrait());
        assertEquals(22, probedLandscape.wmHeight());

        VideoCutter cutter = new VideoCutter(props);
        VideoConcat concat = new VideoConcat(props);

        File cut1 = tempDir.resolve("cut1_wm.mp4").toFile();
        File cut2 = tempDir.resolve("cut2_wm.mp4").toFile();
        CutResult res1 = cutter.cutWithWatermark(source.toFile(), cut1, 0.0, 1.0);
        CutResult res2 = cutter.cutExactWithWatermark(source.toFile(), cut2, 1.0, 2.0);
        assertTrue(res1.success(), "cutWithWatermark failed: " + res1.errorMessage());
        assertTrue(res2.success(), "cutWithWatermark #2 failed: " + res2.errorMessage());
        assertTrue(cut1.length() > 0L);

        File merged = tempDir.resolve("merged_wm.mp4").toFile();
        ConcatResult concatRes = concat.concat(List.of(cut1, cut2), merged, false, true);
        assertTrue(concatRes.success(), "concatWithWatermark failed: " + concatRes.errorMessage());
        assertTrue(merged.length() > 0L);

        Path portraitSrc = tempDir.resolve("portrait.mp4");
        Process pPortrait = new ProcessBuilder(
                "ffmpeg", "-y",
                "-f", "lavfi", "-i", "testsrc=duration=1:size=360x640:rate=24",
                "-c:v", "libx264", "-pix_fmt", "yuv420p",
                portraitSrc.toAbsolutePath().toString()
        ).redirectErrorStream(true).start();
        pPortrait.getInputStream().readAllBytes();
        assertTrue(pPortrait.waitFor(20, TimeUnit.SECONDS) && pPortrait.exitValue() == 0);
        VideoWatermark.OverlaySpec probedPortrait = VideoWatermark.resolveForVideo(props, portraitSrc.toAbsolutePath().toString());
        assertTrue(probedPortrait.portrait());
        assertEquals("autocut-mark-alpha.png", probedPortrait.watermarkFile().getFileName().toString());
        assertEquals(38, probedPortrait.wmHeight());
    }

    private static boolean isBinaryAvailable(String bin) {
        try {
            Process p = new ProcessBuilder(bin, "-version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
