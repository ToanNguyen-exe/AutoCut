package com.autocut.auth;

import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Danh mục chuẩn toàn bộ quyền hiển thị màn hình và quyền sử dụng tính năng của AutoCut.
 */
public final class RolePermissionCatalog {

    // --- Quyền hiển thị màn hình / khu vực ---
    public static final String VIEW_STUDIO = "view_studio";
    public static final String VIEW_REVIEW_TABLE = "view_review_table";
    public static final String VIEW_LIBRARY = "view_library";
    public static final String VIEW_AI_CHAT = "view_ai_chat";
    public static final String VIEW_TIMELINE = "view_timeline";
    public static final String VIEW_TRANSCRIPT = "view_transcript";
    public static final String VIEW_ADMIN = "view_admin";

    // --- Quyền sử dụng tính năng ---
    public static final String FEATURE_UPLOAD_VIDEO = "upload_video";
    public static final String FEATURE_AI_ANALYZE = "ai_analyze";
    public static final String FEATURE_AI_CHAT = "ai_chat";
    public static final String FEATURE_EDIT_SEGMENTS = "edit_segments";
    public static final String FEATURE_SAVE_PROJECT = "save_project";
    public static final String FEATURE_EXPORT_VIDEO = "export_video";
    public static final String FEATURE_EXPORT_JSON = "export_json";
    public static final String FEATURE_MANAGE_USERS_ROLES = "manage_users_roles";

    public record PermissionItem(String key, String label, String description, String category) {
    }

    public record RolePermissionsSet(List<String> visibility, List<String> features) {
    }

    public static final List<PermissionItem> VISIBILITY_ITEMS = List.of(
            new PermissionItem(
                    VIEW_STUDIO,
                    "Màn hình Studio dựng video",
                    "Hiển thị không gian dựng chính gồm trình phát video và khu vực làm việc",
                    "visibility"
            ),
            new PermissionItem(
                    VIEW_REVIEW_TABLE,
                    "Bảng duyệt phân đoạn (B9)",
                    "Hiển thị tab Bảng duyệt chi tiết phân đoạn và thẻ thống kê",
                    "visibility"
            ),
            new PermissionItem(
                    VIEW_LIBRARY,
                    "Kho video dự án",
                    "Hiển thị cột danh sách và ngăn kéo Kho video dự án",
                    "visibility"
            ),
            new PermissionItem(
                    VIEW_AI_CHAT,
                    "Khung Trợ lý AI Chatbox",
                    "Hiển thị bảng Trợ lý AI bên phải trong không gian Studio",
                    "visibility"
            ),
            new PermissionItem(
                    VIEW_TIMELINE,
                    "Thanh Timeline & Sóng âm",
                    "Hiển thị track phân đoạn, sóng âm và thanh điều khiển phát video",
                    "visibility"
            ),
            new PermissionItem(
                    VIEW_TRANSCRIPT,
                    "Transcript & Chi tiết phân đoạn",
                    "Hiển thị ngăn tra cứu lời thoại Whisper và hộp thoại chi tiết đoạn",
                    "visibility"
            ),
            new PermissionItem(
                    VIEW_ADMIN,
                    "Trang Quản trị hệ thống (/admin)",
                    "Hiển thị nút Quản trị trên Header và cho phép mở giao diện /admin",
                    "visibility"
            )
    );

    public static final List<PermissionItem> FEATURE_ITEMS = List.of(
            new PermissionItem(
                    FEATURE_UPLOAD_VIDEO,
                    "Thêm & Upload video mới",
                    "Cho phép mở hộp thoại Thêm Video và tải video từ máy hoặc URL lên hệ thống",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_AI_ANALYZE,
                    "Phân tích AI & Bóc băng giọng nói",
                    "Cho phép chạy Phân tích AI / Chạy lại AI (Whisper + LLM chia đoạn)",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_AI_CHAT,
                    "Trò chuyện với Trợ lý AI Chatbox",
                    "Cho phép gửi câu hỏi và yêu cầu tới Trợ lý AI Chatbox (/api/v1/ai/chat)",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_EDIT_SEGMENTS,
                    "Chỉnh sửa phân đoạn & Timeline",
                    "Cho phép cắt, gộp, đổi tên, xóa phân đoạn và áp dụng chỉnh sửa trên timeline/bảng",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_SAVE_PROJECT,
                    "Lưu dự án lên Server & R2",
                    "Cho phép nhấn Lưu (Ctrl+S) để đồng bộ phân đoạn và trạng thái dự án",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_EXPORT_VIDEO,
                    "Cắt, Ghép & Export Video MP4/ZIP",
                    "Cho phép render xuất video MP4, gộp các clip đã chọn và tải về máy",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_EXPORT_JSON,
                    "Xuất tệp cấu trúc JSON",
                    "Cho phép tải xuống tệp segments.json từ thanh công cụ",
                    "feature"
            ),
            new PermissionItem(
                    FEATURE_MANAGE_USERS_ROLES,
                    "Quản lý User, Role & API Key AI",
                    "Cho phép gọi API quản trị người dùng, tạo/sửa Role và cấu hình API Key AI",
                    "feature"
            )
    );

