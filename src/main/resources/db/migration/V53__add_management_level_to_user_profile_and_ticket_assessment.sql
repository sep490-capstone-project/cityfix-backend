-- =========================================================================
-- V53: Add management_level to user_profile and ticket_assessment
-- =========================================================================

-- 1. Phân cấp Manager trên user_profile (chỉ MANAGER mới có WARD hoặc CITY; các role khác NULL)
ALTER TABLE "user_profile"
    ADD COLUMN IF NOT EXISTS management_level VARCHAR(20) NULL;

ALTER TABLE "user_profile"
    ADD CONSTRAINT chk_user_profile_management_level
        CHECK (management_level IS NULL OR management_level IN ('WARD', 'CITY'));

CREATE INDEX IF NOT EXISTS idx_user_profile_management_level
    ON "user_profile"(management_level)
    WHERE management_level IS NOT NULL;

-- Backfill an toàn cho dữ liệu Manager hiện có trong DB:
-- Nếu Manager đang gắn ít nhất 1 phòng ban cấp CITY -> 'CITY', ngược lại -> 'WARD'
UPDATE "user_profile" up
SET management_level = CASE
    WHEN EXISTS (
        SELECT 1
        FROM "user_department" ud
        JOIN "department" d ON d.department_id = ud.department_id
        WHERE ud.user_id = up.user_id
          AND d.is_deleted = FALSE
          AND d.management_level = 'CITY'
    ) THEN 'CITY'
    ELSE 'WARD'
END
WHERE up.management_level IS NULL
  AND EXISTS (
      SELECT 1 FROM "role" r
      WHERE r.role_id = up.role_id AND UPPER(r.role_name) IN ('MANAGER', 'ROLE_MANAGER')
  );

-- 2. Lưu cấp quản lý tổng & phân vùng quyết định trên ticket_assessment
ALTER TABLE "ticket_assessment"
    ADD COLUMN IF NOT EXISTS management_level VARCHAR(20) NOT NULL DEFAULT 'WARD',
    ADD COLUMN IF NOT EXISTS jurisdiction_zone_id UUID NULL;

ALTER TABLE "ticket_assessment"
    ADD CONSTRAINT chk_ticket_assessment_management_level
        CHECK (management_level IN ('WARD', 'CITY', 'THIRD_PARTY'));

ALTER TABLE "ticket_assessment"
    ADD CONSTRAINT fk_ticket_assessment_jurisdiction_zone
        FOREIGN KEY (jurisdiction_zone_id) REFERENCES "jurisdiction_zone"(zone_id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_ticket_assessment_management_level
    ON "ticket_assessment"(management_level);

