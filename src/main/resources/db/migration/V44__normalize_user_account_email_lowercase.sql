-- Migration V44: Normalize all existing user_account.email values to lowercase & enforce case-insensitive active uniqueness

-- 1. Phòng ngừa xung đột unique nếu tồn tại >= 2 bản ghi active chỉ khác chữ hoa/thường:
--    Giữ nguyên bản ghi tạo sớm nhất, gắn hậu tố định danh cho bản ghi trùng sau (nếu có)
UPDATE "user_account"
SET email = LOWER(TRIM(email)) || '_dup_' || SUBSTR(user_id::text, 1, 8)
WHERE user_id IN (
    SELECT user_id FROM (
        SELECT user_id,
               ROW_NUMBER() OVER (
                   PARTITION BY LOWER(TRIM(email))
                   ORDER BY created_at ASC, user_id ASC
               ) AS rn
        FROM "user_account"
        WHERE is_deleted = false
          AND email IS NOT NULL
    ) ranked
    WHERE ranked.rn > 1
);

-- 2. Chuẩn hóa toàn bộ email trong user_account về chữ thường và bỏ khoảng trắng thừa
UPDATE "user_account"
SET email = LOWER(TRIM(email))
WHERE email IS NOT NULL
  AND email <> LOWER(TRIM(email));

-- 3. Nâng cấp partial unique index sang LOWER(TRIM(email)) để chống trùng hoa/thường ngay ở tầng DB
DROP INDEX IF EXISTS uk_user_email_active;
CREATE UNIQUE INDEX IF NOT EXISTS uk_user_email_active
    ON "user_account" (LOWER(TRIM(email)))
    WHERE is_deleted = false;

