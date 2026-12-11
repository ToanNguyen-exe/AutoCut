package com.autocut.video;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;

/**
 * Shared F44 brand watermark resolver and FFmpeg overlay filter builder.
 *
 * <p>Follows the F44 spec: top-left overlay with {@code 6% * H} logo height and
 * {@code 1.5% * H} padding, selecting the full landscape badge for 16:9/square
 * video and the compact square mark for portrait video, always preserving alpha
 * blending via {@code overlay=...:format=auto}.
 */
public final class VideoWatermark {

    private static final Logger log = LoggerFactory.getLogger(VideoWatermark.class);

    public static final String BADGE_RESOURCE = "/watermark/autocut-badge-alpha.png";
    public static final String MARK_RESOURCE = "/watermark/autocut-mark-alpha.png";

    private static final int DEFAULT_WIDTH = 1920;
    private static final int DEFAULT_HEIGHT = 1080;
    private static final int PROBE_TIMEOUT_SECONDS = 10;

    private VideoWatermark() {}

    /**
     * Resolved watermark overlay parameters for a target video frame size.
     */
    public record OverlaySpec(Path watermarkFile, int wmHeight, int padding, boolean portrait) {}

    public static boolean isPortrait(int width, int height) {
        return width > 0 && height > 0 && height > width;
    }

    public static int computeWmHeight(int videoHeight) {
        int h = videoHeight > 0 ? videoHeight : DEFAULT_HEIGHT;
        return Math.max(16, (int) Math.round(h * 0.06));
    }

    public static int computePadding(int videoHeight) {
        int h = videoHeight > 0 ? videoHeight : DEFAULT_HEIGHT;
        return Math.max(4, (int) Math.round(h * 0.015));
    }

    /**
     * Resolves overlay PNG file and pixel metrics from known video dimensions.
     */
    public static OverlaySpec resolveSpec(int width, int height) {
        boolean portrait = isPortrait(width, height);
        String resource = portrait ? MARK_RESOURCE : BADGE_RESOURCE;
        Path pngPath = ensureExtracted(resource);
        return new OverlaySpec(pngPath, computeWmHeight(height), computePadding(height), portrait);
    }

    /**
     * Probes video width/height via ffprobe and falls back cleanly to 1920x1080 if unavailable.
     */
    public static OverlaySpec resolveForVideo(VideoProps props, String inputSource) {
        int[] dims = probeDimensions(props, inputSource);
        return resolveSpec(dims[0], dims[1]);
    }

    /**
     * Builds the single-pass {@code -filter_complex} expression for {@link VideoCutter}.
     */
    public static String buildSingleOverlayFilter(OverlaySpec spec) {
        return String.format(
                "[1:v]scale=-1:%d:flags=lanczos[wm];[0:v][wm]overlay=%d:%d:format=auto[vout]",
                spec.wmHeight(),
                spec.padding(),
                spec.padding()
        );
    }

    static int[] probeDimensions(VideoProps props, String inputSource) {
        if (props == null || props.getFfprobePath() == null || props.getFfprobePath().isBlank()
                || inputSource == null || inputSource.isBlank()) {
            return new int[]{DEFAULT_WIDTH, DEFAULT_HEIGHT};
        }
        int timeoutSec = Math.min(Math.max(1, props.getTimeoutSeconds()), PROBE_TIMEOUT_SECONDS);
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    props.getFfprobePath(),
                    "-v", "error",
                    "-select_streams", "v:0",
                    "-show_entries", "stream=width,height",
                    "-of", "csv=p=0:s=x",
                    inputSource
            );
            pb.redirectErrorStream(true);
            process = pb.start();
            byte[] raw = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new int[]{DEFAULT_WIDTH, DEFAULT_HEIGHT};
            }
            if (process.exitValue() == 0) {
                String out = new String(raw, StandardCharsets.UTF_8).trim();
                for (String line : out.split("\\R")) {
                    int xIdx = line.indexOf('x');
                    if (xIdx > 0 && xIdx + 1 < line.length()) {
                        int w = Integer.parseInt(line.substring(0, xIdx).trim());
                        int h = Integer.parseInt(line.substring(xIdx + 1).trim());
                        if (w > 0 && h > 0) {
                            return new int[]{w, h};
                        }
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("ffprobe dimensions fallback 1920x1080 for {}: {}", inputSource, e.getMessage());
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return new int[]{DEFAULT_WIDTH, DEFAULT_HEIGHT};
    }

    private static synchronized Path ensureExtracted(String resourcePath) {
        String fileName = Paths.get(resourcePath).getFileName().toString();
        Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), "autocut-watermark");
        Path target = cacheDir.resolve(fileName);
        try {
            if (Files.isRegularFile(target) && Files.size(target) > 0L) {
                return target;
            }
            Files.createDirectories(cacheDir);
            try (InputStream in = VideoWatermark.class.getResourceAsStream(resourcePath)) {
                if (in == null) {
                    throw new IllegalStateException("Missing classpath watermark resource: " + resourcePath);
                }
                Path tmp = Files.createTempFile(cacheDir, fileName + ".", ".tmp");
                try {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                    try {
                        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException ignored) {
                        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } finally {
                    Files.deleteIfExists(tmp);
                }
            }
            return target;
        } catch (IOException e) {
            throw new IllegalStateException("Failed preparing watermark image: " + resourcePath, e);
        }
    }
}
