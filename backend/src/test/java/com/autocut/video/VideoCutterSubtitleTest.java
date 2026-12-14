package com.autocut.video;

import com.autocut.auth.AccessService;
import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.Permission;
import com.autocut.controller.VideoController;
import com.autocut.dto.Models.CutRequestDTO;
import com.autocut.dto.Models.Segment;
import com.autocut.dto.Models.Sentence;
import com.autocut.dto.Models.TranscriptDTO;
import com.autocut.dto.Models.WordInfo;
import com.autocut.plan.PlanService;
import com.autocut.service.BatchVideoCutService;
import com.autocut.service.CacheService;
import com.autocut.service.ConfigService;
import com.autocut.service.SubtitleService;
import com.autocut.subtitle.SubtitleException;
import com.autocut.subtitle.SubtitleStyle;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Kiểm thử TDD cho F23 §6.3, §7 (AC-6) & §8:
 * - VideoCutter buildCommand với subtitles filter, escape đường dẫn Windows, fontsdir
 * - Từ chối 422 FFMPEG_NO_LIBASS khi thiếu libass
 * - Xuất phụ đề mềm .srt cạnh .mp4 và cảnh báo SUBTITLE_FAST_CUES
 */
class VideoCutterSubtitleTest {

    @TempDir
    Path tempDir;

    @Test
    void buildCommand_withSubtitle_addsSubtitlesFilter() {
        // Spec update (F44 + F23): hợp nhất subtitles= vào -filter_complex và không giữ -vf
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 10, 60);
        VideoCutter cutter = new VideoCutter(props);
        Path srt = Path.of("/tmp/subs/clip_01.srt");
        File out = tempDir.resolve("clip_01.mp4").toFile();

        List<String> cmd = cutter.buildCommand("/tmp/input.mp4", out, "10.000", "25.000", srt, SubtitleStyle.BOXED);

