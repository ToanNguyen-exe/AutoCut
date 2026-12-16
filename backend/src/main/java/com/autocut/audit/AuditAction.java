package com.autocut.audit;

/**
 * Danh sách hành động được ghi nhật ký (F08 FR-1).
 *
 * <p>Giữ đúng mã như trong spec để cột {@code action} trong DB đọc được trực tiếp
 * mà không cần bảng ánh xạ; nhãn tiếng Việt nằm ở tầng hiển thị.
 */
public enum AuditAction {
    // Xác thực
    AUTH_LOGIN_SUCCESS,
    AUTH_LOGIN_FAILED,
    AUTH_LOGOUT,
    AUTH_PASSWORD_CHANGED,
    AUTH_TOKEN_REUSE_DETECTED,

    // Người dùng
    USER_CREATED,
    USER_ROLE_CHANGED,
    USER_DISABLED,

    // Video
    VIDEO_UPLOADED,
    VIDEO_ANALYZED,
    VIDEO_ACCESS_GRANTED,
    VIDEO_ACCESS_REVOKED,
    VIDEO_TRASHED,
    VIDEO_RESTORED,
    VIDEO_DELETED,

    // Biên tập
    SEGMENTS_SAVED,
    PROJECT_SAVED,

    // Xuất bản
    CUT_JOB_STARTED,
    CUT_JOB_FINISHED,
    CLIP_DOWNLOADED,
    ZIP_DOWNLOADED,
    CONCAT_CREATED,

    // Cấu hình
    AI_KEY_UPDATED,
    AI_KEY_DELETED
}
