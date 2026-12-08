package com.autocut.audit;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * F08 FR-3: không được ghi mật khẩu / token / khoá API / số điện thoại vào metadata.
 *
 * <p>Test thuần, không cần Spring: hàm che là logic thuần nên đây là chỗ rẻ nhất
 * để khoá hành vi.
 */
class AuditMaskingTest {

    @Test
    @DisplayName("Che các khoá bị cấm, giữ nguyên các khoá hợp lệ")
    void masksForbiddenKeys() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("provider", "gemini");
        raw.put("keyHint", "AIza...9f2c");
        raw.put("password", "MatKhau123!");
        raw.put("apiKey", "AIzaSyD-abcdef");
        raw.put("token", "eyJhbGciOi...");
        raw.put("phone", "0912345678");
        raw.put("secret", "s3cr3t");
        raw.put("fileName", "bai5_oop.mp4");

        Map<String, Object> masked = AuditService.maskForLog(raw);

        Assertions.assertEquals("gemini", masked.get("provider"), "Khoá hợp lệ phải giữ nguyên");
        Assertions.assertEquals("AIza...9f2c", masked.get("keyHint"), "keyHint được phép hiện");
        Assertions.assertEquals("bai5_oop.mp4", masked.get("fileName"));

        for (String forbidden : new String[]{"password", "apiKey", "token", "phone", "secret"}) {
            Assertions.assertEquals(AuditService.MASKED, masked.get(forbidden),
                    "Khoá '" + forbidden + "' phải bị che, không được ghi giá trị thật");
        }
    }

    @Test
    @DisplayName("Che không phân biệt hoa thường và tên khoá có tiền tố/hậu tố")
    void masksCaseInsensitiveAndPartialNames() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("PASSWORD", "x");
        raw.put("userPasswordHash", "y");
        raw.put("refresh_token", "z");
        raw.put("api_key_v2", "k");

        Map<String, Object> masked = AuditService.maskForLog(raw);

        Assertions.assertEquals(AuditService.MASKED, masked.get("PASSWORD"));
        Assertions.assertEquals(AuditService.MASKED, masked.get("userPasswordHash"));
        Assertions.assertEquals(AuditService.MASKED, masked.get("refresh_token"));
        Assertions.assertEquals(AuditService.MASKED, masked.get("api_key_v2"));
    }

    @Test
    @DisplayName("Metadata null hoặc rỗng không làm nổ")
    void handlesNullAndEmpty() {
        Assertions.assertTrue(AuditService.maskForLog(null).isEmpty());
        Assertions.assertTrue(AuditService.maskForLog(Map.of()).isEmpty());
    }
}
