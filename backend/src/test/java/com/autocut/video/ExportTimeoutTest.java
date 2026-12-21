package com.autocut.video;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Ngưỡng chờ ffmpeg khi xuất video, và việc dọn tệp dở dang khi xuất hỏng.
 *
 * <p>Vì sao có bộ test này: đo trên máy thật cho thấy hằng số 300 giây giết mọi lần
 * xuất dài — 1 giờ nội dung mất 298 giây (sát ngưỡng), 2 giờ cần khoảng 600 giây và
 * nhận {@code TIMEOUT}; tệp dở dang 2,2 GB thì nằm lại trên đĩa. Hai hành vi đó phải
 * được khoá lại bằng test, không chỉ sửa một lần rồi trôi.
 */
class ExportTimeoutTest {

    private static final int CONFIGURED = 300;

    @Test
    void haiGioNoiDungPhaiCoNguongLonHonThoiGianCanThat() {
        // Đo thật: 2 giờ nội dung cần ~600 giây với NVENC. Ngưỡng phải dư trên mức đó.
        int timeout = VideoConcat.resolveTimeoutSeconds(7200, CONFIGURED, true);
        Assertions.assertTrue(timeout >= 600,
                "Ngưỡng " + timeout + " giây vẫn giết lần xuất 2 giờ (cần ~600 giây)");
        Assertions.assertTrue(timeout > CONFIGURED,
                "Ngưỡng phải co giãn theo độ dài, không giữ nguyên " + CONFIGURED);
    }

    @Test
    void motGioNoiDungKhongConSatMep() {
        // 1 giờ mất 298,3 giây khi đo — sát ngưỡng 300. Ngưỡng mới phải dư rõ ràng.
        int timeout = VideoConcat.resolveTimeoutSeconds(3600, CONFIGURED, true);
        Assertions.assertTrue(timeout >= 900,
                "Ngưỡng " + timeout + " giây chưa đủ dư cho 1 giờ nội dung (đo được 298 giây)");
    }

    @Test
    void clipNganVanDungNguongCauHinh() {
        // Clip vài phút không được kéo ngưỡng xuống dưới cấu hình.
        Assertions.assertEquals(CONFIGURED, VideoConcat.resolveTimeoutSeconds(60, CONFIGURED, true));
        Assertions.assertEquals(CONFIGURED, VideoConcat.resolveTimeoutSeconds(600, CONFIGURED, true));
    }

    @Test
    void khongDoDuocDoDaiThiDungNguongCauHinh() {
        Assertions.assertEquals(CONFIGURED, VideoConcat.resolveTimeoutSeconds(0, CONFIGURED, true));
        Assertions.assertEquals(CONFIGURED, VideoConcat.resolveTimeoutSeconds(-5, CONFIGURED, true));
        Assertions.assertEquals(CONFIGURED, VideoConcat.resolveTimeoutSeconds(Double.NaN, CONFIGURED, true));
    }

    @Test
    void cpuCanNguongRongHonGpu() {
        int gpu = VideoConcat.resolveTimeoutSeconds(7200, CONFIGURED, true);
        int cpu = VideoConcat.resolveTimeoutSeconds(7200, CONFIGURED, false);
        Assertions.assertTrue(cpu > gpu,
                "libx264 chậm hơn NVENC nhiều lần nên ngưỡng phải rộng hơn: cpu=" + cpu + " gpu=" + gpu);
        Assertions.assertTrue(cpu >= 7200, "libx264 chạy ~1 lần thời gian thực, cần ít nhất bằng độ dài");
    }

    @Test
    void coTranDeKhongTreoVoHan() {
        int timeout = VideoConcat.resolveTimeoutSeconds(10_000_000, CONFIGURED, false);
        Assertions.assertTrue(timeout <= 6 * 3600,
                "Ngưỡng phải có trần 6 giờ, nhưng đang là " + timeout);
    }

    @Test
    void xoaTepDoDangKhiXuatHong(@TempDir Path tmp) throws Exception {
        VideoConcat concat = new VideoConcat(new VideoProps());
        Path partial = tmp.resolve("dang-xuat.mp4");
        Files.write(partial, new byte[]{1, 2, 3, 4, 5});

        concat.deletePartialOutput(partial.toFile());

        Assertions.assertFalse(Files.exists(partial), "Tệp dở dang phải bị xoá để không chiếm đĩa");
    }

    @Test
    void xoaTepKhongTonTaiKhongNemLoi(@TempDir Path tmp) {
        VideoConcat concat = new VideoConcat(new VideoProps());
        Assertions.assertDoesNotThrow(() -> concat.deletePartialOutput(tmp.resolve("khong-co.mp4").toFile()));
        Assertions.assertDoesNotThrow(() -> concat.deletePartialOutput(null));
    }

    @Test
    void khongXoaThuMuc(@TempDir Path tmp) throws Exception {
        VideoConcat concat = new VideoConcat(new VideoProps());
        Path dir = Files.createDirectory(tmp.resolve("thu-muc"));
        concat.deletePartialOutput(dir.toFile());
        Assertions.assertTrue(Files.isDirectory(dir), "Chỉ được xoá tệp, không được xoá thư mục");
    }
}