    public static final List<String> ALL_VISIBILITY_KEYS = VISIBILITY_ITEMS.stream()
            .map(PermissionItem::key)
            .toList();

    public static final List<String> ALL_FEATURE_KEYS = FEATURE_ITEMS.stream()
            .map(PermissionItem::key)
            .toList();

    private static final Set<String> VALID_VISIBILITY = Set.copyOf(ALL_VISIBILITY_KEYS);
    private static final Set<String> VALID_FEATURES = Set.copyOf(ALL_FEATURE_KEYS);

    public static final Map<String, RolePermissionsSet> DEFAULT_BY_ROLE = createDefaultMap();

    private RolePermissionCatalog() {
    }

    private static Map<String, RolePermissionsSet> createDefaultMap() {
        Map<String, RolePermissionsSet> map = new LinkedHashMap<>();
        map.put("ADMIN", new RolePermissionsSet(ALL_VISIBILITY_KEYS, ALL_FEATURE_KEYS));
        map.put("INSTRUCTOR", new RolePermissionsSet(
                List.of(VIEW_STUDIO, VIEW_REVIEW_TABLE, VIEW_LIBRARY, VIEW_AI_CHAT, VIEW_TIMELINE, VIEW_TRANSCRIPT),
                List.of(
                        FEATURE_UPLOAD_VIDEO,
                        FEATURE_AI_ANALYZE,
                        FEATURE_AI_CHAT,
                        FEATURE_EDIT_SEGMENTS,
                        FEATURE_SAVE_PROJECT,
                        FEATURE_EXPORT_VIDEO,
                        FEATURE_EXPORT_JSON
                )
        ));
        map.put("EDITOR", new RolePermissionsSet(
                List.of(VIEW_STUDIO, VIEW_REVIEW_TABLE, VIEW_LIBRARY, VIEW_AI_CHAT, VIEW_TIMELINE, VIEW_TRANSCRIPT),
                List.of(
                        FEATURE_AI_ANALYZE,
                        FEATURE_AI_CHAT,
                        FEATURE_EDIT_SEGMENTS,
                        FEATURE_SAVE_PROJECT,
                        FEATURE_EXPORT_VIDEO,
                        FEATURE_EXPORT_JSON
                )
        ));
        map.put("VIEWER", new RolePermissionsSet(
                List.of(VIEW_STUDIO, VIEW_REVIEW_TABLE, VIEW_LIBRARY, VIEW_TIMELINE, VIEW_TRANSCRIPT),
                List.of(FEATURE_EXPORT_JSON)
        ));
        return Map.copyOf(map);
    }

    public static List<String> sanitizeKeys(List<String> requested, Set<String> allowed, List<String> canonicalOrder) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        Set<String> accepted = new LinkedHashSet<>();
        for (String item : requested) {
            if (item == null) {
                continue;
            }
            String trimmed = item.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!allowed.contains(trimmed)) {
                throw new AuthException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_PERMISSION",
                        "Khóa quyền không hợp lệ: " + trimmed
                );
            }
            accepted.add(trimmed);
        }
        List<String> ordered = new ArrayList<>();
        for (String key : canonicalOrder) {
            if (accepted.contains(key)) {
                ordered.add(key);
            }
        }
        return List.copyOf(ordered);
    }

    public static List<String> validateVisibilityKeys(List<String> keys) {
        return sanitizeKeys(keys, VALID_VISIBILITY, ALL_VISIBILITY_KEYS);
    }

    public static List<String> validateFeatureKeys(List<String> keys) {
        return sanitizeKeys(keys, VALID_FEATURES, ALL_FEATURE_KEYS);
    }

    public static List<String> filterKnownKeys(List<String> rawKeys, List<String> canonicalOrder) {
        if (rawKeys == null || rawKeys.isEmpty()) {
            return List.of();
        }
        Set<String> rawSet = rawKeys.stream()
                .filter(k -> k != null && !k.isBlank())
                .map(String::trim)
                .collect(Collectors.toSet());
        return canonicalOrder.stream().filter(rawSet::contains).toList();
    }

    public static Map<String, Object> catalogDto() {
        return Map.of(
                "visibility", VISIBILITY_ITEMS,
                "features", FEATURE_ITEMS
        );
    }
}
