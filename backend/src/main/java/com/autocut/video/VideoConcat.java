package com.autocut.video;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Service ghép nối các clip đã cắt thành 1 video tổng hợp (FFmpeg Concat - Mục 4 SV1).
 *
 * <p>Yêu cầu: Các clip đầu vào phải cùng codec (libx264 + aac) —
 * điều kiện này được đảm bảo bởi {@link VideoCutter} ở Mục 3.
 *
 * <p>Lệnh FFmpeg thực thi:
 * {@code ffmpeg -y -f concat -safe 0 -i filelist.txt -c copy output.mp4}
 */
@Service
public class VideoConcat {

    private static final Logger log = LoggerFactory.getLogger(VideoConcat.class);

    private final VideoProps videoProps;

    public VideoConcat(VideoProps videoProps) {
        this.videoProps = videoProps != null ? videoProps : new VideoProps();
    }

    /** Trần tuyệt đối cho một tiến trình ffmpeg: 6 giờ, để tiến trình kẹt vẫn bị dừng. */
    private static final long MAX_TIMEOUT_SECONDS = 6L * 3600L;

    /**
     * Ngưỡng chờ ffmpeg cho một lần xuất, tính theo độ dài nội dung.
     *
     * <p>Vì sao không dùng hằng số 300 giây như trước: đo thật trên máy này (RTX 3060
     * Laptop, 1080p30) cho thấy 1 giờ nội dung mất 298 giây — sát ngưỡng — và 2 giờ
     * cần khoảng 600 giây, nên mọi lần xuất dài đều bị giết giữa đường ở giây thứ 300
     * và trả {@code TIMEOUT}. Ngưỡng phải co giãn theo độ dài mới xuất được video dài.
     *
     * <p>Hệ số chọn theo tốc độ đo được: NVENC nhanh gấp ~16 lần thời gian thực nên
     * lấy 1/4 thời lượng là dư 4 lần; libx264 chỉ ~1 lần thời gian thực nên cần gấp đôi.
     *
     * @param contentSeconds tổng độ dài các clip (giây); ≤ 0 thì dùng ngưỡng cấu hình
     * @param configured     ngưỡng trong cấu hình (giây)
     * @param gpu            true nếu mã hoá bằng NVENC
     */
    static int resolveTimeoutSeconds(double contentSeconds, int configured, boolean gpu) {
        int base = configured > 0 ? configured : 300;
        if (!(contentSeconds > 0)) {
            return base;
        }
        double factor = gpu ? 0.25 : 2.0;
        long byLength = (long) Math.ceil(contentSeconds * factor) + 120L;
        long capped = Math.min(byLength, MAX_TIMEOUT_SECONDS);
        return (int) Math.max(base, capped);
    }

