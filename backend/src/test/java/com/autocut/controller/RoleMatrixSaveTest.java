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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Người quản lý (có manage_users_roles, không phải ADMIN) sửa ma trận quyền.
 *
 * <p>Bản vá chống leo thang đầu tiên so cả tập kết quả với quyền của người gọi,
 * nên chặn luôn việc GỠ BỚT quyền — màn hình "Quản lý tính năng" bấm Lưu là 403.
 * Bộ test này giữ đúng ranh giới: gỡ thì được, thêm quyền mình không có thì không.
 */
@SpringBootTest
class RoleMatrixSaveTest {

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

    /** Dựng: ADMIN + một người quản lý (role QUAN_LY) + role GIAO_VIEN giàu quyền. */
    private String setupAndLoginManager() throws Exception {
        String adminEmail = "mx_admin_" + UUID.randomUUID() + "@autocut.ai";
        String mgrEmail = "mx_mgr_" + UUID.randomUUID() + "@autocut.ai";
        mk(adminEmail, "ADMIN", "AdminPass123");
        UserEntity mgr = mk(mgrEmail, "INSTRUCTOR", "ManagerPass123");

        String adminToken = login(adminEmail, "AdminPass123");

        mvc.perform(post("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Quan ly","description":"q",
                                 "visibility":["view_studio","view_admin"],
                                 "features":["manage_users_roles"]}
                                """))
                .andExpect(status().isCreated());

        mvc.perform(post("/api/v1/admin/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Giao vien","description":"g",
                                 "visibility":["view_studio"],
                                 "features":["ai_analyze","ai_chat"]}
                                """))
                .andExpect(status().isCreated());

        mvc.perform(patch("/api/v1/admin/users/" + mgr.getId() + "/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"QUAN_LY\"}"))
                .andExpect(status().isOk());

        return login(mgrEmail, "ManagerPass123");
    }

    private String featuresOf(String code) {
        return systemRoleRepository.findByCodeIgnoreCase(code)
                .map(SystemRoleEntity::getFeaturesJson).orElse("?");
    }

    @Test
    @DisplayName("Người quản lý GỠ được quyền của role khác dù mình không có quyền đó")
    void managerCanRemovePermissionFromAnotherRole() throws Exception {
        String mgrToken = setupAndLoginManager();

        // QUAN_LY không có ai_analyze; được phép gỡ ai_analyze khỏi GIAO_VIEN.
        mvc.perform(put("/api/v1/admin/roles/GIAO_VIEN")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Giao vien","description":"g",
                                 "visibility":["view_studio"],
                                 "features":["ai_chat"]}
                                """))
                .andExpect(status().isOk());

        Assertions.assertFalse(featuresOf("GIAO_VIEN").contains("ai_analyze"),
                "ai_analyze phải bị gỡ: " + featuresOf("GIAO_VIEN"));
        Assertions.assertTrue(featuresOf("GIAO_VIEN").contains("ai_chat"),
                "ai_chat phải được giữ nguyên: " + featuresOf("GIAO_VIEN"));
    }

    @Test
    @DisplayName("Người quản lý giữ nguyên quyền sẵn có của role khác thì lưu được")
    void managerCanKeepExistingPermissionsTheyDoNotOwn() throws Exception {
        String mgrToken = setupAndLoginManager();

        // Gửi lại nguyên tập cũ + đổi tên. Đây đúng là payload ma trận gửi lên.
        mvc.perform(put("/api/v1/admin/roles/GIAO_VIEN")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Giáo viên (đổi tên)","description":"g",
                                 "visibility":["view_studio"],
                                 "features":["ai_analyze","ai_chat"]}
                                """))
                .andExpect(status().isOk());

        Assertions.assertTrue(featuresOf("GIAO_VIEN").contains("ai_analyze"),
                "Quyền cũ phải còn: " + featuresOf("GIAO_VIEN"));
    }

    @Test
    @DisplayName("Người quản lý vẫn KHÔNG thêm được quyền mình không có")
    void managerCannotAddPermissionTheyLack() throws Exception {
        String mgrToken = setupAndLoginManager();

        mvc.perform(put("/api/v1/admin/roles/GIAO_VIEN")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Giao vien","description":"g",
                                 "visibility":["view_studio"],
                                 "features":["ai_analyze","ai_chat","export_video"]}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CANNOT_GRANT_MISSING_PERMISSION"));

        Assertions.assertFalse(featuresOf("GIAO_VIEN").contains("export_video"),
                "export_video không được lọt vào: " + featuresOf("GIAO_VIEN"));
    }

    @Test
    @DisplayName("Người quản lý không tự gỡ được quyền vào khu quản trị khỏi vai trò của chính mình")
    void managerCannotLockThemselvesOut() throws Exception {
        String mgrToken = setupAndLoginManager();

        // Bỏ view_admin khỏi QUAN_LY (vai trò của chính người gọi).
        mvc.perform(put("/api/v1/admin/roles/QUAN_LY")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Quan ly","description":"q",
                                 "visibility":["view_studio"],
                                 "features":["manage_users_roles"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("CANNOT_LOCK_SELF_OUT"));

        // Bỏ manage_users_roles cũng bị chặn.
        mvc.perform(put("/api/v1/admin/roles/QUAN_LY")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Quan ly","description":"q",
                                 "visibility":["view_studio","view_admin"],
                                 "features":[]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("CANNOT_LOCK_SELF_OUT"));

        Assertions.assertTrue(featuresOf("QUAN_LY").contains("manage_users_roles"),
                "manage_users_roles phải còn nguyên: " + featuresOf("QUAN_LY"));
    }

    @Test
    @DisplayName("Người quản lý vẫn sửa được vai trò của chính mình khi giữ nguyên quyền quản trị")
    void managerCanStillEditOwnRoleWhenKeepingAdminAccess() throws Exception {
        String mgrToken = setupAndLoginManager();

        mvc.perform(put("/api/v1/admin/roles/QUAN_LY")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Quan ly (doi ten)","description":"q",
                                 "visibility":["view_studio","view_admin"],
                                 "features":["manage_users_roles"]}
                                """))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Người quản lý không thêm được mục hiển thị mình không có")
    void managerCannotAddVisibilityTheyLack() throws Exception {
        String mgrToken = setupAndLoginManager();

        mvc.perform(put("/api/v1/admin/roles/GIAO_VIEN")
                        .header("Authorization", "Bearer " + mgrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Giao vien","description":"g",
                                 "visibility":["view_studio","view_library"],
                                 "features":["ai_analyze","ai_chat"]}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("CANNOT_GRANT_MISSING_PERMISSION"));
    }
}
