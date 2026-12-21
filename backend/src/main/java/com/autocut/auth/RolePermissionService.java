package com.autocut.auth;

import com.autocut.entity.SystemRoleEntity;
import com.autocut.repository.SystemRoleRepository;
import com.autocut.repository.UserRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Quản lý danh sách Role tùy chỉnh và đánh giá quyền hiển thị / tính năng của từng vai trò.
 */
@Service
public class RolePermissionService {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^A-Z0-9]+");
    private static final int MAX_ROLE_CODE_LEN = 50;

    public record RoleView(
            String code,
            String name,
            String description,
            boolean systemDefault,
            List<String> visibility,
            List<String> features,
            long userCount
    ) {
    }

    private final SystemRoleRepository roleRepository;
    private final UserRepository userRepository;

    public RolePermissionService(SystemRoleRepository roleRepository, UserRepository userRepository) {
        this.roleRepository = roleRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<RoleView> listRoles() {
        Map<String, Long> userCounts = new LinkedHashMap<>();
        userRepository.findAll().forEach(u -> {
            String code = normalizeExistingRoleCode(u.getRole());
            userCounts.merge(code, 1L, Long::sum);
        });

        List<SystemRoleEntity> rows = roleRepository.findAllByOrderByIsSystemDescCreatedAtAsc();
        return rows.stream()
                .map(r -> toRoleView(r, userCounts.getOrDefault(r.getCode().toUpperCase(Locale.ROOT), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean roleExists(String roleCode) {
        String normalized = normalizeExistingRoleCode(roleCode);
        if (normalized.isEmpty()) {
            return false;
        }
        return roleRepository.findByCodeIgnoreCase(normalized).isPresent();
    }

    @Transactional(readOnly = true)
    public RolePermissionCatalog.RolePermissionsSet permissionsForRole(String rawRoleCode) {
        String code = normalizeExistingRoleCode(rawRoleCode);
        if (code.isEmpty()) {
            code = "INSTRUCTOR";
        }
        if ("ADMIN".equals(code)) {
            return RolePermissionCatalog.DEFAULT_BY_ROLE.get("ADMIN");
        }

        Optional<SystemRoleEntity> entityOpt = roleRepository.findByCodeIgnoreCase(code);
        if (entityOpt.isPresent()) {
            SystemRoleEntity entity = entityOpt.get();
            List<String> vis = RolePermissionCatalog.filterKnownKeys(
                    readJsonList(entity.getVisibilityJson()),
                    RolePermissionCatalog.ALL_VISIBILITY_KEYS
            );
            List<String> feat = RolePermissionCatalog.filterKnownKeys(
                    readJsonList(entity.getFeaturesJson()),
                    RolePermissionCatalog.ALL_FEATURE_KEYS
            );
            return new RolePermissionCatalog.RolePermissionsSet(vis, feat);
        }

        return RolePermissionCatalog.DEFAULT_BY_ROLE.getOrDefault(
                code,
                RolePermissionCatalog.DEFAULT_BY_ROLE.get("INSTRUCTOR")
        );
    }

    @Transactional(readOnly = true)
    public String displayNameForRole(String rawRoleCode) {
        String code = normalizeExistingRoleCode(rawRoleCode);
        return roleRepository.findByCodeIgnoreCase(code)
                .map(SystemRoleEntity::getName)
                .orElse(code);
    }

    @Transactional(readOnly = true)
    public boolean hasFeature(AuthPrincipal principal, String featureKey) {
        if (principal == null) {
            return true;
        }
        if ("ADMIN".equalsIgnoreCase(principal.role())) {
            return true;
        }
        return permissionsForRole(principal.role()).features().contains(featureKey);
    }

    @Transactional(readOnly = true)
    public void requireFeature(AuthPrincipal principal, String featureKey) {
        if (principal == null) {
            return;
        }
        if (!hasFeature(principal, featureKey)) {
            throw new AuthException(
                    HttpStatus.FORBIDDEN,
                    "FORBIDDEN_ACTION",
                    "Vai trò hiện tại của bạn chưa được cấp quyền sử dụng tính năng này."
            );
        }
    }

    @Transactional(readOnly = true)
    public boolean canManageUsersRoles(AuthPrincipal principal) {
        if (principal == null) {
            return false;
        }
        if ("ADMIN".equalsIgnoreCase(principal.role())) {
            return true;
        }
        return permissionsForRole(principal.role())
                .features()
                .contains(RolePermissionCatalog.FEATURE_MANAGE_USERS_ROLES);
    }

    @Transactional(readOnly = true)
    public void requireAdminOrManagePermission(AuthPrincipal principal) {
        if (principal == null) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Chưa đăng nhập.");
        }
        if (!canManageUsersRoles(principal)) {
            throw new AuthException(
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED",
                    "Tài khoản không có quyền quản trị người dùng & phân quyền."
            );
        }
    }

    @Transactional
    public RoleView createRole(
            String rawCode,
            String rawName,
            String rawDescription,
            List<String> rawVisibility,
            List<String> rawFeatures) {
        return createRole(null, rawCode, rawName, rawDescription, rawVisibility, rawFeatures);
    }

    /**
     * Tạo vai trò mới, có kiểm quyền của người tạo.
     *
     * <p>Luật: không ai được cấp cho vai trò mới một quyền mà chính mình không có.
     * Không có luật này thì một vai trò chỉ có {@code manage_users_roles} tạo được
     * vai trò đủ 8 quyền, rồi tự gán cho mình — leo thang ngay trong một bước.
     *
     * <p>{@code caller == null} là đường gọi nội bộ (test, seed) — bỏ qua kiểm.
     */
    @Transactional
    public RoleView createRole(
            AuthPrincipal caller,
            String rawCode,
            String rawName,
            String rawDescription,
            List<String> rawVisibility,
            List<String> rawFeatures) {

        String name = rawName != null ? rawName.trim() : "";
        if (name.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_ROLE_NAME", "Tên vai trò không được để trống.");
        }
        if (name.length() > 100) {
            name = name.substring(0, 100);
        }

        String code = normalizeNewRoleCode(rawCode != null && !rawCode.isBlank() ? rawCode : name);
        if (code.isEmpty()) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Mã vai trò chỉ được chứa chữ và số.");
        }

        if (roleRepository.findByCodeIgnoreCase(code).isPresent()) {
            throw new AuthException(
                    HttpStatus.CONFLICT,
                    "ROLE_ALREADY_EXISTS",
                    "Mã vai trò '" + code + "' đã tồn tại."
            );
        }

        List<String> visibility = RolePermissionCatalog.validateVisibilityKeys(rawVisibility);
        List<String> features = RolePermissionCatalog.validateFeatureKeys(rawFeatures);

        // Chống leo thang: người tạo chỉ được cấp những quyền chính mình đang có.
        if (caller != null && !"ADMIN".equalsIgnoreCase(caller.role())) {
            RolePermissionCatalog.RolePermissionsSet own = permissionsForRole(caller.role());
            List<String> excess = new java.util.ArrayList<>();
            visibility.stream().filter(k -> !own.visibility().contains(k)).forEach(excess::add);
            features.stream().filter(k -> !own.features().contains(k)).forEach(excess::add);
            if (!excess.isEmpty()) {
                throw new AuthException(
                        HttpStatus.FORBIDDEN,
                        "CANNOT_GRANT_MISSING_PERMISSION",
                        "Không thể cấp quyền mà bạn không có: " + String.join(", ", excess)
                );
            }
        }

        SystemRoleEntity entity = new SystemRoleEntity(
                code,
                name,
                truncateDescription(rawDescription),
                false,
                writeJsonList(visibility),
                writeJsonList(features)
        );
        SystemRoleEntity saved = roleRepository.save(entity);
        return toRoleView(saved, 0L);
    }

    @Transactional
    public RoleView updateRole(
            String rawCode,
            String rawName,
            String rawDescription,
            List<String> rawVisibility,
            List<String> rawFeatures) {
        return updateRole(null, rawCode, rawName, rawDescription, rawVisibility, rawFeatures);
    }

    /** Sửa vai trò, có kiểm quyền của người sửa — cùng luật với {@link #createRole}. */
    @Transactional
    public RoleView updateRole(
            AuthPrincipal caller,
            String rawCode,
            String rawName,
            String rawDescription,
            List<String> rawVisibility,
            List<String> rawFeatures) {

        String code = normalizeExistingRoleCode(rawCode);
        SystemRoleEntity entity = roleRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new AuthException(
                        HttpStatus.NOT_FOUND,
                        "ROLE_NOT_FOUND",
                        "Không tìm thấy vai trò '" + code + "'."
                ));

        List<String> visibility = RolePermissionCatalog.validateVisibilityKeys(rawVisibility);
        List<String> features = RolePermissionCatalog.validateFeatureKeys(rawFeatures);

        // Cùng luật chống leo thang như createRole, nhưng chỉ xét phần THÊM VÀO.
        // Gỡ bớt quyền không làm tăng quyền của ai nên phải luôn cho phép — bản vá
        // trước so cả tập kết quả nên người quản lý không gỡ được quyền của role
        // khác, khiến màn hình "Quản lý tính năng" bấm Lưu là 403.
        if (caller != null && !"ADMIN".equalsIgnoreCase(caller.role())) {
            RolePermissionCatalog.RolePermissionsSet own = permissionsForRole(caller.role());
            List<String> previousVisibility = readJsonList(entity.getVisibilityJson());
            List<String> previousFeatures = readJsonList(entity.getFeaturesJson());

            List<String> excess = new java.util.ArrayList<>();
            visibility.stream()
                    .filter(k -> !previousVisibility.contains(k))
                    .filter(k -> !own.visibility().contains(k))
                    .forEach(excess::add);
            features.stream()
                    .filter(k -> !previousFeatures.contains(k))
                    .filter(k -> !own.features().contains(k))
                    .forEach(excess::add);
            if (!excess.isEmpty()) {
                throw new AuthException(
                        HttpStatus.FORBIDDEN,
                        "CANNOT_GRANT_MISSING_PERMISSION",
                        "Không thể cấp quyền mà bạn không có: " + String.join(", ", excess)
                );
            }

            // Không cho tự khoá mình: gỡ quyền vào khu quản trị khỏi chính vai trò
            // đang dùng là mất luôn đường vào /admin, và không tự cấp lại được vì
            // muốn cấp thì phải vào được khu quản trị trước.
            if (caller.role() != null && code.equalsIgnoreCase(caller.role().trim())) {
                boolean losesAdminView = previousVisibility.contains(RolePermissionCatalog.VIEW_ADMIN)
                        && !visibility.contains(RolePermissionCatalog.VIEW_ADMIN);
                boolean losesManage = previousFeatures.contains(RolePermissionCatalog.FEATURE_MANAGE_USERS_ROLES)
                        && !features.contains(RolePermissionCatalog.FEATURE_MANAGE_USERS_ROLES);
                if (losesAdminView || losesManage) {
                    throw new AuthException(
                            HttpStatus.BAD_REQUEST,
                            "CANNOT_LOCK_SELF_OUT",
                            "Không thể tự gỡ quyền truy cập Trang Quản trị khỏi vai trò của chính mình. "
                                    + "Nhờ quản trị viên khác thực hiện."
                    );
                }
            }
        }

        if ("ADMIN".equalsIgnoreCase(entity.getCode())) {
            boolean keepsAdminView = visibility.contains(RolePermissionCatalog.VIEW_ADMIN);
            boolean keepsManage = features.contains(RolePermissionCatalog.FEATURE_MANAGE_USERS_ROLES);
            if (!keepsAdminView || !keepsManage) {
                throw new AuthException(
                        HttpStatus.BAD_REQUEST,
                        "CANNOT_LOCK_ADMIN",
                        "Vai trò ADMIN phải luôn giữ quyền truy cập Trang Quản trị và Quản lý phân quyền."
                );
            }
            visibility = RolePermissionCatalog.ALL_VISIBILITY_KEYS;
            features = RolePermissionCatalog.ALL_FEATURE_KEYS;
        }

        if (rawName != null && !rawName.isBlank()) {
            String trimmedName = rawName.trim();
            entity.setName(trimmedName.length() > 100 ? trimmedName.substring(0, 100) : trimmedName);
        }
        if (rawDescription != null) {
            entity.setDescription(truncateDescription(rawDescription));
        }
        entity.setVisibilityJson(writeJsonList(visibility));
        entity.setFeaturesJson(writeJsonList(features));

        SystemRoleEntity saved = roleRepository.save(entity);
        long count = userRepository.countByRoleIgnoreCase(saved.getCode());
        return toRoleView(saved, count);
    }

    @Transactional
    public void deleteRole(String rawCode) {
        String code = normalizeExistingRoleCode(rawCode);
        SystemRoleEntity entity = roleRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new AuthException(
                        HttpStatus.NOT_FOUND,
                        "ROLE_NOT_FOUND",
                        "Không tìm thấy vai trò '" + code + "'."
                ));

        if (Boolean.TRUE.equals(entity.getIsSystem())) {
            throw new AuthException(
                    HttpStatus.BAD_REQUEST,
                    "CANNOT_DELETE_SYSTEM_ROLE",
                    "Không thể xóa vai trò mặc định của hệ thống."
            );
        }

        long assignedCount = userRepository.countByRoleIgnoreCase(entity.getCode());
        if (assignedCount > 0) {
            throw new AuthException(
                    HttpStatus.BAD_REQUEST,
                    "ROLE_IN_USE",
                    "Đang có " + assignedCount + " người dùng sử dụng vai trò này. Vui lòng chuyển vai trò của họ trước khi xóa."
            );
        }

        roleRepository.delete(entity);
    }

    static String normalizeNewRoleCode(String input) {
        if (input == null) {
            return "";
        }
        String folded = input
                .replace('đ', 'd')
                .replace('Đ', 'D');
        folded = Normalizer.normalize(folded, Normalizer.Form.NFD);
        folded = COMBINING_MARKS.matcher(folded).replaceAll("");
        String upper = folded.trim().toUpperCase(Locale.ROOT);
        String sanitized = NON_ALNUM.matcher(upper).replaceAll("_")
                .replaceAll("^_+|_+$", "");
        if (sanitized.length() > MAX_ROLE_CODE_LEN) {
            sanitized = sanitized.substring(0, MAX_ROLE_CODE_LEN).replaceAll("_+$", "");
        }
        return sanitized;
    }

    private static String normalizeExistingRoleCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        return "MEMBER".equals(trimmed) ? "INSTRUCTOR" : trimmed;
    }

    private static String truncateDescription(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        return trimmed.length() > 255 ? trimmed.substring(0, 255) : trimmed;
    }

    private static List<String> readJsonList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = JSON.readValue(json, STRING_LIST_TYPE);
            return parsed != null ? parsed : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String writeJsonList(List<String> items) {
        try {
            return JSON.writeValueAsString(items != null ? items : List.of());
        } catch (Exception e) {
            throw new IllegalStateException("Không thể mã hóa danh sách quyền.", e);
        }
    }

    private static RoleView toRoleView(SystemRoleEntity entity, long userCount) {
        List<String> visibility = RolePermissionCatalog.filterKnownKeys(
                readJsonList(entity.getVisibilityJson()),
                RolePermissionCatalog.ALL_VISIBILITY_KEYS
        );
        List<String> features = RolePermissionCatalog.filterKnownKeys(
                readJsonList(entity.getFeaturesJson()),
                RolePermissionCatalog.ALL_FEATURE_KEYS
        );
        return new RoleView(
                entity.getCode(),
                entity.getName(),
                entity.getDescription(),
                Boolean.TRUE.equals(entity.getIsSystem()),
                visibility,
                features,
                userCount
        );
    }
}
