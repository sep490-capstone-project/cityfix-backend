-- Migration V49: Create ticket_step_sub_step table for runtime checklist tracking per TicketStep

CREATE TABLE IF NOT EXISTS "ticket_step_sub_step" (
    id UUID PRIMARY KEY,
    ticket_step_id UUID NOT NULL,
    source_sub_step_id UUID,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    order_index INTEGER NOT NULL,
    is_completed BOOLEAN NOT NULL DEFAULT FALSE,
    completed_at TIMESTAMP,
    completed_by UUID,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_tsss_ticket_step
        FOREIGN KEY (ticket_step_id) REFERENCES "ticket_step"(id) ON DELETE CASCADE,
    CONSTRAINT fk_tsss_source_sub_step
        FOREIGN KEY (source_sub_step_id) REFERENCES "sub_step"(sub_step_id) ON DELETE SET NULL,
    CONSTRAINT fk_tsss_completed_by
        FOREIGN KEY (completed_by) REFERENCES "user_account"(user_id) ON DELETE SET NULL,
    CONSTRAINT chk_tsss_order_index_positive
        CHECK (order_index >= 1)
);

CREATE INDEX IF NOT EXISTS idx_tsss_ticket_step_order
    ON "ticket_step_sub_step"(ticket_step_id, order_index);

CREATE INDEX IF NOT EXISTS idx_tsss_ticket_step_incomplete
    ON "ticket_step_sub_step"(ticket_step_id)
    WHERE is_completed = FALSE;

CREATE INDEX IF NOT EXISTS idx_tsss_completed_by
    ON "ticket_step_sub_step"(completed_by);
