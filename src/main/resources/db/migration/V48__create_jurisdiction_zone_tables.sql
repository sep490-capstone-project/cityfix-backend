-- Migration V48: Create jurisdiction_zone and zone_category_jurisdiction tables for PostGIS spatial routing

CREATE EXTENSION IF NOT EXISTS "postgis";

CREATE TABLE IF NOT EXISTS "jurisdiction_zone" (
    zone_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(100) NOT NULL,
    name VARCHAR(255) NOT NULL,
    zone_type VARCHAR(20) NOT NULL,
    geom geometry(Geometry, 4326) NOT NULL,
    buffer_meters INTEGER NOT NULL DEFAULT 0,
    description TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_jurisdiction_zone_type
        CHECK (zone_type IN ('ROAD', 'AREA')),
    CONSTRAINT chk_jurisdiction_zone_buffer_meters
        CHECK (buffer_meters >= 0)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_jurisdiction_zone_code_active
    ON "jurisdiction_zone" (LOWER(TRIM(code)))
    WHERE is_deleted = FALSE;

CREATE INDEX IF NOT EXISTS idx_jurisdiction_zone_geom
    ON "jurisdiction_zone" USING GIST (geom);

CREATE TABLE IF NOT EXISTS "zone_category_jurisdiction" (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    zone_id UUID NOT NULL,
    category_id UUID NOT NULL,
    management_level VARCHAR(20) NOT NULL,
    priority INTEGER NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_zcj_zone
        FOREIGN KEY (zone_id) REFERENCES "jurisdiction_zone"(zone_id) ON DELETE CASCADE,
    CONSTRAINT fk_zcj_category
        FOREIGN KEY (category_id) REFERENCES "category"(category_id),
    CONSTRAINT chk_zcj_management_level
        CHECK (management_level IN ('WARD', 'CITY', 'THIRD_PARTY')),
    CONSTRAINT chk_zcj_priority
        CHECK (priority >= 1)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_zone_category_active
    ON "zone_category_jurisdiction" (zone_id, category_id)
    WHERE is_deleted = FALSE;

CREATE INDEX IF NOT EXISTS idx_zone_category_lookup
    ON "zone_category_jurisdiction" (category_id, priority DESC)
    WHERE is_deleted = FALSE AND is_active = TRUE;

