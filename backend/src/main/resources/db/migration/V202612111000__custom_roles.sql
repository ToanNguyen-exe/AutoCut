-- Custom Roles & Dynamic UI/Feature Permissions (RBAC extension)
-- Chạy tương thích trên cả PostgreSQL (Neon) lẫn H2 MODE=PostgreSQL (FlywayBaselineTest).

CREATE TABLE IF NOT EXISTS system_roles (
    code            VARCHAR(50)              PRIMARY KEY,
    name            VARCHAR(100)             NOT NULL,
    description     VARCHAR(255)             NOT NULL DEFAULT '',
    is_system       BOOLEAN                  NOT NULL DEFAULT FALSE,
    visibility_json TEXT                     NOT NULL DEFAULT '[]',
    features_json   TEXT                     NOT NULL DEFAULT '[]',
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO system_roles (code, name, description, is_system, visibility_json, features_json)
SELECT v.code, v.name, v.description, v.is_system, v.visibility_json, v.features_json
FROM (VALUES
    (
        'ADMIN',
        'Quản trị viên (ADMIN)',
        'Toàn quyền quản lý người dùng, phân quyền Role, cấu hình AI và thao tác Studio',
        TRUE,
        '["view_studio","view_review_table","view_library","view_ai_chat","view_timeline","view_transcript","view_admin"]',
        '["upload_video","ai_analyze","ai_chat","edit_segments","save_project","export_video","export_json","manage_users_roles"]'
    ),
    (
        'INSTRUCTOR',
        'Giảng viên (INSTRUCTOR)',
        'Tải lên, phân tích AI, biên tập, chatbox AI và xuất video bài giảng',
        TRUE,
        '["view_studio","view_review_table","view_library","view_ai_chat","view_timeline","view_transcript"]',
        '["upload_video","ai_analyze","ai_chat","edit_segments","save_project","export_video","export_json"]'
    ),
    (
        'EDITOR',
        'Biên tập viên (EDITOR)',
        'Chỉnh sửa phân đoạn, chatbox AI và xuất video được cấp quyền',
        TRUE,
        '["view_studio","view_review_table","view_library","view_ai_chat","view_timeline","view_transcript"]',
        '["ai_analyze","ai_chat","edit_segments","save_project","export_video","export_json"]'
    ),
    (
        'VIEWER',
        'Người xem (VIEWER)',
        'Chỉ xem giao diện bài giảng, bảng duyệt và xuất file JSON mô tả',
        TRUE,
        '["view_studio","view_review_table","view_library","view_timeline","view_transcript"]',
        '["export_json"]'
    )
) AS v(code, name, description, is_system, visibility_json, features_json)
WHERE NOT EXISTS (SELECT 1 FROM system_roles sr WHERE sr.code = v.code);

ALTER TABLE users DROP CONSTRAINT IF EXISTS chk_user_role;
UPDATE users SET role = UPPER(TRIM(role)) WHERE role IS NOT NULL;
UPDATE users SET role = 'INSTRUCTOR'
 WHERE role IS NULL OR role NOT IN (SELECT code FROM system_roles);

ALTER TABLE users ALTER COLUMN role SET DATA TYPE VARCHAR(50);

ALTER TABLE users DROP CONSTRAINT IF EXISTS fk_users_system_role;
ALTER TABLE users ADD CONSTRAINT fk_users_system_role
    FOREIGN KEY (role) REFERENCES system_roles(code) ON DELETE RESTRICT;
