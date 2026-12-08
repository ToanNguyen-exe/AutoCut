package com.autocut.controller;

import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.service.AnalyzeProgressService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/**
 * Controller riêng cho kênh SSE theo dõi tiến độ phân tích AI (tách khỏi {@link VideoController}
 * theo quy ước trong {@code docs/specs/README.md}).
 *
 * <p>Kiểm tra quyền sở hữu theo F02 / AD-2: chỉ chủ sở hữu phiên phân tích (hoặc {@code ADMIN})
 * mới xem được luồng tiến độ; mọi trường hợp khác trả 404 {@code PROGRESS_NOT_FOUND}.
 * Trình duyệt {@code EventSource} xác thực qua vé ngắn hạn {@code ?ticket=} (AD-4, {@code purpose=SSE}).
 */
@RestController
@RequestMapping("/api/video/analyze-progress")
public class AnalyzeProgressController {

    private final AnalyzeProgressService analyzeProgressService;

    public AnalyzeProgressController(AnalyzeProgressService analyzeProgressService) {
        this.analyzeProgressService = analyzeProgressService;
    }

    /**
     * Không cố định {@code produces = TEXT_EVENT_STREAM_VALUE} trên annotation để các lỗi 400/404/503
     * vẫn trả JSON sạch ngay cả khi {@code EventSource} gửi header {@code Accept: text/event-stream};
     * khi thành công, giá trị trả về {@link SseEmitter} tự thiết lập {@code Content-Type: text/event-stream}.
     */
    @GetMapping("/{progressId}/stream")
    public SseEmitter streamAnalyzeProgress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("progressId") String progressId,
            HttpServletResponse response) {
        SseEmitter emitter = analyzeProgressService.openAuthorizedStream(progressId, principal);
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return emitter;
    }

    @ExceptionHandler(AuthException.class)
    public ResponseEntity<Map<String, Object>> handleAuthException(AuthException ex) {
        return ResponseEntity.status(ex.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "error", Map.of(
                                "code", ex.getCode(),
                                "message", ex.getMessage(),
                                "details", ex.getDetails()
                        )
                ));
    }
}
