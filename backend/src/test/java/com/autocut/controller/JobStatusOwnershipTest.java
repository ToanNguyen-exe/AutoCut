package com.autocut.controller;

import com.autocut.entity.SystemRoleEntity;
import com.autocut.entity.UserEntity;
import com.autocut.repository.SystemRoleRepository;
import com.autocut.repository.UserRepository;
import com.autocut.service.BatchVideoCutService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F02 AD-2: hai endpoint thăm dò job không được cho đọc chéo.
 *
 * <p>Trước khi vá: ai biết {@code jobId} là đọc được trạng thái job của người khác,
 * kèm đường dẫn clip và chapters/report URL.
 *
 * <p>Các ca dưới đây tạo job THẬT rồi mới hỏi endpoint. Dùng jobId giả thì không
 * chứng minh được gì, vì job không tồn tại thì luôn trả 404 dù có vá hay không.
 */
@SpringBootTest
class JobStatusOwnershipTest {

    private static final Set<String> SYSTEM_ROLES = Set.of("ADMIN", "INSTRUCTOR", "EDITOR", "VIEWER");

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private SystemRoleRepository systemRoleRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private BatchVideoCutService batchVideoCutService;
    @Autowired private VideoController videoController;

    private final ObjectMapper om = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        clean();
    }

    @AfterEach
    void tearDown() { clean(); }

    private void clean() {
        userRepository.deleteAll();
        List<SystemRoleEntity> extras = systemRoleRepository.findAll().stream()
                .filter(r -> !SYSTEM_ROLES.contains(r.getCode())).toList();
        if (!extras.isEmpty()) systemRoleRepository.deleteAll(extras);
    }

    private UserEntity mk(String email, String role, String pw) {
        UserEntity u = new UserEntity(email, passwordEncoder.encode(pw), email, role);
        u.setIsActive(true);
        u.setMustChangePassword(false);
        return userRepository.save(u);
    }

    private String login(String email, String pw) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + pw + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return om.readTree(r.getResponse().getContentAsString()).get("access_token").asText();
    }

    private static com.autocut.auth.AuthPrincipal principal(long userId) {
        return new com.autocut.auth.AuthPrincipal(userId, "u" + userId + "@x.vn", "INSTRUCTOR", false, "");
    }

    /** Tạo một job cắt thật thuộc về ownerKey, trả jobId. */
    private String createJobOwnedBy(String ownerKey) {
        // CutRequestDTO(user, lesson, videoName, totalDuration, segments, videoId, burn, style, soft)
        var seg = new com.autocut.dto.Models.Segment(
                "sec_1", 1, "P1", 1, "T1", "slug_1", "s0", "e1", 0.0, 10.0, null);
        var req = new com.autocut.dto.Models.CutRequestDTO(
                null, "BaiTest", "bai_test.mp4", 120.0,
                List.of(seg), null, false, null, false);
        var resp = batchVideoCutService.submitCutJob(req, ownerKey);
        return resp.jobId();
    }

    @Test
    @DisplayName("Chủ job đọc được trạng thái job của mình")
    void ownerCanReadOwnJob() {
        String jobId = createJobOwnedBy("4242");
        ResponseEntity<?> res = videoController.getCutJobStatus(principal(4242L), jobId);
        Assertions.assertEquals(HttpStatus.OK, res.getStatusCode());
        Assertions.assertNotNull(res.getBody());
    }

    @Test
    @DisplayName("Người khác KHÔNG đọc được job cắt của chủ sở hữu")
    void otherUserCannotReadCutJob() {
        String jobId = createJobOwnedBy("4242");

        // Trước khi vá: HTTP 200 kèm clips/chapters_url/report_url của chủ job.
        ResponseEntity<?> res = videoController.getCutJobStatus(principal(9999L), jobId);
        Assertions.assertEquals(HttpStatus.NOT_FOUND, res.getStatusCode(),
                "Người không phải chủ phải nhận 404, không được đọc trạng thái job");
    }

    @Test
    @DisplayName("Người khác KHÔNG đọc được trạng thái export của chủ sở hữu")
    @SuppressWarnings("unchecked")
    void otherUserCannotReadExportJob() {
        String ownerKey = "4242";
        ResponseEntity<?> accepted = videoController.submitAsyncExport(ownerKey,
                () -> ResponseEntity.ok(Map.of("done", true)));
        Assertions.assertEquals(HttpStatus.ACCEPTED, accepted.getStatusCode());

        Map<String, Object> body = (Map<String, Object>) accepted.getBody();
        String jobId = String.valueOf(body.get("jobId"));

        ResponseEntity<?> outsider = videoController.getExportJobStatus(principal(9999L), jobId);
        Assertions.assertEquals(HttpStatus.NOT_FOUND, outsider.getStatusCode(),
                "Người không phải chủ phải nhận 404");

        ResponseEntity<?> owner = videoController.getExportJobStatus(principal(4242L), jobId);
        Assertions.assertEquals(HttpStatus.OK, owner.getStatusCode(), "Chủ job phải đọc được");

        Map<String, Object> payload = (Map<String, Object>) owner.getBody();
        Assertions.assertFalse(payload.containsKey("_ownerKey"),
                "Không được trả khoá nội bộ _ownerKey ra ngoài");
    }

    @Test
    @DisplayName("Chưa đăng nhập không đọc được trạng thái job cắt")
    void anonymousCannotReadCutStatus() throws Exception {
        mvc.perform(get("/api/video/cut/status").param("jobId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Chưa đăng nhập không đọc được trạng thái export")
    void anonymousCannotReadExportStatus() throws Exception {
        mvc.perform(get("/api/video/export-status/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("jobId không tồn tại trả 404, không lộ là có hay không")
    void unknownJobReturns404() throws Exception {
        String email = "job_" + UUID.randomUUID() + "@autocut.ai";
        mk(email, "INSTRUCTOR", "Pass123456");
        String token = login(email, "Pass123456");

        mvc.perform(get("/api/video/cut/status")
                        .param("jobId", UUID.randomUUID().toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/video/export-status/" + UUID.randomUUID())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }
}
