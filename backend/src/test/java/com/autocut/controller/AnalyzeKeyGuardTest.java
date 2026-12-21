package com.autocut.controller;

import com.autocut.ai.AiKeyService;
import com.autocut.auth.AuthPrincipal;
import com.autocut.repository.VideoRepository;
import com.autocut.service.CacheService;
import com.autocut.service.CloudflareR2Service;
import com.autocut.service.ConfigService;
import com.autocut.video.VideoCutter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Chưa cấu hình khoá AI thì {@code /analyze} phải nói đúng bệnh.
 *
 * <p>Trước đây người dùng nhận 502 {@code AI_PIPELINE_FAILED} kèm gợi ý
 * "kiểm tra PYTHON_EXE hoặc thư mục backend/.venv" — trong khi nguyên nhân thật
 * là chưa có khoá Gemini/Groq. Chặn sớm bằng 400 để thông điệp khớp việc cần làm.
 */
class AnalyzeKeyGuardTest {

    private static final AuthPrincipal PRINCIPAL =
            new AuthPrincipal(1L, "test@autocut.ai", "ADMIN", false, "jti-analyze-guard");

    private VideoController controllerWithKey(boolean hasKey) {
        AiKeyService aiKeys = mock(AiKeyService.class);
        when(aiKeys.resolveKey("gemini")).thenReturn(hasKey ? Optional.of("test-key") : Optional.empty());
        when(aiKeys.resolveKey("groq")).thenReturn(Optional.empty());

        return new VideoController(
                mock(CacheService.class),
                mock(ConfigService.class),
                mock(CloudflareR2Service.class),
                mock(VideoRepository.class),
                mock(VideoCutter.class),
                null, null, null, null, null,
                aiKeys);
    }

    private Map<String, Object> payload() {
        Map<String, Object> body = new HashMap<>();
        body.put("videoName", "bai_giang.mp4");
        body.put("duration", 10.0);
        // Có hash để bỏ qua bước dò video trong DB (accessService không được nối).
        body.put("hash", "deadbeef");
        return body;
    }

    @Test
    @DisplayName("Chưa có khoá Gemini/Groq: /analyze trả 400 AI_KEY_NOT_CONFIGURED, không phải 502")
    void analyzeTraLoi400KhiChuaCoKhoaAi() {
        VideoController controller = controllerWithKey(false);

        ResponseEntity<?> res = controller.analyzeVideo(PRINCIPAL, payload());

        assertEquals(400, res.getStatusCode().value(), "Phải là 400 vì thiếu khoá: " + res.getBody());
        Map<?, ?> body = (Map<?, ?>) res.getBody();
        assertNotNull(body);
        assertEquals("AI_KEY_NOT_CONFIGURED", body.get("error"));
        String message = String.valueOf(body.get("message"));
        assertEquals(true, message.toLowerCase().contains("khoá"),
                "Thông điệp phải nói về khoá API: " + message);
    }
}
