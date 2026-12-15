package com.autocut.controller;

import com.autocut.auth.AccessService;
import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.Permission;
import com.autocut.entity.SectionEntity;
import com.autocut.entity.TopicEntity;
import com.autocut.entity.VideoEntity;
import com.autocut.repository.TopicRepository;
import com.autocut.service.SubtitleService;
import com.autocut.video.VideoProps;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Kiểm thử TDD cho F23 §6.2 & AC-7: API phụ đề /api/v1/videos/{id}/subtitles và /api/v1/topics/{id}/subtitles.
 */
class SubtitleControllerTest {

    @Test
    void getVideoSubtitles_authorizedUser_returnsSrtAndVtt() {
        SubtitleService subtitleService = mock(SubtitleService.class);
        SubtitleController controller = new SubtitleController(subtitleService);
        AuthPrincipal owner = new AuthPrincipal(10L, "owner", "USER", false, "FREE");

        when(subtitleService.generateVideoSubtitles(owner, 42L, "srt"))
                .thenReturn(new SubtitleService.SubtitleFile(
                        "lecture.srt",
                        "application/x-subrip; charset=UTF-8",
                        "1\n00:00:00,000 --> 00:00:02,000\nXin chào.\n\n",
                        false,
                        0
                ));
        when(subtitleService.generateVideoSubtitles(owner, 42L, "vtt"))
                .thenReturn(new SubtitleService.SubtitleFile(
                        "lecture.vtt",
                        "text/vtt; charset=UTF-8",
                        "WEBVTT\n\n00:00:00.000 --> 00:00:02.000\nXin chào.\n\n",
                        false,
                        0
                ));

        ResponseEntity<String> srtResp = controller.getVideoSubtitles(owner, 42L, "srt");
        assertEquals(HttpStatus.OK, srtResp.getStatusCode());
        assertNotNull(srtResp.getBody());
        assertTrue(srtResp.getBody().contains("00:00:00,000 --> 00:00:02,000"));
        assertTrue(String.valueOf(srtResp.getHeaders().getContentType()).contains("subrip"));

        ResponseEntity<String> vttResp = controller.getVideoSubtitles(owner, 42L, "vtt");
        assertEquals(HttpStatus.OK, vttResp.getStatusCode());
        assertNotNull(vttResp.getBody());
        assertTrue(vttResp.getBody().startsWith("WEBVTT"));
        assertTrue(String.valueOf(vttResp.getHeaders().getContentType()).contains("text/vtt"));
    }

