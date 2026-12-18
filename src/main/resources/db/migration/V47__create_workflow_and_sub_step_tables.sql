-- Migration V47: Create sub_step, workflow, workflow_sub_category, workflow_step, and workflow_step_dependency tables

-- 1. Checklist template items belonging to a master Step
CREATE TABLE IF NOT EXISTS "sub_step" (
    sub_step_id UUID PRIMARY KEY,
    step_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    order_index INTEGER NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP,
    CONSTRAINT fk_sub_step_step
        FOREIGN KEY (step_id) REFERENCES "step"(step_id) ON DELETE CASCADE,
    CONSTRAINT chk_sub_step_order_index_positive CHECK (order_index >= 1)
);

CREATE INDEX IF NOT EXISTS idx_sub_step_step_order
    ON "sub_step"(step_id, order_index)
    WHERE is_deleted = FALSE;

-- 2. Workflow templates for single or multi-SubCategory incidents
CREATE TABLE IF NOT EXISTS "workflow" (
    workflow_id UUID PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    description TEXT,
    subcategory_signature VARCHAR(1000) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_workflow_signature_active
    ON "workflow"(subcategory_signature)
    WHERE is_deleted = FALSE AND is_active = TRUE;

CREATE UNIQUE INDEX IF NOT EXISTS uk_workflow_name_active
    ON "workflow"(LOWER(TRIM(name)))
    WHERE is_deleted = FALSE;

CREATE INDEX IF NOT EXISTS idx_workflow_signature
    ON "workflow"(subcategory_signature);

-- 3. Workflow <-> SubCategory (N-N)
CREATE TABLE IF NOT EXISTS "workflow_sub_category" (
    id UUID PRIMARY KEY,
    workflow_id UUID NOT NULL,
    sub_category_id UUID NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_workflow_sub_category_workflow
        FOREIGN KEY (workflow_id) REFERENCES "workflow"(workflow_id) ON DELETE CASCADE,
    CONSTRAINT fk_workflow_sub_category_sub_category
        FOREIGN KEY (sub_category_id) REFERENCES "sub_category"(sub_category_id) ON DELETE CASCADE,
    CONSTRAINT uk_workflow_sub_category_pair UNIQUE (workflow_id, sub_category_id)
);

CREATE INDEX IF NOT EXISTS idx_workflow_sub_category_workflow_id
    ON "workflow_sub_category"(workflow_id);
CREATE INDEX IF NOT EXISTS idx_workflow_sub_category_sub_category_id
    ON "workflow_sub_category"(sub_category_id);

-- 4. Steps inside a Workflow (order_index = display order, execution order defined via workflow_step_dependency DAG)
CREATE TABLE IF NOT EXISTS "workflow_step" (
    id UUID PRIMARY KEY,
    workflow_id UUID NOT NULL,
    step_id UUID NOT NULL,
    order_index INTEGER NOT NULL,
    management_level VARCHAR(20) NOT NULL DEFAULT 'WARD',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_workflow_step_workflow
        FOREIGN KEY (workflow_id) REFERENCES "workflow"(workflow_id) ON DELETE CASCADE,
    CONSTRAINT fk_workflow_step_step
        FOREIGN KEY (step_id) REFERENCES "step"(step_id) ON DELETE CASCADE,
    CONSTRAINT uk_workflow_step_pair UNIQUE (workflow_id, step_id),
    CONSTRAINT chk_workflow_step_order_index_positive CHECK (order_index >= 1)
);

CREATE INDEX IF NOT EXISTS idx_workflow_step_workflow_order
    ON "workflow_step"(workflow_id, order_index);
CREATE INDEX IF NOT EXISTS idx_workflow_step_step_id
    ON "workflow_step"(step_id);

-- 5. Free-form DAG dependencies between steps in a Workflow (mirrors ticket_step_dependency)
CREATE TABLE IF NOT EXISTS "workflow_step_dependency" (
    workflow_step_id UUID NOT NULL,
    depends_on_workflow_step_id UUID NOT NULL,
    PRIMARY KEY (workflow_step_id, depends_on_workflow_step_id),
    CONSTRAINT fk_wsd_workflow_step
        FOREIGN KEY (workflow_step_id) REFERENCES "workflow_step"(id) ON DELETE CASCADE,
    CONSTRAINT fk_wsd_depends_on_workflow_step
        FOREIGN KEY (depends_on_workflow_step_id) REFERENCES "workflow_step"(id) ON DELETE CASCADE,
    CONSTRAINT chk_wsd_no_self_dependency
        CHECK (workflow_step_id <> depends_on_workflow_step_id)
);

CREATE INDEX IF NOT EXISTS idx_wsd_depends_on
    ON "workflow_step_dependency"(depends_on_workflow_step_id);
