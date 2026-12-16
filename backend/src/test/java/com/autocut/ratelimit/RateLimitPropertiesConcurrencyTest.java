package com.autocut.ratelimit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * F06 §6.2 — {@link RateLimitProperties} phải an toàn đa luồng.
 *
 * <p>Vì sao có test này: {@link RateLimitFilter} chạy trên <b>mọi</b> request, nên
 * {@code limitsFor}/{@code limitsForGuest} bị gọi đồng thời từ nhiều thread servlet.
 * Bản cũ dùng {@code LinkedHashMap} + khởi tạo lười không đồng bộ, khiến request
 * đầu tiên của một nhóm mới ném {@code ConcurrentModificationException} và trả
 * 500 "Internal Server Error" ngẫu nhiên cho người dùng.
 *
 * <p>Cách tái hiện phải là chèn <b>key mới</b> đồng thời — spam một endpoint đã
 * cache sẵn sẽ không bao giờ nổ, nên bug này rất khó lần ra khi vận hành thật.
 */
class RateLimitPropertiesConcurrencyTest {

    private static final int THREADS = 8;
    private static final int GROUPS_PER_THREAD = 25;

    @Test
    @DisplayName("limitsFor: nhiều thread chèn nhóm mới đồng thời không được ném lỗi")
    void limitsFor_isThreadSafe_whenManyThreadsAddNewGroups() throws Exception {
        List<Throwable> failures = runConcurrently((props, threadNo, iteration) -> {
            // Mỗi thread dùng nhóm riêng để chắc chắn đây là lần chèn key MỚI.
            // Không khai báo trong bảng groups nên trả về List.of() — điều đó
            // không quan trọng, cái cần kiểm là map cache không bị vỡ.
            String group = "nhom-" + threadNo + "-" + iteration;
            props.limitsFor(group);
        });

        assertNoConcurrencyErrors(failures, "limitsFor");
    }

    @Test
    @DisplayName("limitsForGuest: nhiều thread chèn nhóm mới đồng thời không được ném lỗi")
    void limitsForGuest_isThreadSafe_whenManyThreadsAddNewGroups() throws Exception {
        List<Throwable> failures = runConcurrently((props, threadNo, iteration) -> {
            String group = "khach-" + threadNo + "-" + iteration;
            props.limitsForGuest(group);
        });

        assertNoConcurrencyErrors(failures, "limitsForGuest");
    }

    @Test
    @DisplayName("Ba nhóm thật sự của hệ thống vẫn trả đúng giới hạn sau khi chạy đa luồng")
    void knownGroups_stillParseCorrectly_afterConcurrentLoad() throws Exception {
        RateLimitProperties props = RateLimitProperties.withSpecDefaults();

        runConcurrently((p, threadNo, iteration) -> {
            p.limitsFor("nhom-" + threadNo + "-" + iteration);
        });

        // analyze = 5/PT1H,20/P1D theo FR-1
        assertEquals(2, props.limitsFor("analyze").size());
        // guest analyze = 1/P1D, bị kẹp không vượt user
        assertEquals(1, props.limitsForGuest("analyze").size());
        // nhóm chưa khai báo thì không giới hạn
        assertTrue(props.limitsFor("khong-ton-tai").isEmpty());
    }

    // ------------------------------------------------------------------ helper

    private interface Work {
        void run(RateLimitProperties props, int threadNo, int iteration);
    }

    /**
     * Chạy {@link Work} trên {@link #THREADS} thread, tất cả cùng xuất phát một
     * lúc bằng {@link CountDownLatch} để cực đại hoá khả năng chèn đồng thời.
     */
    private static List<Throwable> runConcurrently(Work work) throws Exception {
        RateLimitProperties props = RateLimitProperties.withSpecDefaults();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger completed = new AtomicInteger();

        for (int t = 0; t < THREADS; t++) {
            final int threadNo = t;
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < GROUPS_PER_THREAD; i++) {
                        work.run(props, threadNo, i);
                        completed.incrementAndGet();
                    }
                } catch (Throwable e) {
                    failures.add(e);
                } finally {
                    done.countDown();
                }
            }, "ratelimit-test-" + t);
            thread.setDaemon(true);
            thread.start();
        }

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS), "Các thread phải chạy xong trong 30 giây");

        // Đủ số lần gọi: nếu thread chết giữa chừng thì test phải báo, không được
        // im lặng bỏ qua vì "không có exception". Kèm lỗi gốc để đọc log là hiểu
        // ngay nguyên nhân, không phải đoán.
        assertEquals(THREADS * GROUPS_PER_THREAD, completed.get(),
                () -> "Mọi lượt gọi phải hoàn thành nhưng chỉ được " + completed.get() + "/"
                        + (THREADS * GROUPS_PER_THREAD) + " lượt"
                        + (failures.isEmpty() ? "" : ", lỗi gốc: " + failures.get(0)));
        return failures;
    }

    private static void assertNoConcurrencyErrors(List<Throwable> failures, String method) {
        assertTrue(failures.isEmpty(),
                () -> "RateLimitProperties." + method + " phải an toàn đa luồng nhưng ném "
                        + failures.size() + " lỗi, lỗi đầu tiên: " + failures.get(0));
    }
}
