-- Migration V46: Add management_level, specialty catalog, staff_specialty, and staff dispatch fields

-- 1. Management level on department & default_level on sub_category
ALTER TABLE "department"
    ADD COLUMN IF NOT EXISTS management_level VARCHAR(20) NOT NULL DEFAULT 'WARD';

CREATE INDEX IF NOT EXISTS idx_department_management_level
    ON "department"(management_level);

CREATE UNIQUE INDEX IF NOT EXISTS uk_department_name_active
    ON "department"(LOWER(TRIM(name)))
    WHERE is_deleted = FALSE;

ALTER TABLE "sub_category"
    ADD COLUMN IF NOT EXISTS default_level VARCHAR(20) NOT NULL DEFAULT 'WARD';

CREATE INDEX IF NOT EXISTS idx_sub_category_default_level
    ON "sub_category"(default_level);

-- 2. Specialty catalog & optional required_specialty_id on step
CREATE TABLE IF NOT EXISTS "specialty" (
    specialty_id UUID PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    description TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_specialty_name_active
    ON "specialty"(LOWER(TRIM(name)))
    WHERE is_deleted = FALSE;

ALTER TABLE "step"
    ADD COLUMN IF NOT EXISTS required_specialty_id UUID;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'fk_step_required_specialty'
    ) THEN
        ALTER TABLE "step"
            ADD CONSTRAINT fk_step_required_specialty
                FOREIGN KEY (required_specialty_id) REFERENCES "specialty"(specialty_id) ON DELETE SET NULL;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_step_required_specialty_id
    ON "step"(required_specialty_id);

-- 3. Staff availability, last login location & completed task count on user_profile
ALTER TABLE "user_profile"
    ADD COLUMN IF NOT EXISTS is_available BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS last_login_location geometry(Point, 4326),
    ADD COLUMN IF NOT EXISTS completed_tasks_count INTEGER NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_user_profile_is_available
    ON "user_profile"(is_available);

CREATE INDEX IF NOT EXISTS idx_user_profile_last_login_location
    ON "user_profile" USING GIST (last_login_location);

-- 4. Staff <-> Specialty (N-N)
CREATE TABLE IF NOT EXISTS "staff_specialty" (
    id UUID PRIMARY KEY,
    staff_id UUID NOT NULL,
    specialty_id UUID NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_staff_specialty_staff
        FOREIGN KEY (staff_id) REFERENCES "user_account"(user_id) ON DELETE CASCADE,
    CONSTRAINT fk_staff_specialty_specialty
        FOREIGN KEY (specialty_id) REFERENCES "specialty"(specialty_id) ON DELETE CASCADE,
    CONSTRAINT uk_staff_specialty_pair UNIQUE (staff_id, specialty_id)
);

CREATE INDEX IF NOT EXISTS idx_staff_specialty_staff_id
    ON "staff_specialty"(staff_id);

CREATE INDEX IF NOT EXISTS idx_staff_specialty_specialty_id
    ON "staff_specialty"(specialty_id);