    /**
     * Tổng độ dài các clip, tính bằng giây. Không đo được clip nào thì bỏ qua clip đó;
     * đo được 0 clip thì trả 0 để nơi gọi dùng ngưỡng cấu hình.
     */
    private double probeContentSeconds(List<File> clips) {
        double total = 0;
        int probeTimeout = Math.max(5, videoProps.getTimeoutSeconds());
        for (File clip : clips) {
            Process process = null;
            try {
                ProcessBuilder pb = new ProcessBuilder(
                        videoProps.getFfprobePath(), "-v", "error",
                        "-show_entries", "format=duration",
                        "-of", "default=nw=1:nk=1",
                        clip.getAbsolutePath());
                pb.redirectErrorStream(false);
                process = pb.start();
                String out = StreamUtil.readStreamAsync(process.getInputStream())
                        .get(probeTimeout, TimeUnit.SECONDS);
                if (!process.waitFor(probeTimeout, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    continue;
                }
                String value = out == null ? "" : out.trim();
                if (!value.isEmpty()) {
                    total += Double.parseDouble(value);
                }
            } catch (Exception e) {
                log.debug("Không đo được thời lượng clip {}: {}", clip.getName(), e.getMessage());
                if (process != null && process.isAlive()) {
                    process.destroyForcibly();
                }
            }
        }
        return total;
    }

    /**
     * Xoá tệp đầu ra dở dang khi ffmpeg bị giết hoặc lỗi.
     *
     * <p>Không xoá thì mỗi lần xuất hỏng để lại một tệp nặng vài GB — đo được 2,2 GB
     * cho một lần xuất 2 giờ bị timeout.
     */
    void deletePartialOutput(File output) {
        if (output == null) {
            return;
        }
        try {
            if (output.exists() && output.isFile() && output.delete()) {
                log.info("Đã xoá tệp đầu ra dở dang: {}", output.getName());
            }
        } catch (Exception e) {
            log.warn("Không xoá được tệp đầu ra dở dang {}: {}", output.getName(), e.getMessage());
        }
    }

    /**
     * Ghép danh sách clip thành 1 file MP4 duy nhất.
     * Mặc định tự động thử chế độ stream-copy trước, nếu lỗi sẽ tự động fallback sang Safe Concat Filter.
     *
     * @param clips  Danh sách file clip đầu vào
     * @param output File MP4 tổng hợp đầu ra
     * @return ConcatResult chứa trạng thái, thời gian thực thi và dung lượng file
     */
    public ConcatResult concat(List<File> clips, File output) {
        return concat(clips, output, false);
    }

    /**
     * Ghép danh sách clip với tùy chọn ép buộc re-encode (Safe Concat Filter).
     *
     * @param clips          Danh sách file clip đầu vào
     * @param output         File MP4 tổng hợp đầu ra
     * @param forceReencode  true nếu muốn bỏ qua stream-copy và dùng trực tiếp filter chuẩn hóa (cho các video khác chuẩn)
     * @return ConcatResult
     */
    public ConcatResult concat(List<File> clips, File output, boolean forceReencode) {
        return concat(clips, output, forceReencode, false);
    }

    public ConcatResult concat(List<File> clips, File output, boolean forceReencode, boolean applyWatermark) {
        long startTime = System.currentTimeMillis();
        List<String> inputPaths = toStringPaths(clips);
        String outputPath = output != null ? output.getAbsolutePath() : "";

        // 1. Kiểm tra đầu vào
        if (clips == null || clips.isEmpty()) {
            return ConcatResult.failure(List.of(), outputPath, 0L,
                ErrorCode.INVALID_INPUT, "Danh sách clip đầu vào không được null hoặc rỗng");
        }
        if (output == null) {
            return ConcatResult.failure(inputPaths, "", 0L,
                ErrorCode.INVALID_INPUT, "Tệp đầu ra không được null");
        }

        // 2. Xác minh từng clip tồn tại
        for (File clip : clips) {
            if (clip == null || !clip.exists() || !clip.isFile()) {
                String missing = clip != null ? clip.getAbsolutePath() : "null";
                log.warn("Ghép nối thất bại: Clip không tồn tại: {}", missing);
                return ConcatResult.failure(inputPaths, outputPath, 0L,
                    ErrorCode.FILE_NOT_FOUND,
                    "Clip không tồn tại: " + missing);
            }
        }

        // 2b. Loại clip hỏng (thiếu moov atom — thường do lần cắt trước bị dừng giữa chừng).
        //     Nếu để lọt vào, ffmpeg concat sẽ thất bại và rơi xuống nhánh re-encode toàn bộ,
        //     với video dài thì đó là nhiều giờ CPU.
        List<File> usableClips = new ArrayList<>();
        List<String> brokenClips = new ArrayList<>();
        for (File clip : clips) {
            if (isClipReadable(clip)) {
                usableClips.add(clip);
            } else {
                brokenClips.add(clip.getName());
            }
        }
        if (!brokenClips.isEmpty()) {
            log.warn("Bỏ qua {} clip hỏng không đọc được (cần cắt lại): {}", brokenClips.size(), brokenClips);
        }
        if (usableClips.isEmpty()) {
            return ConcatResult.failure(inputPaths, outputPath, 0L,
                ErrorCode.CUT_FAILED,
                "Tất cả clip đều hỏng hoặc rỗng: " + String.join(", ", brokenClips));
        }
        if (usableClips.size() != clips.size()) {
            clips = usableClips;
            inputPaths = toStringPaths(clips);
        }

        // 3. Tạo thư mục cha cho output nếu chưa có
        File parentDir = output.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }

        // 4. Nếu không yêu cầu ép re-encode (và không cần đóng dấu watermark), thử trước chế độ nhanh (-c copy)
        //    Đo tổng độ dài một lần, dùng cho ngưỡng chờ của cả hai nhánh.
        double contentSeconds = probeContentSeconds(clips);
        if (!forceReencode && !applyWatermark) {
            ConcatResult fastResult = tryFastConcat(clips, output, inputPaths, outputPath, startTime, contentSeconds);
            if (fastResult.success()) {
                return fastResult;
            }
            if (!videoProps.isConcatAllowReencode()) {
                // Re-encode toàn bộ video dài tốn hàng chục phút tới hàng giờ.
                // Mặc định KHÔNG tự động làm vậy: báo lỗi rõ để người dùng cắt lại clip hỏng.
                String hint = brokenClips.isEmpty()
                    ? "các clip khác codec/độ phân giải/fps"
                    : "clip hỏng: " + String.join(", ", brokenClips);
                log.error("Ghép nhanh thất bại ({}). Không tự động re-encode toàn bộ — bật autocut.video.concat-allow-reencode=true nếu muốn.", hint);
                return ConcatResult.failure(inputPaths, outputPath, System.currentTimeMillis() - startTime,
                    ErrorCode.CUT_FAILED,
                    "Không ghép nhanh được (" + hint + "). Hãy cắt lại clip lỗi rồi thử lại.");
            }
            log.warn("Chế độ ghép nhanh (-c copy) thất bại (có thể do video khác chuẩn codec/resolution/fps). Đang tự động chuyển sang Safe Concat Filter (re-encode chuẩn hóa)...");
        }

        // 5. Chế độ an toàn: Chuẩn hóa tỉ lệ (scale/pad 1080p), đồng bộ fps và audio qua filter_complex
        return concatWithFilter(clips, output, inputPaths, outputPath, startTime, applyWatermark, contentSeconds);
    }

