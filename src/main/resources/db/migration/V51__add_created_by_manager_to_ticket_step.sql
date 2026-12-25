-- =========================================================================
-- V51: Add created_by_manager_id to ticket_step (Task #94)
-- =========================================================================
-- NULL  -> bước sinh ra từ workflow gốc của Admin (Manager không được sửa/xóa)
-- UUID  -> bước bổ sung do Manager tạo (chỉ đúng Manager chính chủ được sửa/xóa khi chưa RESOLVED/COMPLETED)

ALTER TABLE "ticket_step"
    ADD COLUMN IF NOT EXISTS created_by_manager_id UUID NULL;

ALTER TABLE "ticket_step"
    ADD CONSTRAINT fk_ticket_step_created_by_manager
        FOREIGN KEY (created_by_manager_id) REFERENCES "user_account"(user_id);

CREATE INDEX IF NOT EXISTS idx_ticket_step_created_by_manager_id
    ON "ticket_step"(created_by_manager_id)
    WHERE is_deleted = FALSE AND created_by_manager_id IS NOT NULL;

