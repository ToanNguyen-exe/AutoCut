package com.autocut.auth;

import com.autocut.entity.SystemRoleEntity;
import com.autocut.repository.SystemRoleRepository;
import com.autocut.repository.UserRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;

class RolePermissionServiceTest {

    private SystemRoleRepository roleRepository;
    private UserRepository userRepository;
    private RolePermissionService service;

    @BeforeEach
    void setUp() {
        roleRepository = Mockito.mock(SystemRoleRepository.class);
        userRepository = Mockito.mock(UserRepository.class);
        service = new RolePermissionService(roleRepository, userRepository);
    }

    @Test
    @DisplayName("Tạo role mới tự chuẩn hóa mã từ tên tiếng Việt và lưu đúng tập quyền hiển thị + tính năng")
    void createRole_normalizesCodeAndValidatesPermissions() {
        Mockito.when(roleRepository.findByCodeIgnoreCase("TRO_GIANG_AI")).thenReturn(Optional.empty());
        Mockito.when(roleRepository.save(Mockito.any(SystemRoleEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        RolePermissionService.RoleView created = service.createRole(
                null,
                "Trợ giảng AI",
                "Hỗ trợ bóc băng và duyệt phân đoạn",
                List.of(RolePermissionCatalog.VIEW_STUDIO, RolePermissionCatalog.VIEW_TIMELINE),
                List.of(RolePermissionCatalog.FEATURE_AI_ANALYZE, RolePermissionCatalog.FEATURE_AI_CHAT)
        );

        Assertions.assertEquals("TRO_GIANG_AI", created.code());
        Assertions.assertFalse(created.systemDefault());
        Assertions.assertEquals(
                List.of(RolePermissionCatalog.VIEW_STUDIO, RolePermissionCatalog.VIEW_TIMELINE),
                created.visibility()
        );
        Assertions.assertEquals(
                List.of(RolePermissionCatalog.FEATURE_AI_ANALYZE, RolePermissionCatalog.FEATURE_AI_CHAT),
                created.features()
        );
    }

    @Test
    @DisplayName("Chặn tạo role trùng mã hoặc chứa khóa quyền không hợp lệ")
    void createRole_rejectsDuplicatesAndUnknownPermissions() {
        SystemRoleEntity existing = new SystemRoleEntity("EDITOR", "Biên tập", "", true, "[]", "[]");
        Mockito.when(roleRepository.findByCodeIgnoreCase("EDITOR")).thenReturn(Optional.of(existing));

        AuthException dup = Assertions.assertThrows(AuthException.class, () ->
                service.createRole("editor", "Biên tập 2", "", List.of(), List.of()));
        Assertions.assertEquals("ROLE_ALREADY_EXISTS", dup.getCode());

        Mockito.when(roleRepository.findByCodeIgnoreCase("CUSTOM_X")).thenReturn(Optional.empty());
        AuthException badPerm = Assertions.assertThrows(AuthException.class, () ->
                service.createRole("CUSTOM_X", "Custom X", "", List.of("hack_view"), List.of()));
        Assertions.assertEquals(HttpStatus.BAD_REQUEST, badPerm.getStatus());
        Assertions.assertEquals("INVALID_PERMISSION", badPerm.getCode());
    }

    @Test
    @DisplayName("Bảo vệ role ADMIN không thể bị gỡ quyền view_admin hay manage_users_roles")
    void updateRole_preventsLockingOutAdmin() {
        SystemRoleEntity admin = new SystemRoleEntity(
                "ADMIN",
                "Quản trị viên",
                "",
                true,
                "[\"view_admin\"]",
                "[\"manage_users_roles\"]"
        );
        Mockito.when(roleRepository.findByCodeIgnoreCase("ADMIN")).thenReturn(Optional.of(admin));

        AuthException ex = Assertions.assertThrows(AuthException.class, () ->
                service.updateRole(
                        "ADMIN",
                        "Quản trị viên",
                        "",
                        List.of(RolePermissionCatalog.VIEW_STUDIO),
                        List.of(RolePermissionCatalog.FEATURE_UPLOAD_VIDEO)
                ));
        Assertions.assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        Assertions.assertEquals("CANNOT_LOCK_ADMIN", ex.getCode());
    }

    @Test
    @DisplayName("Không cho xóa role hệ thống mặc định hoặc role đang có user sử dụng")
    void deleteRole_blocksSystemAndInUseRoles() {
        SystemRoleEntity viewer = new SystemRoleEntity("VIEWER", "Người xem", "", true, "[]", "[]");
        Mockito.when(roleRepository.findByCodeIgnoreCase("VIEWER")).thenReturn(Optional.of(viewer));

        AuthException sysEx = Assertions.assertThrows(AuthException.class, () -> service.deleteRole("VIEWER"));
        Assertions.assertEquals("CANNOT_DELETE_SYSTEM_ROLE", sysEx.getCode());

        SystemRoleEntity custom = new SystemRoleEntity("QC_TEAM", "Kiểm duyệt", "", false, "[]", "[]");
        Mockito.when(roleRepository.findByCodeIgnoreCase("QC_TEAM")).thenReturn(Optional.of(custom));
        Mockito.when(userRepository.countByRoleIgnoreCase("QC_TEAM")).thenReturn(3L);

        AuthException inUseEx = Assertions.assertThrows(AuthException.class, () -> service.deleteRole("QC_TEAM"));
        Assertions.assertEquals("ROLE_IN_USE", inUseEx.getCode());

        Mockito.when(userRepository.countByRoleIgnoreCase("QC_TEAM")).thenReturn(0L);
        service.deleteRole("QC_TEAM");
        Mockito.verify(roleRepository).delete(custom);
    }

    @Test
    @DisplayName("Kiểm tra quyền tính năng ném 403 FORBIDDEN_ACTION khi role bị bỏ tích tính năng")
    void requireFeature_enforcesRoleCheckboxes() {
        SystemRoleEntity qaRole = new SystemRoleEntity(
                "QA_ONLY",
                "Chỉ duyệt",
                "",
                false,
                "[\"view_studio\",\"view_review_table\"]",
                "[\"export_json\"]"
        );
        Mockito.when(roleRepository.findByCodeIgnoreCase("QA_ONLY")).thenReturn(Optional.of(qaRole));

        AuthPrincipal qaPrincipal = new AuthPrincipal(99L, "qa@autocut.ai", "QA_ONLY", false, "jti-99");
        Assertions.assertDoesNotThrow(() -> service.requireFeature(qaPrincipal, RolePermissionCatalog.FEATURE_EXPORT_JSON));

        AuthException denied = Assertions.assertThrows(AuthException.class, () ->
                service.requireFeature(qaPrincipal, RolePermissionCatalog.FEATURE_AI_ANALYZE));
        Assertions.assertEquals(HttpStatus.FORBIDDEN, denied.getStatus());
        Assertions.assertEquals("FORBIDDEN_ACTION", denied.getCode());

        // Guest mode (principal == null) giữ nguyên tương thích F06
        Assertions.assertDoesNotThrow(() -> service.requireFeature(null, RolePermissionCatalog.FEATURE_AI_ANALYZE));
    }
}
