-- =========================================================================
-- V55: Add is_pdf and is_image flags to step and ticket_step
-- =========================================================================

ALTER TABLE step
    ADD COLUMN IF NOT EXISTS is_pdf BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS is_image BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE ticket_step
    ADD COLUMN IF NOT EXISTS is_pdf BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS is_image BOOLEAN NOT NULL DEFAULT FALSE;
