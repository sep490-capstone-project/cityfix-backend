-- Migration V50: Create 2-tier acceptance workflow tables (step_acceptance_submission, acceptance_reports, acceptance_confirmations)

-- 1. Layer 1: Staff PDF acceptance submission per TicketStep -> Manager review
CREATE TABLE IF NOT EXISTS "step_acceptance_submission" (
    submission_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_step_id UUID NOT NULL,
    submitted_by UUID NOT NULL,
    file_url VARCHAR(500) NOT NULL,
    cloudinary_public_id VARCHAR(255) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_size BIGINT NOT NULL,
    note TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    reviewed_by UUID,
    reviewed_at TIMESTAMP,
    review_note TEXT,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_sas_ticket_step
        FOREIGN KEY (ticket_step_id) REFERENCES "ticket_step"(id) ON DELETE CASCADE,
    CONSTRAINT fk_sas_submitted_by
        FOREIGN KEY (submitted_by) REFERENCES "user_account"(user_id),
    CONSTRAINT fk_sas_reviewed_by
        FOREIGN KEY (reviewed_by) REFERENCES "user_account"(user_id),
    CONSTRAINT chk_sas_file_size_positive
        CHECK (file_size > 0),
    CONSTRAINT chk_sas_status
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'))
);

CREATE INDEX IF NOT EXISTS idx_sas_ticket_step_created
    ON "step_acceptance_submission" (ticket_step_id, created_at DESC)
    WHERE is_deleted = FALSE;

CREATE INDEX IF NOT EXISTS idx_sas_status
    ON "step_acceptance_submission" (status)
    WHERE is_deleted = FALSE;

-- 2. Layer 2: Consolidated ticket acceptance report versions created by Manager
CREATE TABLE IF NOT EXISTS "acceptance_reports" (
    report_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_id UUID NOT NULL,
    version INTEGER NOT NULL,
    created_by UUID NOT NULL,
    file_url VARCHAR(500) NOT NULL,
    cloudinary_public_id VARCHAR(255) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_size BIGINT NOT NULL,
    note TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    is_locked BOOLEAN NOT NULL DEFAULT FALSE,
    locked_at TIMESTAMP,
    completed_at TIMESTAMP,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ar_ticket
        FOREIGN KEY (ticket_id) REFERENCES "ticket"(ticket_id) ON DELETE CASCADE,
    CONSTRAINT fk_ar_created_by
        FOREIGN KEY (created_by) REFERENCES "user_account"(user_id),
    CONSTRAINT chk_ar_version_positive
        CHECK (version >= 1),
    CONSTRAINT chk_ar_file_size_positive
        CHECK (file_size > 0),
    CONSTRAINT chk_ar_status
        CHECK (status IN ('PENDING', 'DISPUTED', 'COMPLETED', 'SUPERSEDED')),
    CONSTRAINT uk_acceptance_reports_ticket_version
        UNIQUE (ticket_id, version)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_acceptance_reports_ticket_unlocked
    ON "acceptance_reports" (ticket_id)
    WHERE is_deleted = FALSE AND is_locked = FALSE;

CREATE INDEX IF NOT EXISTS idx_acceptance_reports_ticket_version_desc
    ON "acceptance_reports" (ticket_id, version DESC)
    WHERE is_deleted = FALSE;

-- 3. Layer 2: Per-Staff consensus confirmations for each acceptance report version
CREATE TABLE IF NOT EXISTS "acceptance_confirmations" (
    confirmation_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    report_id UUID NOT NULL,
    staff_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    dispute_reason TEXT,
    responded_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ac_report
        FOREIGN KEY (report_id) REFERENCES "acceptance_reports"(report_id) ON DELETE CASCADE,
    CONSTRAINT fk_ac_staff
        FOREIGN KEY (staff_id) REFERENCES "user_account"(user_id),
    CONSTRAINT chk_ac_status
        CHECK (status IN ('PENDING', 'CONFIRMED', 'DISPUTED')),
    CONSTRAINT uk_acceptance_confirmations_report_staff
        UNIQUE (report_id, staff_id)
);

CREATE INDEX IF NOT EXISTS idx_ac_report_status
    ON "acceptance_confirmations" (report_id, status);

CREATE INDEX IF NOT EXISTS idx_ac_staff_status
    ON "acceptance_confirmations" (staff_id, status);

