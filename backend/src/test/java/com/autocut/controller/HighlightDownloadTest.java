package com.autocut.controller;

import com.autocut.auth.AccessService;
import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.Permission;
import com.autocut.service.HighlightService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Endpoint tải Highlight Reel.
 *
 * <p>Trước đây export chỉ ghi tệp trên server và trả đường dẫn tuyệt đối — người
 * dùng không có đường nào lấy tệp ra. Bộ test này giữ đúng hai điều: phải có quyền
 * xem video, và tệp trả về đúng nội dung.
 */
@ExtendWith(MockitoExtension.class)
class HighlightDownloadTest {

    @Mock private AccessService accessService;
    @Mock private HighlightService highlightService;

    @InjectMocks private HighlightController controller;

    private static AuthPrincipal user(long id) {
        return new AuthPrincipal(id, "u" + id + "@x.vn", "INSTRUCTOR", false, "");
    }

    @Test
    void downloadRequiresViewPermission() {
        AuthPrincipal stranger = user(999L);
        doThrow(new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video"))
                .when(accessService).require(stranger, 42L, Permission.VIEW);

        AuthException ex = Assertions.assertThrows(
                AuthException.class,
                () -> controller.downloadExport(stranger, 42L, "highlight_reel.mp4")
        );

        Assertions.assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        verifyNoInteractions(highlightService);
    }

    @Test
    void downloadReturnsFileBody(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("highlight_reel.mp4");
        Files.write(file, new byte[]{1, 2, 3, 4});

        when(highlightService.resolveExportFile(eq(42L), any()))
                .thenReturn(file);

        ResponseEntity<?> res = controller.downloadExport(user(7L), 42L, "highlight_reel.mp4");

        Assertions.assertEquals(HttpStatus.OK, res.getStatusCode());
        Assertions.assertNotNull(res.getBody());
        Assertions.assertEquals(4L, res.getHeaders().getContentLength());
        Assertions.assertTrue(
                String.valueOf(res.getHeaders().getContentDisposition()).contains("highlight_reel.mp4"),
                "Phải đặt tên tệp tải về");
    }

    @Test
    void downloadFailsWhenNoExportYet() {
        when(highlightService.resolveExportFile(eq(42L), any()))
                .thenThrow(new HighlightService.HighlightApiException(
                        HttpStatus.NOT_FOUND, "HIGHLIGHT_EXPORT_NOT_FOUND", "Chưa có tệp"));

        HighlightService.HighlightApiException ex = Assertions.assertThrows(
                HighlightService.HighlightApiException.class,
                () -> controller.downloadExport(user(7L), 42L, null)
        );

        Assertions.assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
    }
}
