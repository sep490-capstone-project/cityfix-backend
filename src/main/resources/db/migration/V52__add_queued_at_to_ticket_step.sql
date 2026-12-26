-- Migration V52: Add queued_at column to ticket_step for Staff Priority FIFO queue ordering

ALTER TABLE "ticket_step"
    ADD COLUMN IF NOT EXISTS queued_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_ticket_step_assignee_queue
    ON "ticket_step"(assignee_id, assignment_status, queued_at, created_at, id)
    WHERE is_deleted = FALSE;
