package com.autocut.controller;

import com.autocut.audit.AuditAction;
import com.autocut.audit.AuditService;
import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.RolePermissionService;
import com.autocut.entity.UserEntity;
import com.autocut.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Endpoints quản trị người dùng & phân quyền hệ thống (chỉ ADMIN).
 */
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    public static final Set<String> VALID_ROLES = Set.of("ADMIN", "INSTRUCTOR", "EDITOR", "VIEWER");

    private final UserRepository userRepository;
    private RolePermissionService rolePermissionService;
    private AuditService auditService;

    public AdminUserController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Autowired(required = false)
    public void setRolePermissionService(RolePermissionService rolePermissionService) {
        this.rolePermissionService = rolePermissionService;
    }

    @Autowired(required = false)
    public void setAuditService(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listUsers(@AuthenticationPrincipal AuthPrincipal principal) {
        requireAdminOrManage(principal);
        List<Map<String, Object>> users = userRepository.findAll().stream()
                .sorted(Comparator.comparing(UserEntity::getId, Comparator.nullsLast(Long::compareTo)))
                .map(AdminUserController::toAdminUserDto)
                .toList();
        return ResponseEntity.ok(Map.of("users", users));
    }

    @PatchMapping("/{id}/role")
    @Transactional
    public ResponseEntity<Map<String, Object>> updateUserRole(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("id") Long userId,
            @RequestBody(required = false) Map<String, Object> body) {

        requireAdminOrManage(principal);

        String rawRole = body != null && body.get("role") != null ? String.valueOf(body.get("role")) : "";
        String normalizedRole = rawRole.trim().toUpperCase(Locale.ROOT);

        boolean validRole = rolePermissionService != null
                ? rolePermissionService.roleExists(normalizedRole)
                : VALID_ROLES.contains(normalizedRole);
        if (!validRole) {
            throw new AuthException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_ROLE",
                    "Vai trò '" + normalizedRole + "' không tồn tại trong hệ thống."
            );
        }

        UserEntity target = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException(
                        HttpStatus.NOT_FOUND,
                        "USER_NOT_FOUND",
                        "Không tìm thấy người dùng."
                ));

        boolean currentlyAdmin = "ADMIN".equalsIgnoreCase(normalizeStoredRole(target.getRole()));
        if (currentlyAdmin && !"ADMIN".equals(normalizedRole)) {
            long activeAdmins = userRepository.findAll().stream()
                    .filter(u -> Boolean.TRUE.equals(u.getIsActive()))
                    .filter(u -> "ADMIN".equalsIgnoreCase(normalizeStoredRole(u.getRole())))
                    .count();
            if (principal.userId().equals(target.getId()) || activeAdmins <= 1) {
                throw new AuthException(
                        HttpStatus.BAD_REQUEST,
                        "CANNOT_DEMOTE_LAST_ADMIN",
                        "Không thể tự hạ quyền hoặc hạ quyền quản trị viên cuối cùng của hệ thống."
                );
            }
        }

        // F02: chặn leo thang quyền. Đặt SAU chốt "admin cuối cùng" để ca nguy hiểm
        // nhất vẫn trả đúng mã CANNOT_DEMOTE_LAST_ADMIN.
        // Lỗ hổng gốc: người có manage_users_roles (không phải ADMIN) PATCH role của
        // chính mình thành ADMIN là lên toàn quyền; đã tái hiện được trước khi vá.
        if (principal != null && principal.userId() != null
                && principal.userId().equals(target.getId())) {
            throw new AuthException(
                    HttpStatus.FORBIDDEN,
                    "CANNOT_CHANGE_OWN_ROLE",
                    "Không thể tự đổi vai trò của chính mình. Nhờ quản trị viên khác thực hiện."
            );
        }

        String previousRole = normalizeStoredRole(target.getRole());

        // Chỉ ADMIN thật mới được cấp/thu role ADMIN. Người có manage_users_roles vẫn
        // quản lý được user thường, nhưng không đụng tới ADMIN — nếu không thì quyền
        // đó ngang với ADMIN mà không ai gọi tên.
        boolean callerIsSystemAdmin = principal != null && "ADMIN".equalsIgnoreCase(principal.role());
        if ("ADMIN".equals(normalizedRole) && !callerIsSystemAdmin
                && !"ADMIN".equals(previousRole)) {
            throw new AuthException(
                    HttpStatus.FORBIDDEN,
                    "CANNOT_ASSIGN_ADMIN",
                    "Chỉ quản trị viên hệ thống mới được cấp vai trò ADMIN."
            );
        }


        target.setRole(normalizedRole);
        UserEntity saved = userRepository.save(target);
        if (auditService != null) {
            auditService.record(principal, AuditAction.USER_ROLE_CHANGED, "USER", saved.getId(),
                    Map.of("fromRole", previousRole, "toRole", normalizedRole));
        }
        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "user", toAdminUserDto(saved)
        ));
    }

    private void requireAdminOrManage(AuthPrincipal principal) {
        if (rolePermissionService != null) {
            rolePermissionService.requireAdminOrManagePermission(principal);
            return;
        }
        if (principal == null) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Chưa đăng nhập.");
        }
        if (!"ADMIN".equalsIgnoreCase(principal.role())) {
            throw new AuthException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Chỉ quản trị viên mới có quyền truy cập.");
        }
    }

    private static String normalizeStoredRole(String role) {
        if (role == null || role.isBlank() || "MEMBER".equalsIgnoreCase(role.trim())) {
            return "INSTRUCTOR";
        }
        return role.trim().toUpperCase(Locale.ROOT);
    }

    static Map<String, Object> toAdminUserDto(UserEntity user) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", user.getId());
        dto.put("email", user.getEmail());
        dto.put("full_name", user.getFullName() != null ? user.getFullName() : user.getEmail());
        dto.put("role", normalizeStoredRole(user.getRole()));
        dto.put("is_active", Boolean.TRUE.equals(user.getIsActive()));
        dto.put("storage_used_bytes", user.getStorageUsedBytes() != null ? user.getStorageUsedBytes() : 0L);
        dto.put("storage_limit_bytes", user.getStorageLimitBytes() != null ? user.getStorageLimitBytes() : 2147483648L);
        dto.put("last_login_at", user.getLastLoginAt());
        dto.put("created_at", user.getCreatedAt());
        return dto;
    }
}
