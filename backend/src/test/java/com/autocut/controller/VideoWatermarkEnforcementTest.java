package com.autocut.controller;

import com.autocut.auth.AccessService;
import com.autocut.auth.AuthPrincipal;
import com.autocut.dto.Models.CutJobResponse;
import com.autocut.dto.Models.CutJobStatus;
import com.autocut.dto.Models.CutRequestDTO;
import com.autocut.dto.Models.Segment;
import com.autocut.entity.UserEntity;
import com.autocut.job.CutJobHandler;
import com.autocut.job.JobContext;
import com.autocut.job.JobType;
import com.autocut.plan.PlanService;
import com.autocut.repository.UserRepository;
import com.autocut.repository.VideoRepository;
import com.autocut.service.BatchVideoCutService;
import com.autocut.service.CacheService;
import com.autocut.service.CloudflareR2Service;
import com.autocut.service.ConfigService;
import com.autocut.service.CutPointService;
import com.autocut.video.ConcatResult;
import com.autocut.video.CutResult;
import com.autocut.video.VideoConcat;
import com.autocut.video.VideoCutter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Integration tests verifying real {@link PlanService} rules against database {@code plans}/{@code users}
 * enforce F44 watermark for GUEST and FREE accounts across all export paths while leaving PRO clean.
 */
@SpringBootTest
class VideoWatermarkEnforcementTest {

    @TempDir
    Path tempDir;

    @Autowired
    private PlanService planService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private VideoController springVideoController;

    @Autowired
    private CutJobHandler springCutJobHandler;

    private UserEntity guestPlanUser;
    private UserEntity freeUser;
    private UserEntity proUser;
    private AuthPrincipal guestPlanPrincipal;
    private AuthPrincipal freePrincipal;
    private AuthPrincipal proPrincipal;

    private VideoCutter mockCutter;
    private VideoConcat mockConcat;
    private BatchVideoCutService mockBatchService;
    private VideoController controller;
    private Path outputRoot;

