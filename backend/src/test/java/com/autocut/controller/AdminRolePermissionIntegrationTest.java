package com.autocut.controller;

import com.autocut.entity.SystemRoleEntity;
import com.autocut.entity.UserEntity;
import com.autocut.repository.SystemRoleRepository;
import com.autocut.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class AdminRolePermissionIntegrationTest {

    private static final Set<String> SYSTEM_ROLES = Set.of("ADMIN", "INSTRUCTOR", "EDITOR", "VIEWER");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SystemRoleRepository systemRoleRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        cleanCustomRolesAndUsers();
    }

    @AfterEach
    void tearDown() {
        cleanCustomRolesAndUsers();
    }

    private void cleanCustomRolesAndUsers() {
        userRepository.deleteAll();
        List<SystemRoleEntity> extras = systemRoleRepository.findAll().stream()
                .filter(r -> !SYSTEM_ROLES.contains(r.getCode()))
                .toList();
        if (!extras.isEmpty()) {
            systemRoleRepository.deleteAll(extras);
        }
    }

    private UserEntity createUser(String email, String role, String rawPassword) {
        UserEntity user = new UserEntity(email, passwordEncoder.encode(rawPassword), email, role);
        user.setIsActive(true);
        user.setMustChangePassword(false);
        return userRepository.save(user);
    }

    private String loginAs(String email, String rawPassword) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + rawPassword + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("access_token").asText();
    }

    @Test
    @DisplayName("Admin tạo Role tùy chỉnh, gán cho User, trả permissions qua /auth/me và ép quyền thật trên API")
    void adminCreatesCustomRoleAssignsUserAndEnforcesPermissions() throws Exception {
        String adminEmail = "admin_role_" + UUID.randomUUID() + "@autocut.ai";
        String userEmail = "custom_role_" + UUID.randomUUID() + "@autocut.ai";
        createUser(adminEmail, "ADMIN", "AdminPass123");
        UserEntity target = createUser(userEmail, "INSTRUCTOR", "UserPass123");

        String adminToken = loginAs(adminEmail, "AdminPass123");

        // 1. Lấy danh sách role + catalog quyền
        mvc.perform(get("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles").isArray())
                .andExpect(jsonPath("$.catalog.visibility").isArray())
                .andExpect(jsonPath("$.catalog.features").isArray());

        // 2. Tạo role mới: chỉ cho xem Studio + Bảng duyệt, chỉ cho Export JSON (không chat AI, không upload, không analyze, không save, không export MP4)
        mvc.perform(post("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Kiểm duyệt nội dung",
                                  "description": "Chỉ xem và duyệt bài giảng",
                                  "visibility": ["view_studio", "view_review_table"],
                                  "features": ["export_json"]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role.code").value("KIEM_DUYET_NOI_DUNG"))
                .andExpect(jsonPath("$.role.systemDefault").value(false));

        // 3. Gán role tùy chỉnh này cho user target
        mvc.perform(patch("/api/v1/admin/users/" + target.getId() + "/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"KIEM_DUYET_NOI_DUNG\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("KIEM_DUYET_NOI_DUNG"));

        String userToken = loginAs(userEmail, "UserPass123");

        // 4. /auth/me phải trả đúng visibility & features của role mới
        MvcResult meRes = mvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("KIEM_DUYET_NOI_DUNG"))
                .andExpect(jsonPath("$.permissions.visibility.length()").value(2))
                .andExpect(jsonPath("$.permissions.features.length()").value(1))
                .andReturn();
        JsonNode meJson = objectMapper.readTree(meRes.getResponse().getContentAsString());
        Assertions.assertEquals("export_json", meJson.get("permissions").get("features").get(0).asText());

        // 5. Khi role chưa được tích ai_chat / upload_video / save_project / ai_analyze / export_video -> chặn 403 FORBIDDEN_ACTION
        mvc.perform(post("/api/v1/ai/chat")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messages\":[{\"role\":\"user\",\"content\":\"Hi\"}],\"model\":\"groq\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN_ACTION"));

        mvc.perform(post("/api/v1/uploads")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"a.mp4\",\"fileSize\":100,\"contentType\":\"video/mp4\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN_ACTION"));

        mvc.perform(post("/api/video/save")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"video\":\"demo.mp4\",\"lesson\":\"demo\",\"segments\":[]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN_ACTION"));

        mvc.perform(post("/api/video/analyze")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoFileName\":\"demo.mp4\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN_ACTION"));

        mvc.perform(post("/api/video/render")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"video\":\"demo.mp4\",\"segments\":[]}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN_ACTION"));

        // 6. Không thể xóa role khi đang có user giữ
        mvc.perform(delete("/api/v1/admin/roles/KIEM_DUYET_NOI_DUNG")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("ROLE_IN_USE"));

        // 7. Admin cập nhật role bổ sung quyền ai_chat -> API /ai/chat không còn bị 403
        mvc.perform(put("/api/v1/admin/roles/KIEM_DUYET_NOI_DUNG")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Kiểm duyệt AI",
                                  "description": "Cho phép chat AI và quản trị",
                                  "visibility": ["view_studio", "view_review_table", "view_ai_chat", "view_admin"],
                                  "features": ["ai_chat", "manage_users_roles"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role.name").value("Kiểm duyệt AI"));

        MvcResult chatRes = mvc.perform(post("/api/v1/ai/chat")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"messages\":[{\"role\":\"user\",\"content\":\"Hi\"}],\"model\":\"groq\"}"))
                .andReturn();
        Assertions.assertNotEquals(403, chatRes.getResponse().getStatus());

        // 8. Role tùy chỉnh được tích manage_users_roles có thể truy cập /api/v1/admin/roles
        mvc.perform(get("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk());

        // 9. Chuyển user về INSTRUCTOR rồi xóa role tùy chỉnh thành công
        mvc.perform(patch("/api/v1/admin/users/" + target.getId() + "/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"INSTRUCTOR\"}"))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/v1/admin/roles/KIEM_DUYET_NOI_DUNG")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));
    }
}
