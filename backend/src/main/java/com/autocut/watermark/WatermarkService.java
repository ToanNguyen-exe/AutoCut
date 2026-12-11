package com.autocut.watermark;

import com.autocut.auth.AuthPrincipal;
import com.autocut.plan.PlanService;
import com.autocut.video.StreamUtil;
import com.autocut.video.VideoProps;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Quyết định và dựng cấu hình chèn logo bản quyền (F44).
 *
 * <p>Đây là nơi DUY NHẤT đọc {@code plans.watermark_enabled}. Các lớp cắt/ghép video
 * chỉ nhận {@link WatermarkSpec} hoặc {@code null} — không tự quyết định theo gói,
 * vì nếu quyết định rải rác thì chắc chắn có đường xuất quên và đường đó thành lỗ hổng.
 *
 * <h2>Fail-closed</h2>
 * Logo là quyền lợi của gói trả tiền: nếu cần chèn mà không chèn được thì phải
 * <b>từ chối xuất</b>, không được lặng lẽ trả video sạch. Vì vậy logo được trích ra
 * đĩa ngay lúc khởi động ({@link PostConstruct}); thiếu logo là lỗi build, phát hiện
 * trước khi có người dùng nào tải file.
 */
@Service
public class WatermarkService {

    private static final Logger log = LoggerFactory.getLogger(WatermarkService.class);

    /** Tài nguyên trong jar — FFmpeg không đọc được đường dẫn bên trong jar. */
    private static final String LOGO_RESOURCE = "watermark/autocut-badge-alpha.png";

    /** Tỉ lệ chiều cao logo so với chiều cao video. Đã đo thực tế: 6% đọc rõ, không chiếm khung. */
    private static final double LOGO_SCALE = 0.06;
    /** Lề so với chiều cao video. */
    private static final double MARGIN_SCALE = 0.015;
    /** Chiều cao dùng khi ffprobe không đọc được — nghiêng về logo nhỏ, không phá hình. */
    private static final int FALLBACK_HEIGHT = 1080;

    private final PlanService planService;
    private final VideoProps videoProps;

    private volatile Path logoFile;

    public WatermarkService(PlanService planService, VideoProps videoProps) {
        this.planService = planService;
        this.videoProps = videoProps;
    }

    /**
     * Trích logo ra đĩa tạm ngay khi khởi động.
     *
     * <p>Không làm lazy: nếu để lần xuất đầu tiên mới trích, một lỗi đóng gói sẽ hiện
     * ra dưới dạng "xuất video thất bại" của người dùng chứ không phải lỗi khởi động.
     */
    @PostConstruct
    void extractLogo() {
        ClassPathResource resource = new ClassPathResource(LOGO_RESOURCE);
        if (!resource.exists()) {
            log.error("Không tìm thấy logo watermark ở classpath:{} — mọi lượt xuất của gói "
                    + "cần watermark sẽ bị từ chối", LOGO_RESOURCE);
            return;
        }
        try {
            Path dir = Files.createTempDirectory("autocut-wm-");
            Path target = dir.resolve("logo.png");
            try (InputStream in = resource.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            dir.toFile().deleteOnExit();
            target.toFile().deleteOnExit();
            this.logoFile = target;
            log.info("Đã trích logo watermark: {} ({} bytes)", target, Files.size(target));
        } catch (IOException e) {
            log.error("Không trích được logo watermark ra đĩa: {}", e.getMessage());
        }
    }

    /** Có phải chèn logo cho người gọi này không. */
    public boolean isRequired(AuthPrincipal principal) {
        return planService.requiresWatermark(principal);
    }

    /**
     * Cấu hình chèn logo cho một video, hoặc {@code null} nếu không cần.
     *
     * @throws IllegalStateException khi cần chèn nhưng logo không khả dụng — nơi gọi
     *                               phải trả lỗi cho người dùng, KHÔNG xuất file sạch.
     */
    public WatermarkSpec specFor(AuthPrincipal principal, String videoSource) {
        return specFor(isRequired(principal), videoSource);
    }

    /**
     * Như trên nhưng nhận quyết định đã tính sẵn.
     *
     * <p>Dùng cho luồng async: quyết định theo gói được chốt ở request thread (nơi có
     * {@code SecurityContext} và transaction), còn luồng nền chỉ dựng spec từ nguồn
     * video đã phân giải — luồng nền không đọc lại được principal.
     */
    public WatermarkSpec specFor(boolean required, String videoSource) {
        if (!required) {
            return null;
        }
        Path logo = logoFile;
        if (logo == null || !Files.exists(logo)) {
            throw new IllegalStateException(
                    "Cần chèn logo bản quyền nhưng tài nguyên logo không khả dụng");
        }
        return new WatermarkSpec(logo, filterChain(probeHeight(videoSource)));
    }

    /**
     * Chuỗi {@code filter_complex} đặt logo góc trái trên.
     *
     * <p>Dùng số pixel tuyệt đối tính từ chiều cao video, KHÔNG dùng {@code ih}:
     * trong chuỗi filter của input thứ hai, {@code ih} là chiều cao của chính file logo
     * (256px), nên {@code scale=-1:ih*0.06} cho ra logo 15px thay vì 96px.
     */
    String filterChain(int videoHeight) {
        int height = Math.max(24, (int) Math.round(videoHeight * LOGO_SCALE));
        int margin = Math.max(4, (int) Math.round(videoHeight * MARGIN_SCALE));
        return String.format(Locale.US,
                "[1:v]scale=-1:%d:flags=lanczos[wm];[0:v][wm]overlay=%d:%d:format=auto",
                height, margin, margin);
    }

    /** Chiều cao video bằng ffprobe; lỗi thì dùng {@link #FALLBACK_HEIGHT}. */
    int probeHeight(String videoSource) {
        if (videoSource == null || videoSource.isBlank()) {
            return FALLBACK_HEIGHT;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    videoProps.getFfprobePath(),
                    "-v", "error",
                    "-select_streams", "v:0",
                    "-show_entries", "stream=height",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    videoSource
            );
            Process process = pb.start();
            CompletableFuture<String> out = StreamUtil.readStreamAsync(process.getInputStream());
            int timeout = videoProps.getTimeoutSeconds() > 0 ? videoProps.getTimeoutSeconds() : 15;
            if (process.waitFor(timeout, TimeUnit.SECONDS) && process.exitValue() == 0) {
                String text = out.get(1, TimeUnit.SECONDS);
                if (text != null && !text.isBlank()) {
                    int parsed = Integer.parseInt(text.trim().split("\\R")[0]);
                    if (parsed > 0) {
                        return parsed;
                    }
                }
            } else {
                process.destroyForcibly();
            }
            log.warn("ffprobe không trả chiều cao cho {} — dùng {}", videoSource, FALLBACK_HEIGHT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Bị ngắt khi đo chiều cao video — dùng {}", FALLBACK_HEIGHT);
        } catch (Exception e) {
            log.warn("Không đo được chiều cao video {}: {} — dùng {}",
                    videoSource, e.getMessage(), FALLBACK_HEIGHT);
        }
        return FALLBACK_HEIGHT;
    }
}
