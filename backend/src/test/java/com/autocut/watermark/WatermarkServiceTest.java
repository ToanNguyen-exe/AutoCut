package com.autocut.watermark;

import com.autocut.auth.AuthPrincipal;
import com.autocut.plan.PlanService;
import com.autocut.video.VideoProps;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * F44 — quyết định chèn logo và dựng chuỗi filter.
 *
 * <p>Phần dễ sai nhất là chuỗi filter: dùng {@code ih} thay vì số pixel tuyệt đối
 * sẽ cho logo bé tí, và thiếu {@code format=auto} thì vùng trong suốt thành đen.
 * Hai lỗi đó không làm lệnh FFmpeg thất bại, nên phải khẳng định bằng chuỗi cụ thể.
 */
class WatermarkServiceTest {

    private PlanService planService;
    private WatermarkService service;

    @BeforeEach
    void setUp() {
        planService = Mockito.mock(PlanService.class);
        service = new WatermarkService(planService, new VideoProps());
    }

    @Test
    @DisplayName("filterChain dung so pixel tuyet doi, KHONG dung 'ih' (ih la chieu cao file logo)")
    void filterChainUsesAbsolutePixels() {
        String filter = service.filterChain(1600);

        assertEquals("[1:v]scale=-1:96:flags=lanczos[wm];[0:v][wm]overlay=24:24:format=auto", filter);
        assertFalse(filter.contains("ih"), "Không được dùng ih: nó là chiều cao của ảnh logo, không phải video");
    }

    @Test
    @DisplayName("filterChain co format=auto, thieu no thi vung trong suot cua PNG thanh den")
    void filterChainHasFormatAuto() {
        assertTrue(service.filterChain(1080).contains("format=auto"));
    }

    @Test
    @DisplayName("filterChain co gian theo chieu cao: 1080p ra 65px, 720p ra 43px")
    void filterChainScalesWithHeight() {
        assertTrue(service.filterChain(1080).contains("scale=-1:65"));
        assertTrue(service.filterChain(720).contains("scale=-1:43"));
    }

    @Test
    @DisplayName("Chieu cao qua nho van ra le va logo hop le, khong ra so am")
    void filterChainClampsTinyHeight() {
        String filter = service.filterChain(1);
        assertTrue(filter.contains("scale=-1:24"), "Logo tối thiểu 24px: " + filter);
        assertTrue(filter.contains("overlay=4:4"), "Lề tối thiểu 4px: " + filter);
    }

    @Test
    @DisplayName("specFor(false, ...) tra null: goi tra tien khong bi chen logo")
    void specForNotRequiredReturnsNull() {
        assertNull(service.specFor(false, "video.mp4"));
        Mockito.verifyNoInteractions(planService);
    }

    @Test
    @DisplayName("specFor(true, ...) khi chua co logo phai NEM, khong lang le tra null")
    void specForRequiredWithoutLogoThrows() {
        // setUp không gọi extractLogo() nên logoFile còn null.
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> service.specFor(true, "video.mp4"));
        assertTrue(ex.getMessage().contains("logo"));
    }

    @Test
    @DisplayName("Sau khi trich logo, specFor(true) tra spec co filter dung va file ton tai")
    void specForAfterExtractReturnsUsableSpec() {
        service.extractLogo();

        WatermarkSpec spec = service.specFor(true, "khong_ton_tai.mp4");

        assertNotNull(spec);
        assertTrue(Files.exists(spec.logoFile()), "File logo phải tồn tại trên đĩa");
        // Không probe được video -> rơi về chiều cao mặc định 1080 -> logo 65px
        assertTrue(spec.filter().contains("scale=-1:65"), spec.filter());
    }

    @Test
    @DisplayName("isRequired doc dung co tu PlanService, khong tu doan theo goi")
    void isRequiredDelegatesToPlanService() {
        AuthPrincipal principal = Mockito.mock(AuthPrincipal.class);

        Mockito.when(planService.requiresWatermark(principal)).thenReturn(true);
        assertTrue(service.isRequired(principal));

        Mockito.when(planService.requiresWatermark(principal)).thenReturn(false);
        assertFalse(service.isRequired(principal));

        Mockito.verify(planService, Mockito.times(2)).requiresWatermark(principal);
    }

    @Test
    @DisplayName("Logo trich ra nam ngoai thu muc lam viec, khong ghi vao repo")
    void logoExtractedOutsideProject() {
        service.extractLogo();
        Path logo = service.specFor(true, null).logoFile();

        assertTrue(logo.isAbsolute());
        assertFalse(logo.toAbsolutePath().toString().contains("src/main/resources"),
                "Không được giải nén vào thư mục nguồn: " + logo);
    }
}
