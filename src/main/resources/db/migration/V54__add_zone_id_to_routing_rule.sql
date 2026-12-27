-- =========================================================================
-- V54: Add nullable zone_id to routing_rule for GIS zone-specific routing
-- =========================================================================

ALTER TABLE "routing_rule"
    ADD COLUMN IF NOT EXISTS zone_id UUID NULL;

ALTER TABLE "routing_rule"
    ADD CONSTRAINT fk_routing_rule_jurisdiction_zone
        FOREIGN KEY (zone_id) REFERENCES "jurisdiction_zone"(zone_id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_routing_rule_active_cat_zone
    ON "routing_rule"(category_id, zone_id)
    WHERE is_deleted = FALSE AND zone_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uk_routing_rule_active_cat_zone
    ON "routing_rule"(category_id, zone_id)
    WHERE is_deleted = FALSE AND zone_id IS NOT NULL;