    @BeforeEach
    void setUp() throws Exception {
        userRepository.deleteAll();

        guestPlanUser = new UserEntity("wm-guest@test.local", "hash", "Guest Plan User", "INSTRUCTOR");
        guestPlanUser.setPlanCode("GUEST");
        guestPlanUser = userRepository.saveAndFlush(guestPlanUser);

        freeUser = new UserEntity("wm-free@test.local", "hash", "Free User", "INSTRUCTOR");
        freeUser.setPlanCode("FREE");
        freeUser = userRepository.saveAndFlush(freeUser);

        proUser = new UserEntity("wm-pro@test.local", "hash", "Pro User", "INSTRUCTOR");
        proUser.setPlanCode("PRO");
        proUser = userRepository.saveAndFlush(proUser);

        guestPlanPrincipal = new AuthPrincipal(guestPlanUser.getId(), guestPlanUser.getEmail(), "INSTRUCTOR", false, "jti-guest");
        freePrincipal = new AuthPrincipal(freeUser.getId(), freeUser.getEmail(), "INSTRUCTOR", false, "jti-free");
        proPrincipal = new AuthPrincipal(proUser.getId(), proUser.getEmail(), "INSTRUCTOR", false, "jti-pro");

        outputRoot = Files.createDirectories(tempDir.resolve("output"));
        Path uploadsRoot = Files.createDirectories(tempDir.resolve("uploads"));

        ConfigService configService = Mockito.mock(ConfigService.class);
        when(configService.getEnv(anyString(), any())).thenReturn(null);
        when(configService.getEnv(eq("STORAGE_OUTPUT_DIR"), any())).thenReturn(outputRoot.toString());
        when(configService.getEnv(eq("STORAGE_UPLOADS_DIR"), any())).thenReturn(uploadsRoot.toString());

        mockCutter = Mockito.mock(VideoCutter.class);
        when(mockCutter.probeDuration(any(File.class))).thenReturn(120.0);
        when(mockCutter.cut(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> CutResult.success(inv.getArgument(0), inv.getArgument(1),
                        inv.getArgument(2), inv.getArgument(3), 10L, 128L));
        when(mockCutter.cutWithWatermark(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenAnswer(inv -> CutResult.success(inv.getArgument(0), inv.getArgument(1),
                        inv.getArgument(2), inv.getArgument(3), 10L, 128L));
        when(mockCutter.cutExact(any(File.class), any(File.class), anyDouble(), anyDouble()))
                .thenAnswer(inv -> CutResult.success(((File) inv.getArgument(0)).getAbsolutePath(),
                        ((File) inv.getArgument(1)).getAbsolutePath(), inv.getArgument(2), inv.getArgument(3), 10L, 128L));
        when(mockCutter.cutExactWithWatermark(any(File.class), any(File.class), anyDouble(), anyDouble()))
                .thenAnswer(inv -> CutResult.success(((File) inv.getArgument(0)).getAbsolutePath(),
                        ((File) inv.getArgument(1)).getAbsolutePath(), inv.getArgument(2), inv.getArgument(3), 10L, 128L));

        mockConcat = Mockito.mock(VideoConcat.class);
        when(mockConcat.concat(anyList(), any(File.class), anyBoolean()))
                .thenAnswer(inv -> ConcatResult.success(List.of(), ((File) inv.getArgument(1)).getAbsolutePath(), 10L, 256L));
        when(mockConcat.concat(anyList(), any(File.class), anyBoolean(), anyBoolean()))
                .thenAnswer(inv -> ConcatResult.success(List.of(), ((File) inv.getArgument(1)).getAbsolutePath(), 10L, 256L));

        mockBatchService = Mockito.mock(BatchVideoCutService.class);
        when(mockBatchService.submitCutJob(any(), any()))
                .thenReturn(new CutJobResponse("job-clean", CutJobStatus.PROCESSING, 0, 1, 0, "ok", List.of(), null, null, null));
        when(mockBatchService.submitCutJob(any(), any(), anyBoolean()))
                .thenReturn(new CutJobResponse("job-wm", CutJobStatus.PROCESSING, 0, 1, 0, "ok", List.of(), null, null, null));

        controller = new VideoController(
                new CacheService(),
                configService,
                Mockito.mock(CloudflareR2Service.class),
                Mockito.mock(VideoRepository.class),
                mockCutter,
                new CutPointService(configService, new ObjectMapper()),
                mockBatchService,
                mockConcat
        );
        controller.setAccessService(Mockito.mock(AccessService.class));
        controller.setPlanService(planService);
    }

    @Test
    @DisplayName("PlanService resolves userId null (GUEST) and FREE as requiring watermark, PRO as clean")
    void planService_requiresWatermarkByUserId() {
        assertTrue(planService.requiresWatermarkForUser(null), "GUEST (null userId) must require watermark");
        assertTrue(planService.requiresWatermarkForUser(guestPlanUser.getId()), "GUEST plan user must require watermark");
        assertTrue(planService.requiresWatermarkForUser(freeUser.getId()), "FREE user must require watermark");
        assertFalse(planService.requiresWatermarkForUser(proUser.getId()), "PRO user must NOT require watermark");
        assertNotNull(springVideoController, "Spring VideoController bean should load");
        assertSame(planService, ReflectionTestUtils.getField(springVideoController, "planService"),
                "Spring VideoController must have PlanService wired via @Autowired");
        assertSame(planService, ReflectionTestUtils.getField(springCutJobHandler, "planService"),
                "Spring CutJobHandler must have PlanService wired via @Autowired");
    }

    @Test
    @DisplayName("renderSegments burns watermark for GUEST and FREE, clean cut for PRO")
    void renderSegments_enforcesWatermarkByPlan() {
        Map<String, Object> payload = Map.of(
                "video", "https://example.com/lecture.mp4",
                "lesson", "WmRenderTest",
                "autoConcat", false,
                "segments", List.of(Map.of("slug", "seg1", "start", 1.0, "end", 5.0))
        );

        controller.renderSegments(guestPlanPrincipal, payload, false);
        controller.renderSegments(freePrincipal, payload, false);
        verify(mockCutter, Mockito.times(2)).cutWithWatermark(anyString(), anyString(), anyDouble(), anyDouble());

        controller.renderSegments(proPrincipal, payload, false);
        verify(mockCutter, Mockito.times(1)).cut(anyString(), anyString(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("startBatchCut passes watermark=true for GUEST/FREE and clean legacy call for PRO")
    void startBatchCut_enforcesWatermarkByPlan() {
        CutRequestDTO req = new CutRequestDTO(
                null, "WmCutLesson", "https://example.com/lecture.mp4", 60.0,
                List.of(new Segment("s1", 1, "Sec", 1, "Topic", "seg1", "S0001", "S0002", 0.0, 5.0, List.of()))
        );

        controller.startBatchCut(guestPlanPrincipal, req);
        controller.startBatchCut(freePrincipal, req);
        verify(mockBatchService, Mockito.times(2)).submitCutJob(any(), any(), eq(true));

        controller.startBatchCut(proPrincipal, req);
        verify(mockBatchService, Mockito.times(1)).submitCutJob(any(), any());
    }

    @Test
    @DisplayName("mergeSelectedClips burns watermark on parts for GUEST/FREE without double-overlaying concat, clean for PRO")
    void mergeSelectedClips_enforcesWatermarkByPlan() {
        Map<String, Object> payload = Map.of(
                "videoName", "https://example.com/lecture.mp4",
                "lesson", "WmMergeLesson",
                "segments", List.of(
                        Map.of("start", 1.0, "end", 5.0),
                        Map.of("start", 10.0, "end", 15.0)
                )
        );

        ResponseEntity<?> guestRes = controller.mergeSelectedClips(guestPlanPrincipal, payload, false);
        ResponseEntity<?> freeRes = controller.mergeSelectedClips(freePrincipal, payload, false);
        assertEquals(200, guestRes.getStatusCode().value());
        assertEquals(200, freeRes.getStatusCode().value());
        verify(mockCutter, Mockito.times(4)).cutWithWatermark(anyString(), anyString(), anyDouble(), anyDouble());
        verify(mockConcat, never()).concat(anyList(), any(File.class), anyBoolean(), eq(true));

        ResponseEntity<?> proRes = controller.mergeSelectedClips(proPrincipal, payload, false);
        assertEquals(200, proRes.getStatusCode().value());
        verify(mockCutter, Mockito.times(2)).cut(anyString(), anyString(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("concatVideos burns watermark on concats for GUEST/FREE and keeps clean 3-arg call for PRO")
    void concatVideos_enforcesWatermarkByPlan() throws Exception {
        Path c1 = Files.write(outputRoot.resolve("c1.mp4"), new byte[]{1, 2, 3});
        Path c2 = Files.write(outputRoot.resolve("c2.mp4"), new byte[]{4, 5, 6});
        Map<String, Object> payload = Map.of("clips", List.of(c1.toString(), c2.toString()));

        controller.concatVideos(null, payload);
        controller.concatVideos(freePrincipal, payload);
        verify(mockConcat, Mockito.times(2)).concat(anyList(), any(File.class), anyBoolean(), eq(true));

        controller.concatVideos(proPrincipal, payload);
        verify(mockConcat, Mockito.times(1)).concat(anyList(), any(File.class), anyBoolean());
    }

    @Test
    @DisplayName("F09 CutJobHandler resolves PlanService by job ownerId: null/FREE -> watermark, PRO -> clean")
    void cutJobHandler_enforcesWatermarkByJobOwnerId() throws Exception {
        File source = Files.write(tempDir.resolve("src.mp4"), new byte[]{1, 2, 3}).toFile();
        CutRequestDTO req = new CutRequestDTO(
                "user", "JobLesson", "src.mp4", 20.0,
                List.of(new Segment("s1", 1, "Sec", 1, "Topic", "seg1", "S0001", "S0002", 0.0, 5.0, List.of()))
        );
        String payloadJson = new ObjectMapper().writeValueAsString(req);

        BatchVideoCutService jobCutMock = Mockito.mock(BatchVideoCutService.class);
        when(jobCutMock.resolveSourceVideoFile(anyString())).thenReturn(source);
        when(jobCutMock.cutAllClips(any(), any(), any(), any(), any()))
                .thenReturn(new BatchVideoCutService.CutOutcome(List.of(), false));
        when(jobCutMock.cutAllClips(any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(new BatchVideoCutService.CutOutcome(List.of(), false));

        CutJobHandler handler = new CutJobHandler(jobCutMock);
        handler.setPlanService(planService);

        handler.handle(new JobContext(UUID.randomUUID(), 1L, "w1", 1, JobType.CUT, payloadJson, (c, pct, msg) -> {}, null));
        handler.handle(new JobContext(UUID.randomUUID(), 2L, "w1", 1, JobType.CUT, payloadJson, (c, pct, msg) -> {}, freeUser.getId()));
        verify(jobCutMock, Mockito.times(2)).cutAllClips(any(), any(), any(), any(), any(), eq(true));

        handler.handle(new JobContext(UUID.randomUUID(), 3L, "w1", 1, JobType.CUT, payloadJson, (c, pct, msg) -> {}, proUser.getId()));
        verify(jobCutMock, Mockito.times(1)).cutAllClips(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("BatchVideoCutService.cutOneClip routes watermark=true to cutWithWatermark and false to cut")
    void batchVideoCutService_cutOneClipRoutesWatermark() throws Exception {
        File src = Files.write(tempDir.resolve("src_batch.mp4"), new byte[]{1, 2, 3}).toFile();
        Path outWm = tempDir.resolve("out_wm.mp4");
        Path outClean = tempDir.resolve("out_clean.mp4");
        Segment seg = new Segment("s1", 1, "Sec", 1, "Topic", "seg1", "S0001", "S0002", 0.0, 5.0, List.of());

        VideoCutter batchCutterMock = Mockito.mock(VideoCutter.class);
        when(batchCutterMock.cutWithWatermark(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(CutResult.success(src.getAbsolutePath(), outWm.toString(), 0, 5, 5, 64));
        when(batchCutterMock.cut(any(File.class), any(File.class), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(CutResult.success(src.getAbsolutePath(), outClean.toString(), 0, 5, 5, 64));

        BatchVideoCutService service = new BatchVideoCutService(
                batchCutterMock, Mockito.mock(CloudflareR2Service.class), new ConfigService(), new ObjectMapper());

        service.cutOneClip(src, outWm, seg, 30.0, true);
        verify(batchCutterMock).cutWithWatermark(src, outWm.toFile(), 0.0, 5.0, 30.0);

        service.cutOneClip(src, outClean, seg, 30.0, false);
        verify(batchCutterMock).cut(src, outClean.toFile(), 0.0, 5.0, 30.0);
    }
}
