package com.autocut.controller;

import com.autocut.auth.AccessService;
import com.autocut.auth.JwtService;
import com.autocut.auth.VideoAccessRepository;
import com.autocut.auth.VideoAccessRole;
import com.autocut.entity.SectionEntity;
import com.autocut.entity.TopicEntity;
import com.autocut.entity.TranscriptEntity;
import com.autocut.entity.UserEntity;
import com.autocut.entity.VideoEntity;
import com.autocut.repository.SectionRepository;
import com.autocut.repository.TopicRepository;
import com.autocut.repository.TranscriptRepository;
import com.autocut.repository.UserRepository;
import com.autocut.repository.VideoPartRepository;
import com.autocut.repository.VideoRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử HTTP thật qua {@link MockMvc} + Spring Security filter chain cho F23 §6.2 & AD-5:
 * <ul>
 *   <li>Request ẩn danh tới {@code /api/v1/videos/**} và {@code /api/v1/topics/**} phải bị chặn ngay 401 AUTH_REQUIRED.</li>
 *   <li>Người dùng đã đăng nhập nhưng không có quyền VIEW nhận 404 theo AD-2.</li>
 *   <li>Chủ sở hữu và VIEWER tải được phụ đề SRT/VTT hợp lệ qua HTTP.</li>
 * </ul>
 */
@SpringBootTest
class SubtitleHttpSecurityTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private VideoRepository videoRepository;
    @Autowired private VideoAccessRepository videoAccessRepository;
    @Autowired private SectionRepository sectionRepository;
    @Autowired private TopicRepository topicRepository;
    @Autowired private VideoPartRepository videoPartRepository;
    @Autowired private TranscriptRepository transcriptRepository;
    @Autowired private AccessService accessService;
    @Autowired private JwtService jwtService;

    private MockMvc mockMvc;
    private UserEntity owner;
    private UserEntity viewer;
    private UserEntity stranger;
    private VideoEntity video;
    private TopicEntity topic;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();

        cleanUp();

        owner = userRepository.saveAndFlush(
                new UserEntity("sub_owner@test.local", "hash", "Owner", "INSTRUCTOR"));
        viewer = userRepository.saveAndFlush(
                new UserEntity("sub_viewer@test.local", "hash", "Viewer", "EDITOR"));
        stranger = userRepository.saveAndFlush(
                new UserEntity("sub_stranger@test.local", "hash", "Stranger", "INSTRUCTOR"));

        video = new VideoEntity("bai_giang.mp4", "sub_hash_" + System.nanoTime(), "UPLOADED", 2048L);
        video.setOwnerId(owner.getId());
        video.setDuration(60.0);
        video.setR2Key("k");
        video.setCloudUrl("http://x");
        video = videoRepository.saveAndFlush(video);

        accessService.grantOwner(video.getId(), owner.getId());
        accessService.grant(video.getId(), viewer.getId(), VideoAccessRole.VIEWER, owner.getId());

        SectionEntity section = sectionRepository.saveAndFlush(
                new SectionEntity(video, 1, 0, "Lý thuyết"));
        topic = topicRepository.saveAndFlush(
                new TopicEntity(section, 1, 0, "Giới thiệu", "gioi-thieu", "S0001", "S0001", 10.0, 15.0));

        String wordsJson = """
                [
                  {"word":"Xin","start":10.2,"end":10.6},
                  {"word":"chào","start":10.6,"end":11.0},
                  {"word":"các","start":11.0,"end":11.4},
                  {"word":"bạn.","start":11.4,"end":12.0}
                ]
                """;
        transcriptRepository.saveAndFlush(new TranscriptEntity(
                video, "S0001", "spk_0", 10.2, 12.0, "Xin chào các bạn.", wordsJson));
    }

    @AfterEach
    void cleanUp() {
        videoPartRepository.deleteAll();
        topicRepository.deleteAll();
        sectionRepository.deleteAll();
        transcriptRepository.deleteAll();
        videoAccessRepository.deleteAll();
        videoRepository.deleteAll();
        userRepository.deleteAll();
    }

    private String tokenFor(UserEntity user) {
        return "Bearer " + jwtService.issueAccessToken(user).token();
    }

    @Test
    @DisplayName("AD-5: request ẩn danh tới /api/v1/videos/{id}/subtitles phải bị SecurityConfig chặn 401 AUTH_REQUIRED")
    void anonymous_videoSubtitles_returns401AuthRequired() throws Exception {
        mockMvc.perform(get("/api/v1/videos/" + video.getId() + "/subtitles").param("format", "srt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("AD-5: request ẩn danh tới /api/v1/topics/{id}/subtitles phải bị SecurityConfig chặn 401 AUTH_REQUIRED")
    void anonymous_topicSubtitles_returns401AuthRequired() throws Exception {
        mockMvc.perform(get("/api/v1/topics/" + topic.getId() + "/subtitles")
                        .param("format", "vtt")
                        .param("part", "1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("AD-5: request ẩn danh tới /api/v1/videos/{id}/access cũng phải nhận 401 AUTH_REQUIRED")
    void anonymous_videoAccess_returns401AuthRequired() throws Exception {
        mockMvc.perform(get("/api/v1/videos/" + video.getId() + "/access"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("AD-2: người lạ đã đăng nhập gọi phụ đề video/topic người khác -> 404 (không lộ tồn tại)")
    void authenticatedStranger_gets404ForVideoAndTopicSubtitles() throws Exception {
        mockMvc.perform(get("/api/v1/videos/" + video.getId() + "/subtitles")
                        .header("Authorization", tokenFor(stranger)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("VIDEO_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/topics/" + topic.getId() + "/subtitles")
                        .header("Authorization", tokenFor(stranger)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("TOPIC_NOT_FOUND"));
    }

    @Test
    @DisplayName("Chủ sở hữu và VIEWER tải được phụ đề SRT/VTT qua HTTP với đầy đủ header chuẩn")
    void authenticatedOwnerAndViewer_getSubtitlesOk() throws Exception {
        MvcResult videoSrt = mockMvc.perform(get("/api/v1/videos/" + video.getId() + "/subtitles")
                        .param("format", "srt")
                        .header("Authorization", tokenFor(owner)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/x-subrip"))
                .andExpect(header().string("X-Subtitle-Approximate", "false"))
                .andReturn();
        String srtBody = videoSrt.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(srtBody.contains("Xin chào các bạn."), "SRT phải chứa lời thoại: " + srtBody);
        assertTrue(srtBody.contains("00:00:10,200 --> 00:00:12,000"), "SRT phải giữ mốc thật từ words_json: " + srtBody);

        MvcResult topicVtt = mockMvc.perform(get("/api/v1/topics/" + topic.getId() + "/subtitles")
                        .param("format", "vtt")
                        .param("part", "1")
                        .header("Authorization", tokenFor(viewer)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/vtt"))
                .andExpect(header().string("Content-Disposition", containsString("gioi-thieu.vtt")))
                .andReturn();
        String vttBody = topicVtt.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(vttBody.startsWith("WEBVTT"), "VTT phải bắt đầu bằng WEBVTT: " + vttBody);
        assertTrue(vttBody.contains("Xin chào các bạn."), "VTT phải chứa lời thoại của topic: " + vttBody);
    }
}
