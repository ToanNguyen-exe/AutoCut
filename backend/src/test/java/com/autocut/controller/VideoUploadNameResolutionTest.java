package com.autocut.controller;

import com.autocut.repository.VideoRepository;
import com.autocut.service.CacheService;
import com.autocut.service.CloudflareR2Service;
import com.autocut.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tra video đã tải lên theo tên hiển thị.
 *
 * <p>Tệp trên đĩa là {@code <sha256>_<tên gốc>} còn {@code /api/video/list} trả
 * {@code fileName} là tên gốc. Trước đây {@code /peaks} và render tra thẳng
 * {@code uploads/<tên>} nên không thấy video vừa tải: peaks trả 404, render
 * lặng lẽ xuất video mẫu.
 */
class VideoUploadNameResolutionTest {

    private Path uploads;
    private Path input;
    private Path output;
    private VideoController controller;

    @BeforeEach
    void setUp() throws Exception {
        Path root = Files.createTempDirectory("autocut-uploads");
        uploads = Files.createDirectories(root.resolve("uploads"));
        input = Files.createDirectories(root.resolve("input"));
        output = Files.createDirectories(root.resolve("output"));

        ConfigService configService = new ConfigService() {
            @Override
            public String getEnv(String key, String defaultValue) {
                return switch (key) {
                    case "STORAGE_UPLOADS_DIR" -> uploads.toString();
                    case "STORAGE_INPUT_DIR" -> input.toString();
                    case "STORAGE_OUTPUT_DIR" -> output.toString();
                    default -> defaultValue;
                };
            }
        };

        controller = new VideoController(
                new CacheService(),
                configService,
                Mockito.mock(CloudflareR2Service.class),
                Mockito.mock(VideoRepository.class));
    }

    @Test
    @DisplayName("Tên gốc khớp tệp có tiền tố sha256 trong uploads")
    void timTheoTenGocKhiTepCoTienToHash() throws Exception {
        String hash = "a3b3cb5804d17bf485baa6c157905f4e9fafb8810973759bea40e02d2ff97e58";
        Path stored = uploads.resolve(hash + "_qa5s.mp4");
        Files.writeString(stored, "x");

        assertEquals(stored, controller.findUploadedVideo("qa5s.mp4"),
                "Phải tìm ra tệp '<hash>_qa5s.mp4' khi client gửi 'qa5s.mp4'");
    }

    @Test
    @DisplayName("Tên khớp chính xác trong uploads vẫn hoạt động")
    void timTheoTenChinhXac() throws Exception {
        Path stored = uploads.resolve("bai_giang.mp4");
        Files.writeString(stored, "x");

        assertEquals(stored, controller.findUploadedVideo("bai_giang.mp4"));
    }

    @Test
    @DisplayName("Tên không có tệp nào thì trả null, không đoán bừa")
    void tenKhongTonTaiTraNull() {
        assertNull(controller.findUploadedVideo("khong_he_ton_tai.mp4"));
        assertNull(controller.findUploadedVideo(null));
        assertNull(controller.findUploadedVideo("   "));
    }

    @Test
    @DisplayName("Tên chứa đường dẫn thoát thư mục thì bị chặn")
    void chanDuongDanThoatThuMuc() {
        assertNull(controller.findUploadedVideo("../../etc/passwd"));
        assertNull(controller.findUploadedVideo("C:/Windows/win.ini"));
    }
}
