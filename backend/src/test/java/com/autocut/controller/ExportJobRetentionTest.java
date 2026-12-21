package com.autocut.controller;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bảng job xuất bất đồng bộ phải có trần — trước đây chỉ thêm, không bao giờ xoá.
 *
 * <p>Vì sao quan trọng: mỗi lần xuất bất đồng bộ để lại một entry kèm kết quả
 * (danh sách clip có thể rất lớn). Chạy lâu là rò rỉ bộ nhớ tuyến tính theo số lần xuất.
 */
class ExportJobRetentionTest {

    private static Map<String, Object> job(String id, String status, Long finishedAt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jobId", id);
        m.put("status", status);
        if (finishedAt != null) {
            m.put("_finishedAt", finishedAt);
        }
        return m;
    }

    @Test
    void xoaJobDaXongQuaHan() {
        long now = 1_000_000_000L;
        Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        jobs.put("cu", job("cu", "COMPLETED", now - 7_200_000L));   // 2 giờ trước
        jobs.put("moi", job("moi", "COMPLETED", now - 60_000L));    // 1 phút trước

        int removed = VideoController.pruneFinishedExportJobs(jobs, now, 3_600_000L, 200);

        Assertions.assertEquals(1, removed);
        Assertions.assertFalse(jobs.containsKey("cu"), "Job quá 1 giờ phải bị xoá");
        Assertions.assertTrue(jobs.containsKey("moi"), "Job còn mới phải được giữ");
    }

    @Test
    void khongXoaJobDangChay() {
        long now = 1_000_000_000L;
        Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        jobs.put("dang-chay", job("dang-chay", "PROCESSING", null));

        int removed = VideoController.pruneFinishedExportJobs(jobs, now, 1L, 1);

        Assertions.assertEquals(0, removed);
        Assertions.assertTrue(jobs.containsKey("dang-chay"),
                "Job đang chạy không được xoá dù quá hạn hay vượt trần");
    }

    @Test
    void giuTranSoEntry() {
        long now = 1_000_000_000L;
        Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        for (int i = 0; i < 500; i++) {
            jobs.put("j" + i, job("j" + i, "COMPLETED", now - 1000L + i));
        }

        int removed = VideoController.pruneFinishedExportJobs(jobs, now, Long.MAX_VALUE, 200);

        Assertions.assertEquals(300, removed);
        Assertions.assertEquals(200, jobs.size(), "Chỉ được giữ tối đa 200 entry");
        Assertions.assertFalse(jobs.containsKey("j0"), "Phải xoá job cũ nhất trước");
        Assertions.assertTrue(jobs.containsKey("j499"));
    }

    @Test
    void jobDaXongMaKhongCoMocThoiGianVanBiCatKhiVuotTran() {
        long now = 1_000_000_000L;
        Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        // Job cũ không có _finishedAt (dữ liệu từ trước bản vá)
        jobs.put("khong-moc", job("khong-moc", "COMPLETED", null));
        for (int i = 0; i < 5; i++) {
            jobs.put("co-moc" + i, job("co-moc" + i, "COMPLETED", now - 10_000L + i));
        }

        int removed = VideoController.pruneFinishedExportJobs(jobs, now, Long.MAX_VALUE, 3);

        Assertions.assertTrue(removed > 0);
        Assertions.assertEquals(3, jobs.size(), "Vẫn phải giữ trần 3");
        Assertions.assertFalse(jobs.containsKey("khong-moc"),
                "Job không có mốc thời gian vẫn phải bị dọn khi vượt trần");
    }

    @Test
    void jobNullKhongNemLoi() {
        Assertions.assertEquals(0, VideoController.pruneFinishedExportJobs(null, 0, 0, 0));
        Assertions.assertEquals(0, VideoController.pruneFinishedExportJobs(new LinkedHashMap<>(), 0, 0, 0));
    }

    @Test
    void giaTriFinishedAtKieuKhacKhongLamNo() {
        long now = 1_000_000_000L;
        Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        Map<String, Object> la = new LinkedHashMap<>();
        la.put("status", "COMPLETED");
        la.put("_finishedAt", "khong-phai-so");
        jobs.put("ky-la", la);

        Assertions.assertDoesNotThrow(
                () -> VideoController.pruneFinishedExportJobs(jobs, now, 1L, 200));
    }

    @Test
    void danhSachJobLonVanDduocDon() {
        long now = 1_000_000_000L;
        Map<String, Map<String, Object>> jobs = new LinkedHashMap<>();
        List<String> ten = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            String id = "job-" + i;
            ten.add(id);
            jobs.put(id, job(id, "COMPLETED", now - 10_000_000L));
        }

        VideoController.pruneFinishedExportJobs(jobs, now, 3_600_000L, 200);

        Assertions.assertTrue(jobs.isEmpty(), "1000 job quá hạn phải bị xoá sạch");
        Assertions.assertEquals(1000, ten.size());
    }
}