    @Test
    void getVideoSubtitles_unauthorizedUser_returns404PerAd2() {
        SubtitleService subtitleService = mock(SubtitleService.class);
        SubtitleController controller = new SubtitleController(subtitleService);
        AuthPrincipal stranger = new AuthPrincipal(99L, "stranger", "USER", false, "FREE");

        when(subtitleService.generateVideoSubtitles(stranger, 42L, "srt"))
                .thenThrow(new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video."));

        AuthException ex = assertThrows(AuthException.class,
                () -> controller.getVideoSubtitles(stranger, 42L, "srt"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus(), "AC-7 / AD-2: không có quyền xem phải trả 404");
    }

    @Test
    void getTopicSubtitles_passesPartParameterAndEnforcesAuth() {
        SubtitleService subtitleService = mock(SubtitleService.class);
        SubtitleController controller = new SubtitleController(subtitleService);
        AuthPrincipal viewer = new AuthPrincipal(11L, "viewer", "USER", false, "FREE");

        when(subtitleService.generateTopicSubtitles(viewer, 7L, 2, "vtt"))
                .thenReturn(new SubtitleService.SubtitleFile(
                        "topic_part2.vtt",
                        "text/vtt; charset=UTF-8",
                        "WEBVTT\n\n00:00:00.000 --> 00:00:03.000\nPhần 2.\n\n",
                        false,
                        0
                ));

        ResponseEntity<String> resp = controller.getTopicSubtitles(viewer, 7L, "vtt", 2);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertTrue(resp.getBody().contains("Phần 2."));
        verify(subtitleService).generateTopicSubtitles(viewer, 7L, 2, "vtt");
    }

    @Test
    void subtitleService_checksAccessServiceBeforeGenerating() {
        AccessService accessService = mock(AccessService.class);
        SubtitleService service = new SubtitleService(
                accessService, null, null, null, null, null, null
        );
        AuthPrincipal stranger = new AuthPrincipal(99L, "stranger", "USER", false, "FREE");
        doThrow(new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video."))
                .when(accessService).require(stranger, 42L, Permission.VIEW);

        AuthException ex = assertThrows(AuthException.class,
                () -> service.generateVideoSubtitles(stranger, 42L, "srt"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        verify(accessService).require(stranger, 42L, Permission.VIEW);
    }

    @Test
    void loadTranscriptFromDisk_remoteUrlWithColon_doesNotThrowInvalidPathException() {
        // Bug #2: Windows Paths.get("https://...") ném InvalidPathException nếu không tách bằng chuỗi
        SubtitleService service = new SubtitleService(
                null, null, null, null, null, new VideoProps(), new ObjectMapper()
        );
        assertDoesNotThrow(() -> service.loadTranscriptFromDisk(
                null, "https://r2.example.com/bucket/bai01:part1.mp4?sig=abc"
        ));
    }

    @Test
    void generateTopicSubtitles_missingAndUnauthorized_returnIdentical404CodePerAd2() {
        // Bug #4: AD-2 không được phân biệt topic không tồn tại vs topic của người khác (kể cả khi format sai)
        AccessService accessService = mock(AccessService.class);
        TopicRepository topicRepo = mock(TopicRepository.class);
        SubtitleService service = new SubtitleService(
                accessService, null, null, topicRepo, null, new VideoProps(), new ObjectMapper()
        );
        AuthPrincipal stranger = new AuthPrincipal(99L, "stranger", "USER", false, "FREE");

        // Topic 999 không tồn tại
        when(topicRepo.findById(999L)).thenReturn(Optional.empty());
        AuthException missingEx = assertThrows(AuthException.class,
                () -> service.generateTopicSubtitles(stranger, 999L, 1, "invalid_fmt"));

        // Topic 42 tồn tại nhưng thuộc về người khác
        VideoEntity victimVideo = new VideoEntity();
        victimVideo.setId(55L);
        SectionEntity sec = new SectionEntity(victimVideo, 1, 0, "Lý thuyết");
        TopicEntity topic = new TopicEntity(sec, 1, 0, "Vòng lặp", "vong-lap", "S0001", "S0005", 0.0, 10.0);
        when(topicRepo.findById(42L)).thenReturn(Optional.of(topic));
        doThrow(new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video."))
                .when(accessService).require(stranger, victimVideo, Permission.VIEW);

        AuthException unauthEx = assertThrows(AuthException.class,
                () -> service.generateTopicSubtitles(stranger, 42L, 1, "invalid_fmt"));

        assertEquals(HttpStatus.NOT_FOUND, missingEx.getStatus());
        assertEquals(HttpStatus.NOT_FOUND, unauthEx.getStatus());
        assertEquals(missingEx.getCode(), unauthEx.getCode(),
                "AD-2: Mã lỗi 404 của topic không tồn tại và topic không có quyền phải y hệt nhau");
        assertEquals(missingEx.getMessage(), unauthEx.getMessage());
    }

    @Test
    void generateTopicSubtitles_usesConfigServicePaddingOverVideoProps() {
        // Audit Pass #3 #2: SubtitleService phải đọc padding từ ConfigService giống VideoCutter thay vì chỉ VideoProps
        AccessService accessService = mock(AccessService.class);
        com.autocut.service.SegmentPersistenceService persistence = mock(com.autocut.service.SegmentPersistenceService.class);
        com.autocut.repository.VideoRepository videoRepo = mock(com.autocut.repository.VideoRepository.class);
        TopicRepository topicRepo = mock(TopicRepository.class);
        com.autocut.repository.VideoPartRepository partRepo = mock(com.autocut.repository.VideoPartRepository.class);
        com.autocut.service.ConfigService configService = mock(com.autocut.service.ConfigService.class);
        when(configService.getPaddingStart()).thenReturn(1.0);
        when(configService.getPaddingEnd()).thenReturn(0.2);

        AuthPrincipal owner = new AuthPrincipal(10L, "owner", "USER", false, "FREE");
        VideoEntity video = new VideoEntity();
        video.setId(55L);
        video.setFileName("lecture.mp4");
        video.setDuration(60.0);
        SectionEntity section = new SectionEntity(video, 1, 0, "Lý thuyết");
        TopicEntity topic = new TopicEntity(section, 1, 0, "Vòng lặp", "vong-lap", "S0001", "S0001", 10.0, 15.0);

        when(topicRepo.findById(77L)).thenReturn(Optional.of(topic));
        when(partRepo.findByTopicIdOrderByPartNoAsc(77L)).thenReturn(java.util.List.of());
        when(persistence.getTranscriptFromDatabase(55L)).thenReturn(new com.autocut.dto.Models.TranscriptDTO(
                "lecture.mp4",
                60.0,
                java.util.List.of(new com.autocut.dto.Models.Sentence(
                        "S0001", 10.0, 12.0, "Xin chào các bạn.",
                        java.util.List.of(
                                new com.autocut.dto.Models.WordInfo("Xin", 10.0, 10.5),
                                new com.autocut.dto.Models.WordInfo("chào", 10.5, 11.0),
                                new com.autocut.dto.Models.WordInfo("các", 11.0, 11.5),
                                new com.autocut.dto.Models.WordInfo("bạn.", 11.5, 12.0)
                        )
                ))
        ));

        SubtitleService service = new SubtitleService(
                accessService, persistence, videoRepo, topicRepo, partRepo, new VideoProps(), new ObjectMapper()
        );
        service.setConfigService(configService);

        SubtitleService.SubtitleFile result = service.generateTopicSubtitles(owner, 77L, 1, "srt");
        assertTrue(result.content().contains("00:00:01,000 --> 00:00:03,000"),
                "Phải dùng paddingStart=1.0 từ ConfigService, nội dung thực tế:\n" + result.content());
    }
}