    /**
     * Thử ghép nhanh bằng FFmpeg Concat Demuxer (-c copy).
     */
    private ConcatResult tryFastConcat(List<File> clips, File output, List<String> inputPaths, String outputPath,
                                       long startTime, double contentSeconds) {
        Path tempFileList = null;
        try {
            tempFileList = Files.createTempFile("filelist_", ".txt");
            String content = buildFileList(clips);
            Files.writeString(tempFileList, content);

            List<String> command = buildCommand(tempFileList.toFile(), output);
            log.info("Bắt đầu thử ghép nhanh {} clip bằng stream-copy -> {}", clips.size(), output.getName());

            ProcessBuilder pb = new ProcessBuilder(command);
            Process process = pb.start();

            CompletableFuture<String> stderrFuture = StreamUtil.readStreamAsync(process.getErrorStream());
            StreamUtil.readStreamAsync(process.getInputStream());

            // Stream-copy chạy rất nhanh, nhưng vẫn tính theo độ dài: ổ đĩa chậm hoặc file
            // nguồn lớn có thể vượt ngưỡng hằng số 300 giây.
            int timeoutSec = resolveTimeoutSeconds(contentSeconds, videoProps.getCutTimeoutSeconds(), true);
            boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);

            long executionTimeMs = System.currentTimeMillis() - startTime;
            if (!finished) {
                process.destroyForcibly();
                log.error("Ghép video stream-copy bị timeout sau {} giây", timeoutSec);
                deletePartialOutput(output);
                return ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                    ErrorCode.TIMEOUT, ErrorCode.TIMEOUT.getDescription());
            }

