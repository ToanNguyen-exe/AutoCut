-- F08 — Nhật ký thao tác (audit log)
--
-- Chạy được cả Postgres (Neon) lẫn H2 MODE=PostgreSQL dùng trong test.
-- H2 KHÔNG có kiểu JSONB và KHÔNG có trigger plpgsql, nên:
--   * metadata dùng TEXT (Jackson tự serialize/deserialize) — cùng cách đã dùng
--     cho bảng jobs ở V202612011200__create_jobs.sql.
--   * ràng buộc "append-only" ở tầng DB chỉ tạo khi đang chạy trên Postgres.
--     Trên H2, tính append-only được đảm bảo ở tầng ứng dụng (AuditLogEntity
--     không có setter công khai cho các cột nghiệp vụ + repository không expose
--     save/update ra ngoài package).

CREATE TABLE IF NOT EXISTS audit_logs (
    id             BIGSERIAL     PRIMARY KEY,
    occurred_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    -- CỐ Ý không có khoá ngoại tới users: ON DELETE SET NULL là một UPDATE và
    -- sẽ bị trigger append-only chặn, khiến không xoá được user.
    actor_user_id  BIGINT,
    -- Lưu kèm email để còn đọc được sau khi user bị xoá.
    actor_email    VARCHAR(255),
    action         VARCHAR(50)   NOT NULL,
    target_type    VARCHAR(20),
    target_id      VARCHAR(64),
    outcome        VARCHAR(10)   NOT NULL DEFAULT 'SUCCESS',
    ip             VARCHAR(45),
    user_agent     VARCHAR(255),
    metadata       TEXT
);

CREATE INDEX IF NOT EXISTS idx_audit_time   ON audit_logs(occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_actor  ON audit_logs(actor_user_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_target ON audit_logs(target_type, target_id, occurred_at DESC);
