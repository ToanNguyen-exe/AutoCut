package com.autocut.controller;

import com.autocut.entity.SystemRoleEntity;
import com.autocut.entity.UserEntity;
import com.autocut.repository.SystemRoleRepository;
import com.autocut.repository.UserRepository;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Chặn leo thang quyền trong module phân quyền.
 *
 * <p>Lỗ hổng gốc: người có {@code manage_users_roles} nhưng KHÔNG phải ADMIN gọi
 * {@code PATCH /api/v1/admin/users/{id}/role} trên chính mình với {@code role=ADMIN}
 * là lên toàn quyền. Đã tái hiện được trước khi vá.
 */
@SpringBootTest
class RoleEscalationGuardTest {

    private static final Set<String> SYSTEM_ROLES = Set.of("ADMIN", "INSTRUCTOR", "EDITOR", "VIEWER");

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private SystemRoleRepository systemRoleRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private final ObjectMapper om = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        clean();
    }

    @AfterEach
    void tearDown() {
        clean();
    }

    private void clean() {
        userRepository.deleteAll();
        List<SystemRoleEntity> extras = systemRoleRepository.findAll().stream()
                .filter(r -> !SYSTEM_ROLES.contains(r.getCode())).toList();
        if (!extras.isEmpty()) {
            systemRoleRepository.deleteAll(extras);
        }
    }

    private UserEntity mkUser(String email, String role, String pw) {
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

    /** Tạo role tùy chỉnh chỉ có manage_users_roles, rồi gán cho một user. */
    private String managerToken(String adminToken, UserEntity target) throws Exception {
        mvc.perform(post("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Quan ly nguoi dung",
                                  "description": "Chi quan ly user",
                                  "visibility": ["view_studio", "view_admin"],
                                  "features": ["manage_users_roles"]
                                }
                                """))
                .andExpect(status().isCreated());

        mvc.perform(patch("/api/v1/admin/users/" + target.getId() + "/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"QUAN_LY_NGUOI_DUNG\"}"))
                .andExpect(status().isOk());

        return login(target.getEmail(), "ManagerPass123");
    }

    @Test
    @DisplayName("Không tự đổi được vai trò của chính mình, kể cả khi có manage_users_roles")
    void cannotChangeOwnRole() throws Exception {
        String adminEmail = "esc_admin_" + UUID.randomUUID() + "@autocut.ai";
        String mgrEmail = "esc_mgr_" + UUID.randomUUID() + "@autocut.ai";
        mkUser(adminEmail, "ADMIN", "AdminPass123");
        UserEntity mgr = mkUser(mgrEmail, "INSTRUCTOR", "ManagerPass123");

        String adminToken = login(adminEmail, "AdminPass123");
        String mgrToken = managerToken(adminToken, mgr);

        // Trước khi vá: HTTP 200 và role thành ADMIN (đã kiểm chứng ngược).
        mvc.perform(patch("/api/v1/admin/users/" + mgr.getId() + "/role")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CANNOT_CHANGE_OWN_ROLE"));

        Assertions.assertEquals("QUAN_LY_NGUOI_DUNG",
                userRepository.findById(mgr.getId()).orElseThrow().getRole(),
                "Vai trò trong DB không được thay đổi");
    }

    @Test
    @DisplayName("Người có manage_users_roles không cấp được vai trò ADMIN cho người khác")
    void cannotAssignAdminToOthers() throws Exception {
        String adminEmail = "esc2_admin_" + UUID.randomUUID() + "@autocut.ai";
        String mgrEmail = "esc2_mgr_" + UUID.randomUUID() + "@autocut.ai";
        String victimEmail = "esc2_victim_" + UUID.randomUUID() + "@autocut.ai";
        mkUser(adminEmail, "ADMIN", "AdminPass123");
        UserEntity mgr = mkUser(mgrEmail, "INSTRUCTOR", "ManagerPass123");
        UserEntity victim = mkUser(victimEmail, "INSTRUCTOR", "VictimPass123");

        String adminToken = login(adminEmail, "AdminPass123");
        String mgrToken = managerToken(adminToken, mgr);

        // Nâng người khác lên ADMIN cũng là leo thang: manager có thể tạo đồng phạm.
        mvc.perform(patch("/api/v1/admin/users/" + victim.getId() + "/role")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CANNOT_ASSIGN_ADMIN"));

        Assertions.assertEquals("INSTRUCTOR",
                userRepository.findById(victim.getId()).orElseThrow().getRole());
    }

    @Test
    @DisplayName("Người có manage_users_roles không tạo được vai trò chứa quyền mình không có")
    void cannotCreateRoleWithPermissionsYouLack() throws Exception {
        String adminEmail = "esc3_admin_" + UUID.randomUUID() + "@autocut.ai";
        String mgrEmail = "esc3_mgr_" + UUID.randomUUID() + "@autocut.ai";
        mkUser(adminEmail, "ADMIN", "AdminPass123");
        UserEntity mgr = mkUser(mgrEmail, "INSTRUCTOR", "ManagerPass123");

        String adminToken = login(adminEmail, "AdminPass123");
        String mgrToken = managerToken(adminToken, mgr);

        // manager chỉ có manage_users_roles, không có export_video / ai_analyze.
        mvc.perform(post("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Role vuot quyen",
                                  "description": "Thu cap quyen khong co",
                                  "visibility": ["view_studio"],
                                  "features": ["manage_users_roles", "export_video", "ai_analyze"]
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CANNOT_GRANT_MISSING_PERMISSION"));
    }

    @Test
    @DisplayName("ADMIN thật thì vẫn đổi được vai trò người khác, cấp ADMIN được")
    void realAdminStillWorks() throws Exception {
        String adminEmail = "esc4_admin_" + UUID.randomUUID() + "@autocut.ai";
        String otherEmail = "esc4_other_" + UUID.randomUUID() + "@autocut.ai";
        mkUser(adminEmail, "ADMIN", "AdminPass123");
        UserEntity other = mkUser(otherEmail, "INSTRUCTOR", "OtherPass123");

        String adminToken = login(adminEmail, "AdminPass123");

        mvc.perform(patch("/api/v1/admin/users/" + other.getId() + "/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"EDITOR\"}"))
                .andExpect(status().isOk());

        Assertions.assertEquals("EDITOR",
                userRepository.findById(other.getId()).orElseThrow().getRole());

        // Cấp ADMIN cho người khác: hợp lệ vì người gọi đúng là ADMIN.
        mvc.perform(patch("/api/v1/admin/users/" + other.getId() + "/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk());

        Assertions.assertEquals("ADMIN",
                userRepository.findById(other.getId()).orElseThrow().getRole());
    }
}