            String stderr = stderrFuture.get(2, TimeUnit.SECONDS);
            int exitCode = process.exitValue();

            if (exitCode != 0 || !output.exists() || output.length() == 0) {
                String detail = (stderr != null && !stderr.isBlank()) ? stderr.trim() : "Exit code: " + exitCode;
                deletePartialOutput(output);
                return ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                    ErrorCode.CUT_FAILED, "Stream-copy lỗi: " + detail);
            }

            long outputSize = output.length();
            log.info("Ghép video thành công (stream-copy): {} ({} bytes, {} ms)", output.getName(), outputSize, executionTimeMs);
            return ConcatResult.success(inputPaths, outputPath, executionTimeMs, outputSize);

        } catch (Exception e) {
            long executionTimeMs = System.currentTimeMillis() - startTime;
            deletePartialOutput(output);
            return ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                ErrorCode.PROCESS_EXECUTION_FAILED, "Lỗi khi chạy stream-copy: " + e.getMessage());
        } finally {
            if (tempFileList != null) {
                try {
                    Files.deleteIfExists(tempFileList);
                } catch (IOException ignored) {}
            }
        }
    }

    /**
     * Chế độ ghép nối an toàn bằng Concat Filter (-filter_complex).
     * Tự động scale về chuẩn 1920x1080 (giữ nguyên tỷ lệ gốc, pad viền đen nếu cần),
     * đồng bộ fps=30 và resample âm thanh về 44.1kHz Stereo.
     */
    public ConcatResult concatWithFilter(List<File> clips, File output, List<String> inputPaths, String outputPath, long startTime) {
        return concatWithFilter(clips, output, inputPaths, outputPath, startTime, false);
    }

    public ConcatResult concatWithFilter(List<File> clips, File output, List<String> inputPaths, String outputPath,
                                         long startTime, boolean applyWatermark) {
        return concatWithFilter(clips, output, inputPaths, outputPath, startTime, applyWatermark, 0);
    }

    /**
     * @param contentSeconds tổng độ dài các clip để đặt ngưỡng chờ; ≤ 0 thì tự đo
     */
    public ConcatResult concatWithFilter(List<File> clips, File output, List<String> inputPaths, String outputPath,
                                         long startTime, boolean applyWatermark, double contentSeconds) {
        String preferredEncoder = EncoderSupport.resolve(videoProps);
        List<String> encodersToTry = EncoderSupport.NVENC.equals(preferredEncoder)
            ? List.of(EncoderSupport.NVENC, EncoderSupport.LIBX264)
            : List.of(EncoderSupport.LIBX264);

        double totalSeconds = contentSeconds > 0 ? contentSeconds : probeContentSeconds(clips);

        ConcatResult lastFailure = null;
        for (String encoder : encodersToTry) {
            try {
                List<String> command = buildCommandFilterWithEncoder(clips, output, applyWatermark, encoder);
                log.info("Bắt đầu ghép {} clip bằng Safe Concat Filter (encoder={}) -> {}",
                    clips.size(), encoder, output.getName());

                ProcessBuilder pb = new ProcessBuilder(command);
                Process process = pb.start();

                CompletableFuture<String> stderrFuture = StreamUtil.readStreamAsync(process.getErrorStream());
                StreamUtil.readStreamAsync(process.getInputStream());

                // Ngưỡng theo độ dài và theo encoder: NVENC nhanh gấp ~16 lần thời gian
                // thực, libx264 chỉ ~1 lần nên cần dư lớn hơn nhiều.
                int timeoutSec = resolveTimeoutSeconds(
                        totalSeconds, videoProps.getCutTimeoutSeconds(), EncoderSupport.NVENC.equals(encoder));
                boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);

                long executionTimeMs = System.currentTimeMillis() - startTime;

                if (!finished) {
                    process.destroyForcibly();
                    log.error("Ghép video bằng filter bị timeout sau {} giây", timeoutSec);
                    deletePartialOutput(output);
                    return ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                        ErrorCode.TIMEOUT, ErrorCode.TIMEOUT.getDescription());
                }

                String stderr = stderrFuture.get(2, TimeUnit.SECONDS);
                int exitCode = process.exitValue();

                if (exitCode != 0 || !output.exists() || output.length() == 0) {
                    String detail = (stderr != null && !stderr.isBlank()) ? stderr.trim() : "Exit code: " + exitCode;
                    log.warn("FFmpeg concat filter thất bại (encoder={}, exit code: {}) - {}", encoder, exitCode, detail);
                    deletePartialOutput(output);
                    lastFailure = ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                        ErrorCode.CUT_FAILED, "FFmpeg filter lỗi (code " + exitCode + "): " + detail);
                    continue;
                }

                long outputSize = output.length();
                log.info("Ghép video thành công bằng Concat Filter (encoder={}): {} ({} bytes, {} ms)",
                    encoder, output.getName(), outputSize, executionTimeMs);
                return ConcatResult.success(inputPaths, outputPath, executionTimeMs, outputSize);

            } catch (IOException e) {
                long executionTimeMs = System.currentTimeMillis() - startTime;
                log.error("Không thể khởi chạy ffmpeg filter (encoder={}): {}", encoder, e.getMessage());
                deletePartialOutput(output);
                lastFailure = ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                    ErrorCode.PROCESS_EXECUTION_FAILED, "Không thể khởi chạy ffmpeg: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                long executionTimeMs = System.currentTimeMillis() - startTime;
                deletePartialOutput(output);
                return ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                    ErrorCode.UNKNOWN_ERROR, "Tiến trình bị gián đoạn: " + e.getMessage());
            } catch (Exception e) {
                long executionTimeMs = System.currentTimeMillis() - startTime;
                log.error("Lỗi không xác định khi ghép video (encoder={}): {}", encoder, e.getMessage());
                deletePartialOutput(output);
                lastFailure = ConcatResult.failure(inputPaths, outputPath, executionTimeMs,
                    ErrorCode.UNKNOWN_ERROR, "Lỗi không xác định: " + e.getMessage());
            }
        }
        return lastFailure != null ? lastFailure
            : ConcatResult.failure(inputPaths, outputPath, System.currentTimeMillis() - startTime,
                ErrorCode.UNKNOWN_ERROR, "Không thể ghép video");
    }

    /**
     * Xây dựng câu lệnh FFmpeg Concat Filter để chuẩn hóa và ghép các video khác thông số.
     */
    List<String> buildCommandFilter(List<File> clips, File output) {
        return buildCommandFilter(clips, output, false);
    }

    List<String> buildCommandFilter(List<File> clips, File output, boolean applyWatermark) {
        return buildCommandFilterWithEncoder(clips, output, applyWatermark, EncoderSupport.resolve(videoProps));
    }

    private List<String> buildCommandFilterWithEncoder(List<File> clips, File output,
                                                       boolean applyWatermark, String encoder) {
        List<String> cmd = new ArrayList<>();
        cmd.add(videoProps.getFfmpegPath());
        cmd.add("-y");

        for (File clip : clips) {
            cmd.add("-i");
            cmd.add(clip.getAbsolutePath());
        }

        VideoWatermark.OverlaySpec wmSpec = applyWatermark ? VideoWatermark.resolveSpec(1920, 1080) : null;
        if (wmSpec != null) {
            cmd.add("-i");
            cmd.add(wmSpec.watermarkFile().toAbsolutePath().toString());
        }

        StringBuilder filter = new StringBuilder();
        int n = clips.size();
        for (int i = 0; i < n; i++) {
            filter.append(String.format(
                "[%d:v]scale=1920:1080:force_original_aspect_ratio=decrease,pad=1920:1080:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30[v%d];",
                i, i
            ));
            filter.append(String.format(
                "[%d:a]aformat=sample_rates=44100:channel_layouts=stereo[a%d];",
                i, i
            ));
        }

        for (int i = 0; i < n; i++) {
            filter.append(String.format("[v%d][a%d]", i, i));
        }
        if (wmSpec != null) {
            filter.append(String.format(
                "concat=n=%d:v=1:a=1[vcat][a];[%d:v]scale=-1:%d:flags=lanczos[wm];[vcat][wm]overlay=%d:%d:format=auto[v]",
                n, n, wmSpec.wmHeight(), wmSpec.padding(), wmSpec.padding()
            ));
        } else {
            filter.append(String.format("concat=n=%d:v=1:a=1[v][a]", n));
        }

        cmd.add("-filter_complex");
        cmd.add(filter.toString());
        cmd.add("-map");
        cmd.add("[v]");
        cmd.add("-map");
        cmd.add("[a]");
        cmd.add("-c:v");
        cmd.add(encoder);
        if (EncoderSupport.NVENC.equals(encoder)) {
            cmd.add("-preset");
            cmd.add(videoProps.getNvencPreset());
            cmd.add("-rc");
            cmd.add("vbr");
            cmd.add("-cq");
            cmd.add(String.valueOf(videoProps.getNvencCq()));
            cmd.add("-b:v");
            cmd.add("0");
        } else {
            cmd.add("-preset");
            cmd.add("fast");
            cmd.add("-crf");
            cmd.add("22");
        }
        cmd.add("-pix_fmt");
        cmd.add("yuv420p");
        cmd.add("-c:a");
        cmd.add("aac");
        cmd.add("-movflags");
        cmd.add("+faststart");
        cmd.add(output.getAbsolutePath());

        return cmd;
    }

    /**
     * Sinh nội dung filelist.txt theo chuẩn FFmpeg concat demuxer.
     * Mỗi dòng có dạng: {@code file '/absolute/forward/slash/path.mp4'}
     *
     * <p>Package-private để test kiểm tra trực tiếp.
     */
    String buildFileList(List<File> clips) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < clips.size(); i++) {
            // Dùng forward slash để FFmpeg trên Windows không bị lỗi parse path
            String path = clips.get(i).getAbsolutePath().replace('\\', '/');
            sb.append("file '").append(path).append("'");
            if (i < clips.size() - 1) {
                sb.append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    /**
     * Xây dựng lệnh FFmpeg concat.
     * {@code ffmpeg -y -f concat -safe 0 -i <filelist> -c copy <output>}
     *
     * <p>Package-private để test kiểm tra trực tiếp.
     */
    List<String> buildCommand(File fileList, File output) {
        return List.of(
            videoProps.getFfmpegPath(),
            "-y",
            "-f", "concat",
            "-safe", "0",
            "-i", fileList.getAbsolutePath(),
            "-c", "copy",
            output.getAbsolutePath()
        );
    }

    /**
     * Kiểm tra clip có đọc được không (đủ moov atom, có thời lượng).
     * Clip bị dừng giữa chừng khi cắt sẽ không có moov atom và làm hỏng cả bước ghép.
     */
    boolean isClipReadable(File clip) {
        if (clip == null || !clip.isFile() || clip.length() == 0) {
            return false;
        }
        try {
            Process p = new ProcessBuilder(
                videoProps.getFfprobePath(), "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=nw=1:nk=1",
                clip.getAbsolutePath()).start();
            CompletableFuture<String> out = StreamUtil.readStreamAsync(p.getInputStream());
            StreamUtil.readStreamAsync(p.getErrorStream());
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            if (p.exitValue() != 0) {
                return false;
            }
            String duration = out.get(2, TimeUnit.SECONDS);
            return duration != null && !duration.isBlank() && Double.parseDouble(duration.trim()) > 0;
        } catch (Exception e) {
            log.debug("Không kiểm tra được clip {}: {}", clip.getName(), e.getMessage());
            return false;
        }
    }

    private List<String> toStringPaths(List<File> clips) {
        if (clips == null) return List.of();
        List<String> paths = new ArrayList<>();
        for (File f : clips) {
            paths.add(f != null ? f.getAbsolutePath() : "null");
        }
        return paths;
    }
}

