package com.autocut.controller;

import com.autocut.audit.AuditAction;
import com.autocut.audit.AuditService;
import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.RolePermissionCatalog;
import com.autocut.auth.RolePermissionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Endpoints quản trị vai trò (Role) và ma trận quyền hiển thị / tính năng của từng role.
 */
@RestController
@RequestMapping("/api/v1/admin/roles")
public class AdminRoleController {

    private final RolePermissionService rolePermissionService;
    private AuditService auditService;

    public AdminRoleController(RolePermissionService rolePermissionService) {
        this.rolePermissionService = rolePermissionService;
    }

    @Autowired(required = false)
    public void setAuditService(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listRoles(@AuthenticationPrincipal AuthPrincipal principal) {
        rolePermissionService.requireAdminOrManagePermission(principal);
        return ResponseEntity.ok(Map.of(
                "roles", rolePermissionService.listRoles().stream().map(AdminRoleController::toRoleDto).toList(),
                "catalog", RolePermissionCatalog.catalogDto()
        ));
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createRole(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestBody(required = false) Map<String, Object> body) {

        rolePermissionService.requireAdminOrManagePermission(principal);
        if (body == null) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Thiếu thông tin vai trò.");
        }

        String code = stringOrNull(body.get("code"));
        String name = stringOrNull(body.get("name"));
        String description = stringOrNull(body.get("description"));
        List<String> visibility = readStringList(body.get("visibility"));
        List<String> features = readStringList(body.get("features"));

        RolePermissionService.RoleView created = rolePermissionService.createRole(
                principal, code, name, description, visibility, features
        );
        if (auditService != null) {
            auditService.record(principal, AuditAction.USER_ROLE_CHANGED, "ROLE", created.code(),
                    Map.of("operation", "create-role", "name", created.name()));
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "status", "SUCCESS",
                "role", toRoleDto(created)
        ));
    }

    @PutMapping("/{code}")
    public ResponseEntity<Map<String, Object>> updateRole(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("code") String code,
            @RequestBody(required = false) Map<String, Object> body) {

        rolePermissionService.requireAdminOrManagePermission(principal);
        if (body == null) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Thiếu dữ liệu cập nhật vai trò.");
        }

        String name = stringOrNull(body.get("name"));
        String description = body.containsKey("description") ? stringOrEmpty(body.get("description")) : null;
        List<String> visibility = readStringList(body.get("visibility"));
        List<String> features = readStringList(body.get("features"));

        RolePermissionService.RoleView updated = rolePermissionService.updateRole(
                principal, code, name, description, visibility, features
        );
        if (auditService != null) {
            auditService.record(principal, AuditAction.USER_ROLE_CHANGED, "ROLE", updated.code(),
                    Map.of(
                            "operation", "update-role",
                            "visibilityCount", updated.visibility().size(),
                            "featureCount", updated.features().size()
                    ));
        }

        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "role", toRoleDto(updated)
        ));
    }

    @DeleteMapping("/{code}")
    public ResponseEntity<Map<String, Object>> deleteRole(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("code") String code) {

        rolePermissionService.requireAdminOrManagePermission(principal);
        rolePermissionService.deleteRole(code);
        if (auditService != null) {
            auditService.record(principal, AuditAction.USER_ROLE_CHANGED, "ROLE", code,
                    Map.of("operation", "delete-role"));
        }

        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "code", code.trim().toUpperCase()
        ));
    }

    private static Map<String, Object> toRoleDto(RolePermissionService.RoleView view) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("code", view.code());
        dto.put("name", view.name());
        dto.put("description", view.description());
        dto.put("systemDefault", view.systemDefault());
        dto.put("visibility", view.visibility());
        dto.put("features", view.features());
        dto.put("userCount", view.userCount());
        return dto;
    }

    private static String stringOrNull(Object raw) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw).trim();
        return s.isEmpty() ? null : s;
    }

    private static String stringOrEmpty(Object raw) {
        return raw == null ? "" : String.valueOf(raw).trim();
    }

    private static List<String> readStringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }
}
