-- Migration V41: Add step_number column to ticket_step and backfill existing records
ALTER TABLE "ticket_step" ADD COLUMN IF NOT EXISTS "step_number" INTEGER;

WITH numbered_steps AS (
    SELECT
        id,
        ROW_NUMBER() OVER (PARTITION BY ticket_id ORDER BY created_at ASC, id ASC) AS rn
    FROM "ticket_step"
    WHERE is_deleted = false AND step_number IS NULL
)
UPDATE "ticket_step" ts
SET step_number = ns.rn
FROM numbered_steps ns
WHERE ts.id = ns.id;
