-- Migration V42: Create staff_deadline_violation table to record each time a staff member misses a TicketStep deadline
CREATE TABLE IF NOT EXISTS staff_deadline_violation (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    staff_id UUID NOT NULL,
    ticket_step_id UUID NOT NULL,
    ticket_id UUID NOT NULL,
    step_name VARCHAR(255),
    deadline TIMESTAMP NOT NULL,
    missed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_staff_deadline_violation_staff
        FOREIGN KEY (staff_id) REFERENCES user_account(user_id),
    CONSTRAINT fk_staff_deadline_violation_ticket_step
        FOREIGN KEY (ticket_step_id) REFERENCES ticket_step(id) ON DELETE CASCADE,
    CONSTRAINT fk_staff_deadline_violation_ticket
        FOREIGN KEY (ticket_id) REFERENCES ticket(ticket_id) ON DELETE CASCADE,
    CONSTRAINT uk_staff_deadline_violation_step_staff_deadline
        UNIQUE (ticket_step_id, staff_id, deadline)
);

CREATE INDEX IF NOT EXISTS idx_staff_deadline_violation_staff_deadline
    ON staff_deadline_violation (staff_id, deadline DESC);

CREATE INDEX IF NOT EXISTS idx_staff_deadline_violation_deadline
    ON staff_deadline_violation (deadline DESC);

CREATE INDEX IF NOT EXISTS idx_staff_deadline_violation_ticket_step
    ON staff_deadline_violation (ticket_step_id);