        assertFalse(cmd.contains("-vf"), "Không được dùng -vf vì xung đột với -filter_complex của watermark: " + cmd);
        int fcIdx = cmd.indexOf("-filter_complex");
        assertTrue(fcIdx >= 0 && fcIdx + 1 < cmd.size(), "Lệnh FFmpeg phải dùng -filter_complex khi ghi cứng phụ đề: " + cmd);
        String fcArg = cmd.get(fcIdx + 1);
        assertTrue(fcArg.startsWith("[0:v]subtitles="), "Bộ lọc phải nối [0:v]subtitles=...: " + fcArg);
        assertTrue(fcArg.endsWith("[vout]"), "Bộ lọc phải xuất ra [vout]: " + fcArg);
        assertTrue(fcArg.contains("clip_01.srt"), "Bộ lọc phải trỏ tới file .srt: " + fcArg);
        assertTrue(fcArg.contains("BorderStyle=3"), "Kiểu boxed phải dùng BorderStyle=3: " + fcArg);
        assertTrue(cmd.contains("[vout]"), "Phải ánh xạ [vout] qua -map: " + cmd);
        assertTrue(cmd.contains("0:a?"), "Phải ánh xạ 0:a? để giữ âm thanh tùy chọn: " + cmd);
        assertFalse(cmd.contains("copy"), "Ghi cứng phụ đề không được dùng stream copy (-c copy)");
    }

    @Test
    void buildCommand_windowsPath_escapesColon() {
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 10, 60);
        VideoCutter cutter = new VideoCutter(props);
        String escaped = VideoCutter.escapeFilterPath("C:\\Users\\admin\\AutoCut\\temp\\bai_01.srt");

        assertFalse(escaped.contains("\\Users"), "Dấu gạch ngược Windows phải chuyển thành '/' để FFmpeg hiểu: " + escaped);
        assertTrue(escaped.contains("C\\:/Users/admin/AutoCut/temp/bai_01.srt"),
                "Dấu ':' ổ đĩa Windows phải được escape thành '\\:': " + escaped);

        File out = tempDir.resolve("clip_win.mp4").toFile();
        List<String> cmd = cutter.buildCommand(
                "C:\\videos\\input.mp4",
                out,
                "0.000",
                "10.000",
                Path.of("C:\\Users\\admin\\AutoCut\\temp\\bai_01.srt"),
                SubtitleStyle.DEFAULT
        );
        assertFalse(cmd.contains("-vf"), "Không được dùng -vf: " + cmd);
        int fcIdx = cmd.indexOf("-filter_complex");
        assertTrue(fcIdx > 0);
        assertTrue(cmd.get(fcIdx + 1).contains("C\\:/"), "Lệnh FFmpeg trên Windows phải escape dấu ':' trong -filter_complex: " + cmd.get(fcIdx + 1));
    }

    @Test
    void buildCommand_withSubtitle_addsFontsdir() {
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 10, 60);
        props.setSubtitleFont("Be Vietnam Pro");
        props.setSubtitleFontsDir("C:\\AutoCut\\backend\\assets\\fonts");
        VideoCutter cutter = new VideoCutter(props);

        File out = tempDir.resolve("clip_font.mp4").toFile();
        List<String> cmd = cutter.buildCommand(
                "input.mp4",
                out,
                "0.000",
                "15.000",
                Path.of("C:\\AutoCut\\temp\\sub.srt"),
                SubtitleStyle.LARGE
        );

        assertFalse(cmd.contains("-vf"), "Không được dùng -vf: " + cmd);
        int fcIdx = cmd.indexOf("-filter_complex");
        assertTrue(fcIdx > 0);
        String fcArg = cmd.get(fcIdx + 1);
        assertTrue(fcArg.contains("fontsdir='C\\:/AutoCut/backend/assets/fonts'"),
                "Khi cấu hình thư mục font thì -filter_complex phải kèm fontsdir= đã escape: " + fcArg);
        assertTrue(fcArg.contains("FontName=Be Vietnam Pro"), "Phải chèn đúng tên font: " + fcArg);
        assertTrue(fcArg.contains("FontSize=28"), "Kiểu large phải tăng cỡ chữ: " + fcArg);
    }

    @Test
    void buildCommandWithWatermark_withSubtitle_combinesIntoSingleFilterComplexWithoutVf() {
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 10, 60);
        VideoCutter cutter = new VideoCutter(props);
        VideoWatermark.OverlaySpec wmSpec = VideoWatermark.resolveSpec(1920, 1080);
        Path srt = Path.of("C:\\AutoCut\\temp\\clip_01.srt");
        File out = tempDir.resolve("clip_wm_sub.mp4").toFile();

        for (String encoder : List.of("libx264", "h264_nvenc")) {
            List<String> cmd = cutter.buildCommandWithWatermark(
                    "input.mp4", out, "0.000", "10.000", encoder, wmSpec, srt, SubtitleStyle.BOXED);

            assertFalse(cmd.contains("-vf"), "Tổ hợp watermark + phụ đề tuyệt đối không được dùng -vf (" + encoder + "): " + cmd);
            assertFalse(cmd.contains("copy"), "Tổ hợp watermark + phụ đề không được dùng stream-copy (" + encoder + "): " + cmd);

            int inputIdx = cmd.indexOf("input.mp4");
            int wmIdx = cmd.indexOf(wmSpec.watermarkFile().toAbsolutePath().toString());
            assertTrue(inputIdx > 0 && wmIdx > inputIdx, "Ảnh watermark phải là nguồn -i thứ 2 sau video: " + cmd);

            int fcIdx = cmd.indexOf("-filter_complex");
            assertTrue(fcIdx >= 0 && fcIdx + 1 < cmd.size(), "Thiếu -filter_complex: " + cmd);
            assertEquals(fcIdx, cmd.lastIndexOf("-filter_complex"), "Chỉ được có duy nhất 1 cờ -filter_complex: " + cmd);

            String fcArg = cmd.get(fcIdx + 1);
            assertTrue(fcArg.contains("[1:v]scale=-1:65:flags=lanczos[wm]"), fcArg);
            assertTrue(fcArg.contains("[0:v]subtitles=filename='C\\:/AutoCut/temp/clip_01.srt'"), fcArg);
            assertTrue(fcArg.contains("BorderStyle=3"), fcArg);
            assertTrue(fcArg.contains("[vsub];[vsub][wm]overlay=16:16:format=auto[vout]"), fcArg);

            assertTrue(cmd.contains("[vout]"), "Phải ánh xạ [vout]: " + cmd);
            assertTrue(cmd.contains("0:a?"), "Phải ánh xạ 0:a?: " + cmd);
            if ("h264_nvenc".equals(encoder)) {
                assertTrue(cmd.contains("yuv420p"), "NVENC phải đặt pix_fmt yuv420p: " + cmd);
            }
        }
    }

    @Test
    void cutWithWatermark_withSubtitle_withoutLibass_failsFastWithFfmpegNoLibass() throws Exception {
        File source = Files.writeString(tempDir.resolve("src.mp4"), "fake-mp4", StandardCharsets.UTF_8).toFile();
        Path srt = Files.writeString(tempDir.resolve("sub.srt"), "1\n00:00:00,000 --> 00:00:02,000\nXin chào.\n\n", StandardCharsets.UTF_8);
        File out = tempDir.resolve("out.mp4").toFile();

        VideoCutter cutter = new VideoCutter(new VideoProps("ffprobe", "ffmpeg", 10, 60));
        cutter.setSubtitlesFilterOverride(false);

        CutResult res = cutter.cutWithWatermark(source, out, 0.0, 2.0, 10.0, srt, SubtitleStyle.DEFAULT);
        assertFalse(res.success());
        assertEquals(ErrorCode.FFMPEG_NO_LIBASS, res.errorCode());
    }

    @Test
    void renderAndBatchCut_watermarkPlusBurnSubtitles_routesToCutWithWatermarkSubtitleOverload() throws Exception {
        // 1. VideoController.renderSegments (FREE user -> watermark=true + burnSubtitles=true)
        ConfigService mockCfg = mock(ConfigService.class);
        when(mockCfg.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.getOrProbeDuration(anyString())).thenReturn(15.0);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new double[]{0.0, 5.0});
        when(mockCutter.cutWithWatermark(anyString(), anyString(), anyDouble(), anyDouble(), anyDouble(), any(Path.class), any(SubtitleStyle.class)))
                .thenAnswer(inv -> {
                    Path out = Path.of((String) inv.getArgument(1));
                    Files.createDirectories(out.getParent());
                    Files.writeString(out, "wm-sub-mp4", StandardCharsets.UTF_8);
                    return CutResult.success(inv.getArgument(0), out.toString(), 0.0, 5.0, 25L, 10L);
                });
        when(mockCutter.cut(anyString(), anyString(), anyDouble(), anyDouble(), anyDouble(), any(Path.class), any(SubtitleStyle.class)))
                .thenAnswer(inv -> {
                    Path out = Path.of((String) inv.getArgument(1));
                    Files.createDirectories(out.getParent());
                    Files.writeString(out, "clean-sub-mp4", StandardCharsets.UTF_8);
                    return CutResult.success(inv.getArgument(0), out.toString(), 0.0, 5.0, 25L, 13L);
                });

        AuthPrincipal freeUser = new AuthPrincipal(701L, "free@test.local", "USER", false, "FREE");
        AuthPrincipal proUser = new AuthPrincipal(702L, "pro@test.local", "USER", false, "PRO");
        PlanService mockPlan = mock(PlanService.class);
        when(mockPlan.requiresWatermark(freeUser)).thenReturn(true);
        when(mockPlan.requiresWatermark(proUser)).thenReturn(false);

        VideoController controller = new VideoController(
                mock(CacheService.class), mockCfg, null, null, mockCutter
        );
        controller.setPlanService(mockPlan);

        Map<String, Object> renderPayload = Map.of(
                "lesson", "WmAndSubLesson",
                "video", "https://cdn.example.com/demo.mp4",
                "burnSubtitles", true,
                "subtitleStyle", "boxed",
                "transcript", Map.of(
                        "video", "demo.mp4",
                        "duration", 15.0,
                        "sentences", List.of(Map.of("id", "S0001", "start", 0.5, "end", 3.5, "text", "Xin chào thế giới."))
                ),
                "segments", List.of(Map.of("slug", "seg_01", "start", 0.0, "end", 5.0))
        );

        var freeResp = controller.renderSegments(freeUser, renderPayload, false);
        assertEquals(HttpStatus.OK, freeResp.getStatusCode());
        verify(mockCutter, times(1)).cutWithWatermark(
                eq("https://cdn.example.com/demo.mp4"), anyString(), eq(0.0), eq(5.0), eq(0.0),
                any(Path.class), eq(SubtitleStyle.BOXED));
        verify(mockCutter, never()).cut(
                anyString(), anyString(), anyDouble(), anyDouble(), anyDouble(), any(Path.class), any(SubtitleStyle.class));

        var proResp = controller.renderSegments(proUser, renderPayload, false);
        assertEquals(HttpStatus.OK, proResp.getStatusCode());
        verify(mockCutter, times(1)).cut(
                eq("https://cdn.example.com/demo.mp4"), anyString(), eq(0.0), eq(5.0), eq(0.0),
                any(Path.class), eq(SubtitleStyle.BOXED));

        // 2. BatchVideoCutService.cutAllClips (watermark=true + burnSubtitles=true)
        Path source = Files.writeString(tempDir.resolve("batch_wm_sub.mp4"), "fake-video", StandardCharsets.UTF_8);
        VideoCutter batchMockCutter = mock(VideoCutter.class);
        when(batchMockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(batchMockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new double[]{0.0, 5.0});
        when(batchMockCutter.cutWithWatermark(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble(), any(Path.class), any(SubtitleStyle.class)))
                .thenAnswer(inv -> {
                    File outMp4 = inv.getArgument(1);
                    Files.createDirectories(outMp4.getParentFile().toPath());
                    Files.writeString(outMp4.toPath(), "wm-sub-batch", StandardCharsets.UTF_8);
                    return CutResult.success(source.toString(), outMp4.getAbsolutePath(), 0.0, 5.0, 20L, 12L);
                });

        SubtitleService mockSub = mock(SubtitleService.class);
        SubtitleService realSub = new SubtitleService(null, null, null, null, null, new VideoProps(), new ObjectMapper());
        TranscriptDTO tr = new TranscriptDTO("batch_wm_sub.mp4", 15.0, List.of(
                new Sentence("S0001", 0.5, 3.5, "Phụ đề kèm watermark.")
        ));
        when(mockSub.loadTranscriptForVideoId(91L)).thenReturn(tr);
        when(mockSub.buildVideoCues(anyList())).thenAnswer(inv -> realSub.buildVideoCues(inv.getArgument(0)));
        when(mockSub.clipVideoCues(any(), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> realSub.clipVideoCues(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)));

        BatchVideoCutService batchService = new BatchVideoCutService(batchMockCutter, null, null, new ObjectMapper());
        batchService.setSubtitleService(mockSub);

        String uniqueLesson = "f44_f23_combo_" + System.nanoTime();
        Segment seg = new Segment("seg1", 1, "Lý thuyết", 1, "Chủ đề 1", "chu-de-1", "S0001", "S0001", 0.5, 5.0, List.of());
        CutRequestDTO req = new CutRequestDTO(
                "u_f44_f23_test", uniqueLesson, source.toString(), 15.0, List.of(seg),
                91L, true, "boxed", true
        );
        BatchVideoCutService.CutOutcome outcome = batchService.cutAllClips(req, source.toFile(), 91L, () -> false, null, true);
        try {
            assertFalse(outcome.cancelled());
            assertEquals(1, outcome.clips().size());
            Path mp4Path = Path.of(outcome.clips().get(0).localPath());
            Path srtPath = mp4Path.resolveSibling(mp4Path.getFileName().toString().replace(".mp4", ".srt"));
            verify(batchMockCutter, times(1)).cutWithWatermark(
                    eq(source.toFile()), eq(mp4Path.toFile()), eq(0.5), eq(5.0), eq(15.0),
                    eq(srtPath), eq(SubtitleStyle.BOXED));
            verify(batchMockCutter, never()).cut(
                    any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble(), any(), any());
        } finally {
            Path mp4Path = outcome.clips().isEmpty() ? null : Path.of(outcome.clips().get(0).localPath());
            if (mp4Path != null) {
                Path lessonDir = mp4Path.getParent().getParent();
                Path userDir = lessonDir != null ? lessonDir.getParent() : null;
                deleteRecursively(lessonDir);
                if (userDir != null && Files.isDirectory(userDir)) {
                    try (var s = Files.list(userDir)) {
                        if (s.findAny().isEmpty()) {
                            Files.deleteIfExists(userDir);
                        }
                    }
                }
            }
        }
    }

    @Test
    void realFfmpegSmokeTest_cutWithWatermarkAndBurnedVietnameseSubtitles() throws Exception {
        VideoProps props = new VideoProps("ffprobe", "ffmpeg", 15, 60, 0.0, 0.0);
        VideoCutter cutter = new VideoCutter(props);
        boolean ready = isBinaryAvailable("ffmpeg")
                && cutter.isSubtitlesFilterAvailable();
        Assumptions.assumeTrue(ready, "Bỏ qua smoke test FFmpeg thật: thiếu ffmpeg hoặc libass");

        Path source = tempDir.resolve("source_combo.mp4");
        Process p = new ProcessBuilder(
                "ffmpeg", "-y",
                "-f", "lavfi", "-i", "testsrc=duration=2:size=640x360:rate=24",
                "-f", "lavfi", "-i", "anullsrc=channel_layout=stereo:sample_rate=44100",
                "-t", "2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
                source.toAbsolutePath().toString()
        ).redirectErrorStream(true).start();
        String genOut = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0,
                "Không tạo được video mẫu để smoke test: " + genOut);

        Path srt = tempDir.resolve("vietnamese_sub.srt");
        Files.writeString(
                srt,
                "1\n00:00:00,100 --> 00:00:01,800\nXin chào, đây là phụ đề tiếng Việt!\n\n",
                StandardCharsets.UTF_8
        );

        // 1. Tổ hợp watermark + phụ đề ghi cứng cùng lúc trong 1 -filter_complex
        File outWmSub = tempDir.resolve("out_wm_sub.mp4").toFile();
        CutResult wmSubRes = cutter.cutWithWatermark(source.toFile(), outWmSub, 0.0, 2.0, 2.0, srt, SubtitleStyle.BOXED);
        assertTrue(wmSubRes.success(), "cutWithWatermark + subtitle thất bại: " + wmSubRes.errorMessage());
        assertTrue(outWmSub.isFile() && outWmSub.length() > 1000L, "File đầu ra watermark+subtitle rỗng");
        if (isBinaryAvailable("ffprobe")) {
            assertTrue(cutter.probeDuration(outWmSub) > 1.0, "Video đầu ra watermark+subtitle có thời lượng bất thường");
        }

        // 2. Chỉ phụ đề ghi cứng (PRO) vẫn chạy qua -filter_complex (không dùng -vf)
        File outSubOnly = tempDir.resolve("out_sub_only.mp4").toFile();
        CutResult subOnlyRes = cutter.cut(source.toFile(), outSubOnly, 0.0, 2.0, 2.0, srt, SubtitleStyle.DEFAULT);
        assertTrue(subOnlyRes.success(), "cut + subtitle (không watermark) thất bại: " + subOnlyRes.errorMessage());
        assertTrue(outSubOnly.isFile() && outSubOnly.length() > 1000L, "File đầu ra subtitle-only rỗng");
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

    @Test
    void burnSubtitles_withoutLibass_returns422FfmpegNoLibass() {
        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(false);

        VideoController controller = new VideoController(
                mock(CacheService.class),
                mock(ConfigService.class),
                null,
                null,
                mockCutter
        );

        AuthPrincipal owner = new AuthPrincipal(10L, "owner", "USER", false, "FREE");

        // Audit Pass #3 #4: chưa đăng nhập gọi /render với burnSubtitles=true phải nhận 401 AUTH_REQUIRED trước 422
        AuthException unauthEx = assertThrows(AuthException.class,
                () -> controller.renderSegments(
                        null,
                        Map.of("lesson", "bai01", "video", "demo.mp4", "burnSubtitles", true, "segments", List.of()),
                        false
                ));
        assertEquals(HttpStatus.UNAUTHORIZED, unauthEx.getStatus());

        // AC-6 trên POST /api/video/cut (người dùng đã xác thực)
        CutRequestDTO cutReq = new CutRequestDTO(
                "owner",
                "bai01",
                "demo.mp4",
                30.0,
                List.of(new Segment("seg1", 1, "Lý thuyết", 1, "Giới thiệu", "gioi-thieu",
                        "S0001", "S0002", 0.0, 10.0, List.of())),
                1L,
                true,
                "boxed",
                true
        );
        SubtitleException cutEx = assertThrows(SubtitleException.class,
                () -> controller.startBatchCut(owner, cutReq));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, cutEx.getStatus());
        assertEquals("FFMPEG_NO_LIBASS", cutEx.getCode());

        // AC-6 trên POST /api/video/render (người dùng đã xác thực)
        SubtitleException renderEx = assertThrows(SubtitleException.class,
                () -> controller.renderSegments(
                        owner,
                        Map.of("lesson", "bai01", "video", "demo.mp4", "burnSubtitles", true, "segments", List.of()),
                        false
                ));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, renderEx.getStatus());
        assertEquals("FFMPEG_NO_LIBASS", renderEx.getCode());
    }

    @Test
    void cutAllClips_writesSoftSrtBesideMp4_andReportsFastCueWarning() throws Exception {
        Path source = tempDir.resolve("lecture.mp4");
        Files.writeString(source, "fake-video", StandardCharsets.UTF_8);

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> new double[]{
                        Math.max(0.0, ((Double) inv.getArgument(0)) - 0.3),
                        ((Double) inv.getArgument(1)) + 0.5
                });
        when(mockCutter.cut(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble(), any(), any()))
                .thenAnswer(inv -> {
                    File outMp4 = inv.getArgument(1);
                    Files.createDirectories(outMp4.getParentFile().toPath());
                    Files.writeString(outMp4.toPath(), "fake-mp4-data", StandardCharsets.UTF_8);
                    return CutResult.success(source.toString(), outMp4.getAbsolutePath(), 0.0, 10.5, 42L, 13L);
                });

        SubtitleService mockSubService = mock(SubtitleService.class);
        // Câu nói cực nhanh -> tạo cảnh báo SUBTITLE_FAST_CUES
        String fastSentence = "Một hai ba bốn năm sáu bảy tám chín mười mười một mười hai mười ba mười bốn.";
        List<WordInfo> fastWords = List.of(
                new WordInfo("Một", 1.0, 1.1),
                new WordInfo("hai", 1.1, 1.2),
                new WordInfo("ba", 1.2, 1.3),
                new WordInfo("bốn", 1.3, 1.4),
                new WordInfo("năm", 1.4, 1.5),
                new WordInfo("sáu", 1.5, 1.6),
                new WordInfo("bảy", 1.6, 1.7),
                new WordInfo("tám", 1.7, 1.8),
                new WordInfo("chín", 1.8, 1.9),
                new WordInfo("mười", 1.9, 2.0),
                new WordInfo("mười", 2.0, 2.05),
                new WordInfo("một", 2.05, 2.1),
                new WordInfo("mười", 2.1, 2.15),
                new WordInfo("hai", 2.15, 2.2)
        );
        TranscriptDTO transcript = new TranscriptDTO("lecture.mp4", 30.0, List.of(
                new Sentence("S0001", 1.0, 2.2, fastSentence, fastWords),
                new Sentence("S0002", 2.25, 3.5, "Tiếp nối ngay lập tức.", List.of(
                        new WordInfo("Tiếp", 2.25, 2.5),
                        new WordInfo("nối", 2.5, 2.8),
                        new WordInfo("ngay", 2.8, 3.1),
                        new WordInfo("lập", 3.1, 3.3),
                        new WordInfo("tức.", 3.3, 3.5)
                )),
                new Sentence("S0003", 6.0, 8.5, "Đây là ví dụ thứ hai rất dễ hiểu.", List.of(
                        new WordInfo("Đây", 6.0, 6.3),
                        new WordInfo("là", 6.3, 6.5),
                        new WordInfo("ví", 6.5, 6.8),
                        new WordInfo("dụ", 6.8, 7.1),
                        new WordInfo("thứ", 7.1, 7.4),
                        new WordInfo("hai", 7.4, 7.7),
                        new WordInfo("rất", 7.7, 8.0),
                        new WordInfo("dễ", 8.0, 8.2),
                        new WordInfo("hiểu.", 8.2, 8.5)
                ))
        ));
        SubtitleService realSubHelper = new SubtitleService(null, null, null, null, null, new VideoProps(), new ObjectMapper());
        when(mockSubService.loadTranscriptForVideoId(77L)).thenReturn(transcript);
        when(mockSubService.buildVideoCues(anyList()))
                .thenAnswer(inv -> realSubHelper.buildVideoCues(inv.getArgument(0)));
        when(mockSubService.clipVideoCues(any(), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> realSubHelper.clipVideoCues(
                        inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)
                ));

        BatchVideoCutService service = new BatchVideoCutService(mockCutter, null, null, new ObjectMapper());
        service.setSubtitleService(mockSubService);

        String uniqueLesson = "f23_soft_srt_test_" + System.nanoTime();
        Segment seg1 = new Segment("seg1", 1, "Lý thuyết", 1, "Vòng lặp", "vong-lap",
                "S0001", "S0002", 0.5, 5.0, List.of());
        Segment seg2 = new Segment("seg2", 1, "Lý thuyết", 2, "Ví dụ", "vi-du",
                "S0002", "S0002", 5.0, 10.0, List.of());
        CutRequestDTO req = new CutRequestDTO(
                "u_f23_test", uniqueLesson, source.toString(), 30.0, List.of(seg1, seg2),
                77L, true, "boxed", true
        );

        BatchVideoCutService.CutOutcome outcome = service.cutAllClips(req, source.toFile(), 77L, () -> false, null);
        try {
            assertFalse(outcome.cancelled());
            assertEquals(2, outcome.clips().size());

            // Bug #6: phải buildVideoCues đúng 1 lần cho cả video dù cắt nhiều phân đoạn
            verify(mockSubService, times(1)).buildVideoCues(anyList());
            verify(mockSubService, times(2)).clipVideoCues(any(), anyDouble(), anyDouble(), anyDouble());

            Path mp4Path = Path.of(outcome.clips().get(0).localPath());
            Path srtPath = mp4Path.resolveSibling(mp4Path.getFileName().toString().replace(".mp4", ".srt"));
            assertTrue(Files.isRegularFile(srtPath), "FR-8: phải ghi tệp .srt cạnh .mp4 tại " + srtPath);
            String srtContent = Files.readString(srtPath, StandardCharsets.UTF_8);
            assertTrue(srtContent.contains("-->"), "Tệp .srt phải chứa mốc phụ đề hợp lệ");

            // Cảnh báo SUBTITLE_FAST_CUES khi có cue > 20 cps
            assertFalse(outcome.warnings().isEmpty(), "Phải trả cảnh báo SUBTITLE_FAST_CUES");
            assertEquals("SUBTITLE_FAST_CUES", outcome.warnings().get(0).get("code"));

            // Đảm bảo VideoCutter được gọi với subtitleFile != null và style BOXED
            verify(mockCutter).cut(
                    eq(source.toFile()), eq(mp4Path.toFile()), eq(0.5), eq(5.0), eq(30.0),
                    eq(srtPath), eq(SubtitleStyle.BOXED)
            );
        } finally {
            // Dọn thư mục tạm trong output/users/u_f23_test
            Path mp4Path = outcome.clips().isEmpty() ? null : Path.of(outcome.clips().get(0).localPath());
            if (mp4Path != null) {
                Path lessonDir = mp4Path.getParent().getParent();
                Path userDir = lessonDir != null ? lessonDir.getParent() : null;
                deleteRecursively(lessonDir);
                if (userDir != null && Files.isDirectory(userDir)) {
                    try (var s = Files.list(userDir)) {
                        if (s.findAny().isEmpty()) {
                            Files.deleteIfExists(userDir);
                        }
                    }
                }
            }
        }
    }

    @Test
    void renderAndCut_unauthorizedVideoId_blockedWith404BeforeReadingTranscript() {
        // Bug #1: F02 IDOR — gửi videoId của người khác trong /render hoặc /cut phải bị chặn 404 ngay
        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        AccessService mockAccess = mock(AccessService.class);
        SubtitleService mockSub = mock(SubtitleService.class);
        AuthPrincipal attacker = new AuthPrincipal(99L, "attacker", "USER", false, "FREE");

        doThrow(new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video."))
                .when(mockAccess).require(attacker, 777L, Permission.EDIT);

        VideoController controller = new VideoController(
                mock(CacheService.class), mock(ConfigService.class), null, null, mockCutter
        );
        controller.setAccessService(mockAccess);
        controller.setSubtitleService(mockSub);

        AuthException renderEx = assertThrows(AuthException.class, () -> controller.renderSegments(
                attacker,
                Map.of(
                        "videoId", 777L,
                        "lesson", "bai01",
                        "video", "https://example.com/a.mp4",
                        "exportSoftSubtitles", true,
                        "segments", List.of()
                ),
                false
        ));
        assertEquals(HttpStatus.NOT_FOUND, renderEx.getStatus());

        CutRequestDTO cutReq = new CutRequestDTO(
                "attacker", "bai01", "demo.mp4", 30.0,
                List.of(new Segment("s1", 1, "Lý thuyết", 1, "T1", "t1", "S0001", "S0002", 0.0, 5.0, List.of())),
                777L, false, "default", true
        );
        AuthException cutEx = assertThrows(AuthException.class, () -> controller.startBatchCut(attacker, cutReq));
        assertEquals(HttpStatus.NOT_FOUND, cutEx.getStatus());

        verify(mockSub, never()).loadTranscriptForVideoId(777L);
    }

    @Test
    void downloadClip_srtFile_servesSubripContentTypeInsteadOfVideoMp4() throws Exception {
        // Bug #3: tải tệp .srt qua /download-clip phải trả đúng Content-Type application/x-subrip thay vì video/mp4
        ConfigService mockConfig = mock(ConfigService.class);
        when(mockConfig.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());

        VideoController controller = new VideoController(
                mock(CacheService.class), mockConfig, null, null
        );
        AuthPrincipal owner = new AuthPrincipal(8801L, "owner_srt", "USER", false, "FREE");
        Path srtFile = tempDir.resolve("users").resolve("8801").resolve("f23_mime_test").resolve("01_clip.srt");
        Files.createDirectories(srtFile.getParent());
        Files.writeString(srtFile, "1\n00:00:00,000 --> 00:00:02,000\nXin chào.\n\n", StandardCharsets.UTF_8);

        MockHttpServletResponse resp = new MockHttpServletResponse();
        var result = controller.downloadClip(owner, "f23_mime_test/01_clip.srt", false, null, resp);
        assertNull(result, "Khi phục vụ tệp thành công, serveMediaFile ghi trực tiếp ra HttpServletResponse");
        assertEquals(200, resp.getStatus());
        assertNotNull(resp.getContentType());
        assertTrue(resp.getContentType().contains("subrip"),
                "Tải .srt phải trả Content-Type subrip, nhận được: " + resp.getContentType());
        assertTrue(resp.getContentAsString(StandardCharsets.UTF_8).contains("Xin chào."));
    }

    @Test
    void replaceExtensionWithSrt_extensionlessFileName_appendsSrtWithoutOverwriting() {
        // Bug #5: tên tệp không có đuôi vẫn phải sinh tên .srt khác với tên tệp video gốc
        assertEquals("clip_01.srt", SubtitleService.replaceExtensionWithSrt("clip_01.mp4"));
        assertEquals("dir/clip_01.srt", SubtitleService.replaceExtensionWithSrt("dir/clip_01.mp4"));
        assertEquals("dir.v1/clip_01.srt", SubtitleService.replaceExtensionWithSrt("dir.v1/clip_01"));
        assertEquals("part_1.srt", SubtitleService.replaceExtensionWithSrt("part_1"));
    }

    @Test
    void downloadClip_acceptsOwnUsersPrefixFromNormalizeClipPath_andRejectsForeignOrTraversal() throws Exception {
        // Audit Pass #2 Bug #1: frontend normalizeClipPath gửi "users/<ownerKey>/<lesson>/<file>"
        ConfigService mockConfig = mock(ConfigService.class);
        when(mockConfig.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());

        VideoController controller = new VideoController(
                mock(CacheService.class), mockConfig, null, null
        );
        AuthPrincipal owner = new AuthPrincipal(8801L, "owner_srt", "USER", false, "FREE");
        Path srtFile = tempDir.resolve("users").resolve("8801").resolve("Bai08").resolve("01_clip.srt");
        Files.createDirectories(srtFile.getParent());
        Files.writeString(srtFile, "1\n00:00:00,000 --> 00:00:02,000\nPhụ đề chính chủ.\n\n", StandardCharsets.UTF_8);

        Path foreignFile = tempDir.resolve("users").resolve("9999").resolve("Bai08").resolve("secret.srt");
        Files.createDirectories(foreignFile.getParent());
        Files.writeString(foreignFile, "1\n00:00:00,000 --> 00:00:02,000\nBí mật.\n\n", StandardCharsets.UTF_8);

        // 1. Đường dẫn dạng "users/<self>/<lesson>/<file>" phải trả 200 OK
        MockHttpServletResponse okResp = new MockHttpServletResponse();
        var okResult = controller.downloadClip(owner, "users/8801/Bai08/01_clip.srt", false, null, okResp);
        assertNull(okResult);
        assertEquals(200, okResp.getStatus());
        assertTrue(okResp.getContentAsString(StandardCharsets.UTF_8).contains("Phụ đề chính chủ."));

        // 2. Đường dẫn dạng "users/<other>/..." phải trả 404
        MockHttpServletResponse foreignResp = new MockHttpServletResponse();
        var foreignResult = controller.downloadClip(owner, "users/9999/Bai08/secret.srt", false, null, foreignResp);
        assertNotNull(foreignResult);
        assertEquals(HttpStatus.NOT_FOUND, foreignResult.getStatusCode());

        // 3. Path traversal sau tiền tố chính chủ phải trả 400
        MockHttpServletResponse travResp = new MockHttpServletResponse();
        var travResult = controller.downloadClip(owner, "users/8801/../../9999/Bai08/secret.srt", false, null, travResp);
        assertNotNull(travResult);
        assertEquals(HttpStatus.BAD_REQUEST, travResult.getStatusCode());
    }

    @Test
    void renderAndCut_stringVideoIdAndMissingVideoId_cannotReadSharedDiskTranscriptUnauthorized() {
        // Audit Pass #2 Bug #3: videoId dạng String + bỏ trống videoId/videoHash không được đọc lậu transcript trên đĩa
        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        AccessService mockAccess = mock(AccessService.class);
        SubtitleService mockSub = mock(SubtitleService.class);
        com.autocut.repository.VideoRepository mockRepo = mock(com.autocut.repository.VideoRepository.class);
        AuthPrincipal attacker = new AuthPrincipal(99L, "attacker", "USER", false, "FREE");

        doThrow(new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video."))
                .when(mockAccess).require(attacker, 777L, Permission.EDIT);

        VideoController controller = new VideoController(
                mock(CacheService.class), mock(ConfigService.class), null, mockRepo, mockCutter
        );
        controller.setAccessService(mockAccess);
        controller.setSubtitleService(mockSub);

        // 1. videoId dạng String "777" vẫn phải kiểm quyền và chặn 404
        AuthException strIdEx = assertThrows(AuthException.class, () -> controller.renderSegments(
                attacker,
                Map.of("videoId", "777", "lesson", "bai01", "video", "victim.mp4",
                        "exportSoftSubtitles", true, "segments", List.of()),
                false
        ));
        assertEquals(HttpStatus.NOT_FOUND, strIdEx.getStatus());

        // 2. videoId không phải số phải bị chặn 400
        SubtitleException badIdEx = assertThrows(SubtitleException.class, () -> controller.renderSegments(
                attacker,
                Map.of("videoId", "not-a-number", "lesson", "bai01", "video", "victim.mp4",
                        "exportSoftSubtitles", true, "segments", List.of()),
                false
        ));
        assertEquals(HttpStatus.BAD_REQUEST, badIdEx.getStatus());

        // 3. Bỏ trống videoId + videoHash, chỉ truyền tên file "victim.mp4" -> KHÔNG được đọc loadTranscriptFromDisk
        when(mockRepo.findAllByFileName("victim.mp4")).thenReturn(List.of());
        ConfigService mockCfg = mock(ConfigService.class);
        when(mockCfg.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());
        VideoController controllerWithDir = new VideoController(
                mock(CacheService.class), mockCfg, null, mockRepo, mockCutter
        );
        controllerWithDir.setAccessService(mockAccess);
        controllerWithDir.setSubtitleService(mockSub);

        controllerWithDir.renderSegments(
                attacker,
                Map.of("lesson", "bai01", "video", "victim.mp4",
                        "exportSoftSubtitles", true, "segments", List.of()),
                false
        );
        verify(mockSub, never()).loadTranscriptFromDisk(any(), eq("victim.mp4"));

        // 4. POST /api/video/cut với videoId=null và user thường không sở hữu video -> không được đọc lậu transcript
        CutRequestDTO cutReqNoId = new CutRequestDTO(
                "attacker", "bai01", "victim.mp4", 30.0,
                List.of(new Segment("s1", 1, "Lý thuyết", 1, "T1", "t1", "S0001", "S0002", 0.0, 5.0, List.of())),
                null, false, "default", true
        );
        SubtitleException cutNoAuthEx = assertThrows(SubtitleException.class,
                () -> controllerWithDir.startBatchCut(attacker, cutReqNoId));
        assertEquals(HttpStatus.NOT_FOUND, cutNoAuthEx.getStatus());
    }

    @Test
    void batchCutExecuteJob_uploadsSoftSrtToR2_andReportsFastCueWarnings() throws Exception {
        // Audit Pass #2 Bug #8b: executeJob (legacy /cut) phải upload .srt lên R2 và trả warnings SUBTITLE_FAST_CUES
        Path source = tempDir.resolve("lecture_legacy.mp4");
        Files.writeString(source, "fake-video", StandardCharsets.UTF_8);

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new double[]{0.0, 4.0});
        when(mockCutter.cut(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    File outMp4 = inv.getArgument(1);
                    Files.createDirectories(outMp4.getParentFile().toPath());
                    Files.writeString(outMp4.toPath(), "fake-mp4", StandardCharsets.UTF_8);
                    return CutResult.success(source.toString(), outMp4.getAbsolutePath(), 0.0, 4.0, 20L, 8L);
                });

        com.autocut.service.CloudflareR2Service mockR2 = mock(com.autocut.service.CloudflareR2Service.class);
        when(mockR2.uploadFile(any(Path.class), anyString())).thenReturn("https://r2.example.com/ok");

        SubtitleService mockSub = mock(SubtitleService.class);
        SubtitleService realSub = new SubtitleService(null, null, null, null, null, new VideoProps(), new ObjectMapper());
        String fastSentence = "Một hai ba bốn năm sáu bảy tám chín mười mười một mười hai mười ba mười bốn.";
        TranscriptDTO transcript = new TranscriptDTO("lecture_legacy.mp4", 10.0, List.of(
                new Sentence("S0001", 0.5, 1.5, fastSentence, List.of(
                        new WordInfo("Một", 0.5, 0.57), new WordInfo("hai", 0.57, 0.64),
                        new WordInfo("ba", 0.64, 0.71), new WordInfo("bốn", 0.71, 0.78),
                        new WordInfo("năm", 0.78, 0.85), new WordInfo("sáu", 0.85, 0.92),
                        new WordInfo("bảy", 0.92, 0.99), new WordInfo("tám", 0.99, 1.06),
                        new WordInfo("chín", 1.06, 1.13), new WordInfo("mười", 1.13, 1.20),
                        new WordInfo("mười", 1.20, 1.27), new WordInfo("một", 1.27, 1.34),
                        new WordInfo("mười", 1.34, 1.42), new WordInfo("hai", 1.42, 1.50)
                )),
                new Sentence("S0002", 1.55, 3.0, "Tiếp nối ngay sau đó không có khoảng trống.", List.of(
                        new WordInfo("Tiếp", 1.55, 1.75), new WordInfo("nối", 1.75, 1.95),
                        new WordInfo("ngay", 1.95, 2.15), new WordInfo("sau", 2.15, 2.35),
                        new WordInfo("đó", 2.35, 2.55), new WordInfo("không", 2.55, 2.75),
                        new WordInfo("có", 2.75, 2.85), new WordInfo("khoảng", 2.85, 2.92),
                        new WordInfo("trống.", 2.92, 3.00)
                ))
        ));
        when(mockSub.loadTranscriptForVideoId(88L)).thenReturn(transcript);
        when(mockSub.buildVideoCues(anyList())).thenAnswer(inv -> realSub.buildVideoCues(inv.getArgument(0)));
        when(mockSub.clipVideoCues(any(), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> realSub.clipVideoCues(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)));

        BatchVideoCutService service = new BatchVideoCutService(mockCutter, mockR2, null, new ObjectMapper());
        service.setSubtitleService(mockSub);

        String uniqueLesson = "f23_legacy_r2_" + System.nanoTime();
        Segment seg = new Segment("s1", 1, "Lý thuyết", 1, "Intro", "intro", "S0001", "S0001", 0.5, 3.5, List.of());
        CutRequestDTO req = new CutRequestDTO(
                "u_f23_legacy", uniqueLesson, source.toAbsolutePath().toString(), 10.0, List.of(seg),
                88L, false, "default", true
        );
        var initial = service.submitCutJob(req, "u_f23_legacy");
        var done = initial;
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline
                && (done.status() == com.autocut.dto.Models.CutJobStatus.QUEUED
                    || done.status() == com.autocut.dto.Models.CutJobStatus.PROCESSING)) {
            Thread.sleep(50);
            done = service.getJobStatus(initial.jobId());
        }
        try {
            assertEquals(com.autocut.dto.Models.CutJobStatus.COMPLETED, done.status());
            verify(mockR2).uploadFile(any(Path.class), argThat(key -> key.endsWith(".srt")));
            assertNotNull(done.warnings());
            assertFalse(done.warnings().isEmpty(), "executeJob phải trả cảnh báo SUBTITLE_FAST_CUES trong CutJobResponse");
            assertEquals("SUBTITLE_FAST_CUES", done.warnings().get(0).get("code"));
        } finally {
            Path mp4Path = (done != null && done.clips() != null && !done.clips().isEmpty())
                    ? Path.of(done.clips().get(0).localPath())
                    : null;
            if (mp4Path != null) {
                Path lessonDir = mp4Path.getParent().getParent();
                Path userDir = lessonDir != null ? lessonDir.getParent() : null;
                deleteRecursively(lessonDir);
                if (userDir != null && Files.isDirectory(userDir)) {
                    try (var s = Files.list(userDir)) {
                        if (s.findAny().isEmpty()) {
                            Files.deleteIfExists(userDir);
                        }
                    }
                }
            }
        }
    }

    @Test
    void renderSegments_multiVideoTimeline_resolvesSubtitlesPerSegmentVideo() throws Exception {
        // Audit Pass #2 Bug #8a: timeline nối 2 video khác nhau -> mỗi segment phải cắt phụ đề theo đúng video nguồn của nó
        ConfigService mockCfg = mock(ConfigService.class);
        when(mockCfg.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.getOrProbeDuration(anyString())).thenReturn(10.0);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> new double[]{
                        Math.max(0.0, ((Double) inv.getArgument(0)) - 0.3),
                        ((Double) inv.getArgument(1)) + 0.5
                });
        when(mockCutter.cut(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    Path out = Path.of((String) inv.getArgument(1));
                    Files.createDirectories(out.getParent());
                    Files.writeString(out, "mp4", StandardCharsets.UTF_8);
                    return CutResult.success(inv.getArgument(0), out.toString(), 0.0, 5.0, 10L, 3L);
                });

        String hashA = "a".repeat(64);
        String hashB = "b".repeat(64);
        com.autocut.entity.VideoEntity vidA = new com.autocut.entity.VideoEntity();
        vidA.setId(10L);
        vidA.setSha256Hash(hashA);
        vidA.setFileName("vidA.mp4");
        vidA.setOwnerId(500L);
        com.autocut.entity.VideoEntity vidB = new com.autocut.entity.VideoEntity();
        vidB.setId(20L);
        vidB.setSha256Hash(hashB);
        vidB.setFileName("vidB.mp4");
        vidB.setOwnerId(500L);

        com.autocut.repository.VideoRepository mockRepo = mock(com.autocut.repository.VideoRepository.class);
        when(mockRepo.findAllBySha256Hash(hashA)).thenReturn(List.of(vidA));
        when(mockRepo.findAllBySha256Hash(hashB)).thenReturn(List.of(vidB));

        AccessService mockAccess = mock(AccessService.class);
        AuthPrincipal owner = new AuthPrincipal(500L, "owner", "USER", false, "FREE");
        when(mockAccess.effectivePermissions(owner, vidA)).thenReturn(java.util.Set.of(Permission.VIEW, Permission.EDIT));
        when(mockAccess.effectivePermissions(owner, vidB)).thenReturn(java.util.Set.of(Permission.VIEW, Permission.EDIT));

        SubtitleService mockSub = mock(SubtitleService.class);
        when(mockSub.loadTranscriptFromDisk(hashA, "vidA.mp4")).thenReturn(new TranscriptDTO(
                "vidA.mp4", 10.0, List.of(new Sentence("S0001", 0.5, 2.5, "Phụ đề của video A."))
        ));
        when(mockSub.loadTranscriptFromDisk(hashB, "vidB.mp4")).thenReturn(new TranscriptDTO(
                "vidB.mp4", 10.0, List.of(new Sentence("S0001", 0.5, 2.5, "Phụ đề riêng của video B."))
        ));

        VideoController controller = new VideoController(
                mock(CacheService.class), mockCfg, null, mockRepo, mockCutter
        );
        controller.setAccessService(mockAccess);
        controller.setSubtitleService(mockSub);

        Map<String, Object> segA = Map.of(
                "slug", "seg_a", "start", 0.5, "end", 3.0,
                "videoName", "vidA.mp4", "videoHash", hashA, "videoUrl", "https://cdn.example.com/a.mp4"
        );
        Map<String, Object> segB = Map.of(
                "slug", "seg_b", "start", 0.5, "end", 3.0,
                "videoName", "vidB.mp4", "videoHash", hashB, "videoUrl", "https://cdn.example.com/b.mp4"
        );

        var resp = controller.renderSegments(
                owner,
                Map.of(
                        "lesson", "MultiVideo",
                        "video", "vidA.mp4",
                        "videoHash", hashA,
                        "videoUrl", "https://cdn.example.com/a.mp4",
                        "exportSoftSubtitles", true,
                        "segments", List.of(segA, segB)
                ),
                false
        );
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        Path srtA = tempDir.resolve("users").resolve("500").resolve("MultiVideo").resolve("seg_a.srt");
        Path srtB = tempDir.resolve("users").resolve("500").resolve("MultiVideo").resolve("seg_b.srt");
        assertTrue(Files.isRegularFile(srtA), "Phải có seg_a.srt");
        assertTrue(Files.isRegularFile(srtB), "Phải có seg_b.srt");
        assertTrue(Files.readString(srtA, StandardCharsets.UTF_8).contains("video A"));
        assertTrue(Files.readString(srtB, StandardCharsets.UTF_8).contains("video B"),
                "seg_b.srt phải dùng phụ đề của vidB thay vì vidA, thực tế: " + Files.readString(srtB, StandardCharsets.UTF_8));
    }

    @Test
    void renderAndCut_viewerWithoutEditPermission_blockedWith403BeforeLibassCheck() {
        // Audit Pass #3 #4 (F23 §6.2): POST /cut và POST /render cần quyền EDIT; VIEWER phải nhận 403 trước khi kiểm libass
        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(false);
        AccessService mockAccess = mock(AccessService.class);
        AuthPrincipal viewer = new AuthPrincipal(44L, "viewer", "USER", false, "FREE");

        doThrow(new AuthException(HttpStatus.FORBIDDEN, "FORBIDDEN_ACTION", "Bạn không có quyền sửa video."))
                .when(mockAccess).require(viewer, 50L, Permission.EDIT);

        VideoController controller = new VideoController(
                mock(CacheService.class), mock(ConfigService.class), null, null, mockCutter
        );
        controller.setAccessService(mockAccess);

        AuthException renderEx = assertThrows(AuthException.class, () -> controller.renderSegments(
                viewer,
                Map.of("videoId", 50L, "lesson", "bai01", "video", "demo.mp4", "burnSubtitles", true, "segments", List.of()),
                false
        ));
        assertEquals(HttpStatus.FORBIDDEN, renderEx.getStatus());

        CutRequestDTO cutReq = new CutRequestDTO(
                "viewer", "bai01", "demo.mp4", 30.0,
                List.of(new Segment("s1", 1, "Lý thuyết", 1, "T1", "t1", "S0001", "S0002", 0.0, 5.0, List.of())),
                50L, true, "boxed", true
        );
        AuthException cutEx = assertThrows(AuthException.class, () -> controller.startBatchCut(viewer, cutReq));
        assertEquals(HttpStatus.FORBIDDEN, cutEx.getStatus());
    }

    @Test
    void saveProject_persistsEditedTranscriptWithWordsToDatabase_andCompactTranscriptsFileDropsWords() throws Exception {
        // Audit Pass #3 #1 & #5: saveProject phải lưu transcript (kèm words) xuống DB (FR-1 & FR-5),
        // còn buildCompactTranscriptForDisk phải bỏ words để transcripts/*.json gọn theo F23 §6.4.
        ConfigService mockCfg = mock(ConfigService.class);
        when(mockCfg.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());

        com.autocut.repository.VideoRepository mockRepo = mock(com.autocut.repository.VideoRepository.class);
        com.autocut.entity.VideoEntity owned = new com.autocut.entity.VideoEntity();
        owned.setId(321L);
        owned.setOwnerId(100L);
        owned.setFileName("bai01.mp4");
        owned.setVersion(1L);
        when(mockRepo.findById(321L)).thenReturn(java.util.Optional.of(owned));
        when(mockRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        com.autocut.service.SegmentPersistenceService mockPersist = mock(com.autocut.service.SegmentPersistenceService.class);
        when(mockPersist.saveSegmentsToDatabase(eq(321L), anyList())).thenReturn(1);
        when(mockPersist.saveTranscriptToDatabase(eq(321L), any(TranscriptDTO.class))).thenReturn(1);

        AccessService mockAccess = mock(AccessService.class);
        AuthPrincipal owner = new AuthPrincipal(100L, "owner", "USER", false, "FREE");
        when(mockAccess.effectivePermissions(owner, owned))
                .thenReturn(java.util.Set.of(Permission.VIEW, Permission.EDIT));

        VideoController controller = new VideoController(
                mock(CacheService.class), mockCfg, null, mockRepo,
                mock(VideoCutter.class), mock(com.autocut.service.CutPointService.class),
                mock(BatchVideoCutService.class), mock(com.autocut.video.VideoConcat.class),
                mockPersist
        );
        controller.setAccessService(mockAccess);

        Map<String, Object> transcriptPayload = Map.of(
                "video", "bai01.mp4",
                "duration", 10.0,
                "sentences", List.of(Map.of(
                        "id", "S0001",
                        "start", 0.5,
                        "end", 2.5,
                        "text", "Câu đã chỉnh sửa thủ công.",
                        "words", List.of(Map.of("word", "Câu", "start", 0.5, "end", 0.9))
                ))
        );
        Map<String, Object> savePayload = new java.util.LinkedHashMap<>();
        savePayload.put("videoId", 321L);
        savePayload.put("version", 1L);
        savePayload.put("lesson", "Bai01_Edit");
        savePayload.put("video", "bai01.mp4");
        savePayload.put("segments", List.of(Map.of(
                "id", "seg1", "sectionNo", 1, "section", "Phần 1",
                "topicNo", 1, "topic", "Mở đầu", "slug", "mo-dau",
                "startId", "S0001", "endId", "S0001", "start", 0.5, "end", 2.5
        )));
        savePayload.put("transcript", transcriptPayload);

        var resp = controller.saveProject(owner, savePayload);
        assertEquals(HttpStatus.OK, resp.getStatusCode());

        org.mockito.ArgumentCaptor<TranscriptDTO> trCaptor = org.mockito.ArgumentCaptor.forClass(TranscriptDTO.class);
        verify(mockPersist, times(1)).saveTranscriptToDatabase(eq(321L), trCaptor.capture());
        assertEquals("Câu đã chỉnh sửa thủ công.", trCaptor.getValue().sentences().get(0).text());
        assertNotNull(trCaptor.getValue().sentences().get(0).words(), "Phải giữ nguyên words khi lưu vào DB");
        assertEquals(1, trCaptor.getValue().sentences().get(0).words().size());

        // Fix #5: bản gọn ghi vào transcripts/ không chứa words
        TranscriptDTO compact = VideoController.stripWordsForCompactTranscript(trCaptor.getValue());
        assertNull(compact.sentences().get(0).words(), "Bản lưu vào transcripts/ phải lược bỏ words theo F23 §6.4");
        assertEquals("Câu đã chỉnh sửa thủ công.", compact.sentences().get(0).text());
    }

    @Test
    void cutAllClips_exportSoftSubtitles_uploadsSiblingSrtToR2AlongWithMp4() throws Exception {
        // Audit Pass #5 #1: luồng CutJobHandler (cutAllClips -> upsertVideoPart) phải đẩy .srt mềm lên R2 cạnh .mp4
        Path source = Files.writeString(tempDir.resolve("worker_r2_sub.mp4"), "fake-video", StandardCharsets.UTF_8);

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new double[]{0.0, 5.0});
        when(mockCutter.cut(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    File outMp4 = inv.getArgument(1);
                    Files.createDirectories(outMp4.getParentFile().toPath());
                    Files.writeString(outMp4.toPath(), "worker-mp4", StandardCharsets.UTF_8);
                    return CutResult.success(source.toString(), outMp4.getAbsolutePath(), 0.0, 5.0, 15L, 10L);
                });

        com.autocut.service.CloudflareR2Service mockR2 = mock(com.autocut.service.CloudflareR2Service.class);
        when(mockR2.uploadFile(any(Path.class), anyString())).thenAnswer(inv -> "https://r2.example/" + inv.getArgument(1));

        com.autocut.entity.SectionEntity section = new com.autocut.entity.SectionEntity();
        section.setSectionNo(1);
        com.autocut.entity.TopicEntity topic = new com.autocut.entity.TopicEntity();
        topic.setId(700L);
        topic.setTopicNo(1);
        topic.setSection(section);

        com.autocut.repository.TopicRepository mockTopicRepo = mock(com.autocut.repository.TopicRepository.class);
        when(mockTopicRepo.findBySectionVideoIdOrderByPositionAsc(91L)).thenReturn(List.of(topic));
        com.autocut.repository.VideoPartRepository mockPartRepo = mock(com.autocut.repository.VideoPartRepository.class);
        when(mockPartRepo.findByTopicIdOrderByPartNoAsc(700L)).thenReturn(List.of());

        SubtitleService mockSub = mock(SubtitleService.class);
        SubtitleService realSub = new SubtitleService(null, null, null, null, null, new VideoProps(), new ObjectMapper());
        TranscriptDTO tr = new TranscriptDTO("worker_r2_sub.mp4", 15.0, List.of(
                new Sentence("S0001", 0.5, 3.5, "Phụ đề đẩy lên R2 từ worker.")
        ));
        when(mockSub.loadTranscriptForVideoId(91L)).thenReturn(tr);
        when(mockSub.buildVideoCues(anyList())).thenAnswer(inv -> realSub.buildVideoCues(inv.getArgument(0)));
        when(mockSub.clipVideoCues(any(), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> realSub.clipVideoCues(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)));

        BatchVideoCutService svc = new BatchVideoCutService(
                mockCutter, mockR2, null, new ObjectMapper(), mockTopicRepo, mockPartRepo);
        svc.setSubtitleService(mockSub);

        String uniqueLesson = "f23_worker_r2_" + System.nanoTime();
        Segment seg = new Segment("seg1", 1, "Lý thuyết", 1, "Chủ đề 1", "chu-de-1", "S0001", "S0001", 0.5, 5.0, List.of());
        CutRequestDTO req = new CutRequestDTO(
                "u_f23_worker_r2", uniqueLesson, source.toString(), 15.0, List.of(seg),
                91L, false, "default", true
        );

        BatchVideoCutService.CutOutcome outcome = svc.cutAllClips(req, source.toFile(), 91L, () -> false, null, false);
        try {
            assertFalse(outcome.cancelled());
            assertEquals(1, outcome.clips().size());
            Path mp4Path = Path.of(outcome.clips().get(0).localPath());
            Path srtPath = mp4Path.resolveSibling(mp4Path.getFileName().toString().replace(".mp4", ".srt"));
            assertTrue(Files.isRegularFile(srtPath));

            verify(mockR2, times(1)).uploadFile(eq(mp4Path), eq("users/u91/cuts/" + mp4Path.getFileName()));
            verify(mockR2, times(1)).uploadFile(eq(srtPath), eq("users/u91/cuts/" + srtPath.getFileName()));
            verify(mockPartRepo, times(1)).save(any());

            // Nếu upload .srt lên R2 bị lỗi mạng thì job và video_parts vẫn phải hoàn tất không gãy
            reset(mockR2, mockPartRepo);
            when(mockPartRepo.findByTopicIdOrderByPartNoAsc(700L)).thenReturn(List.of());
            when(mockR2.uploadFile(eq(mp4Path), anyString())).thenReturn("https://r2.example/mp4");
            when(mockR2.uploadFile(eq(srtPath), anyString())).thenThrow(new RuntimeException("R2 timeout"));

            BatchVideoCutService.CutOutcome resilient = svc.cutAllClips(req, source.toFile(), 91L, () -> false, null, false);
            assertEquals(1, resilient.clips().size());
            verify(mockPartRepo, times(1)).save(any());
        } finally {
            Path mp4Path = outcome.clips().isEmpty() ? null : Path.of(outcome.clips().get(0).localPath());
            if (mp4Path != null) {
                Path lessonDir = mp4Path.getParent().getParent();
                Path userDir = lessonDir != null ? lessonDir.getParent() : null;
                deleteRecursively(lessonDir);
                if (userDir != null && Files.isDirectory(userDir)) {
                    try (var s = Files.list(userDir)) {
                        if (s.findAny().isEmpty()) {
                            Files.deleteIfExists(userDir);
                        }
                    }
                }
            }
        }
    }

    @Test
    void renderSegments_withoutVideoId_blocksViewerFromLoadingDbOrDiskSubtitles_andPicksOwnEditableVideo() throws Exception {
        // Audit Pass #5 #2: VIEWER trên video chia sẻ bỏ trống videoId không được nạp phụ đề từ DB/đĩa;
        // đồng thời người dùng có 1 video chỉ VIEW + 1 video có EDIT trùng tên phải chọn đúng video có quyền EDIT.
        ConfigService mockCfg = mock(ConfigService.class);
        when(mockCfg.getEnv("STORAGE_OUTPUT_DIR", "output")).thenReturn(tempDir.toString());

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.getOrProbeDuration(anyString())).thenReturn(10.0);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(new double[]{0.0, 5.0});
        when(mockCutter.cut(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    Path out = Path.of((String) inv.getArgument(1));
                    Files.createDirectories(out.getParent());
                    Files.writeString(out, "mp4", StandardCharsets.UTF_8);
                    return CutResult.success(inv.getArgument(0), out.toString(), 0.0, 5.0, 10L, 3L);
                });

        com.autocut.entity.VideoEntity sharedReadOnly = new com.autocut.entity.VideoEntity();
        sharedReadOnly.setId(77L);
        sharedReadOnly.setFileName("shared.mp4");
        sharedReadOnly.setOwnerId(1L);

        com.autocut.entity.VideoEntity ownEditable = new com.autocut.entity.VideoEntity();
        ownEditable.setId(88L);
        ownEditable.setFileName("shared.mp4");
        ownEditable.setOwnerId(202L);

        com.autocut.repository.VideoRepository mockRepo = mock(com.autocut.repository.VideoRepository.class);
        when(mockRepo.findAllByFileName("shared.mp4")).thenReturn(List.of(sharedReadOnly, ownEditable));

        AuthPrincipal viewerOnly = new AuthPrincipal(201L, "viewer@test.local", "USER", false, "FREE");
        AuthPrincipal ownerWithCollision = new AuthPrincipal(202L, "owner@test.local", "USER", false, "FREE");

        AccessService mockAccess = mock(AccessService.class);
        when(mockAccess.effectivePermissions(viewerOnly, sharedReadOnly)).thenReturn(java.util.Set.of(Permission.VIEW));
        when(mockAccess.effectivePermissions(viewerOnly, ownEditable)).thenReturn(java.util.Set.of());
        when(mockAccess.effectivePermissions(ownerWithCollision, sharedReadOnly)).thenReturn(java.util.Set.of(Permission.VIEW));
        when(mockAccess.effectivePermissions(ownerWithCollision, ownEditable)).thenReturn(java.util.Set.of(Permission.VIEW, Permission.EDIT));

        SubtitleService mockSub = mock(SubtitleService.class);
        when(mockSub.loadTranscriptForVideoId(77L)).thenReturn(new TranscriptDTO(
                "shared.mp4", 10.0, List.of(new Sentence("S0001", 0.5, 2.5, "Nội dung bí mật của chủ video 77."))
        ));
        when(mockSub.loadTranscriptForVideoId(88L)).thenReturn(new TranscriptDTO(
                "shared.mp4", 10.0, List.of(new Sentence("S0001", 0.5, 2.5, "Phụ đề riêng của video 88."))
        ));
        when(mockSub.loadTranscriptFromDisk(any(), eq("shared.mp4"))).thenReturn(new TranscriptDTO(
                "shared.mp4", 10.0, List.of(new Sentence("S0001", 0.5, 2.5, "Bản trên đĩa."))
        ));

        VideoController controller = new VideoController(
                mock(CacheService.class), mockCfg, null, mockRepo, mockCutter
        );
        controller.setAccessService(mockAccess);
        controller.setSubtitleService(mockSub);

        Map<String, Object> payload = Map.of(
                "lesson", "ViewerCheck",
                "video", "shared.mp4",
                "videoUrl", "https://cdn.example.com/shared.mp4",
                "exportSoftSubtitles", true,
                "segments", List.of(Map.of("slug", "seg_01", "start", 0.0, "end", 5.0))
        );

        var viewerResp = controller.renderSegments(viewerOnly, payload, false);
        assertEquals(HttpStatus.OK, viewerResp.getStatusCode());
        Path viewerSrt = tempDir.resolve("users").resolve("201").resolve("ViewerCheck").resolve("seg_01.srt");
        assertFalse(Files.exists(viewerSrt), "VIEWER bỏ trống videoId không được xuất phụ đề từ DB/đĩa của người khác");
        verify(mockSub, never()).loadTranscriptForVideoId(77L);
        verify(mockSub, never()).loadTranscriptFromDisk(any(), eq("shared.mp4"));

        var ownerResp = controller.renderSegments(ownerWithCollision, payload, false);
        assertEquals(HttpStatus.OK, ownerResp.getStatusCode());
        Path ownerSrt = tempDir.resolve("users").resolve("202").resolve("ViewerCheck").resolve("seg_01.srt");
        assertTrue(Files.isRegularFile(ownerSrt), "Chủ video 88 có quyền EDIT phải xuất được phụ đề của chính mình");
        assertTrue(Files.readString(ownerSrt, StandardCharsets.UTF_8).contains("video 88"));
        verify(mockSub, times(1)).loadTranscriptForVideoId(88L);
    }

    @Test
    void batchCut_whenTotalDurationZero_probesVideoDurationForSubtitleClamping() throws Exception {
        // Audit Pass #5 #3: khi totalDuration <= 0, cả cutAllClips và executeJob phải dò thời lượng thật
        // để kẹp biên paddedEnd khớp 100% với VideoCutter.executeFfmpegCut.
        Path source = Files.writeString(tempDir.resolve("zero_dur_src.mp4"), "fake-video", StandardCharsets.UTF_8);

        VideoCutter mockCutter = mock(VideoCutter.class);
        when(mockCutter.isSubtitlesFilterAvailable()).thenReturn(true);
        when(mockCutter.getOrProbeDuration(any(File.class))).thenReturn(10.0);
        when(mockCutter.calculatePaddedRange(anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    double s = inv.getArgument(0);
                    double e = inv.getArgument(1);
                    double dur = inv.getArgument(2);
                    double ps = Math.max(0.0, s - 0.3);
                    double pe = dur > 0 ? Math.min(dur, e + 0.5) : e + 0.5;
                    return new double[]{ps, pe};
                });
        when(mockCutter.cut(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> {
                    File outMp4 = inv.getArgument(1);
                    Files.createDirectories(outMp4.getParentFile().toPath());
                    Files.writeString(outMp4.toPath(), "mp4", StandardCharsets.UTF_8);
                    return CutResult.success(source.toString(), outMp4.getAbsolutePath(), 7.7, 10.0, 10L, 3L);
                });

        SubtitleService mockSub = mock(SubtitleService.class);
        SubtitleService realSub = new SubtitleService(null, null, null, null, null, new VideoProps(), new ObjectMapper());
        TranscriptDTO tr = new TranscriptDTO("zero_dur_src.mp4", 10.0, List.of(
                new Sentence("S0001", 8.0, 9.8, "Câu gần cuối video.")
        ));
        when(mockSub.loadTranscriptForVideoId(95L)).thenReturn(tr);
        when(mockSub.buildVideoCues(anyList())).thenAnswer(inv -> realSub.buildVideoCues(inv.getArgument(0)));
        when(mockSub.clipVideoCues(any(), anyDouble(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> realSub.clipVideoCues(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(3)));

        BatchVideoCutService svc = new BatchVideoCutService(mockCutter, null, null, new ObjectMapper());
        svc.setSubtitleService(mockSub);

        String uniqueLesson = "f23_zero_dur_" + System.nanoTime();
        Segment seg = new Segment("seg1", 1, "Lý thuyết", 1, "Cuối bài", "cuoi-bai", "S0001", "S0001", 8.0, 10.0, List.of());
        CutRequestDTO req = new CutRequestDTO(
                "u_f23_zero_dur", uniqueLesson, source.toString(), 0.0, List.of(seg),
                95L, false, "default", true
        );

        BatchVideoCutService.CutOutcome outcome = svc.cutAllClips(req, source.toFile(), 95L, () -> false, null, false);
        try {
            assertEquals(1, outcome.clips().size());
            verify(mockCutter, atLeastOnce()).getOrProbeDuration(eq(source.toFile()));
            verify(mockCutter, times(1)).calculatePaddedRange(eq(8.0), eq(10.0), eq(10.0));
        } finally {
            Path mp4Path = outcome.clips().isEmpty() ? null : Path.of(outcome.clips().get(0).localPath());
            if (mp4Path != null) {
                Path lessonDir = mp4Path.getParent().getParent();
                Path userDir = lessonDir != null ? lessonDir.getParent() : null;
                deleteRecursively(lessonDir);
                if (userDir != null && Files.isDirectory(userDir)) {
                    try (var s = Files.list(userDir)) {
                        if (s.findAny().isEmpty()) {
                            Files.deleteIfExists(userDir);
                        }
                    }
                }
            }
        }
    }

    private static void deleteRecursively(Path dir) throws Exception {
        if (dir == null || !Files.exists(dir)) return;
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignored) {}
            });
        }
    }
}
