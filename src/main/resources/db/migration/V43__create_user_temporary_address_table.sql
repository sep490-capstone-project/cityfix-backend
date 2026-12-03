-- Migration V43: Create user_temporary_address table for GPS temporary location & 1km SOS radius
CREATE EXTENSION IF NOT EXISTS "postgis";

CREATE TABLE IF NOT EXISTS "user_temporary_address" (
    user_id UUID PRIMARY KEY,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    location geography(Point, 4326) NOT NULL,
    province VARCHAR(100),
    ward VARCHAR(100),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_user_temp_address_user FOREIGN KEY (user_id)
        REFERENCES "user_account"(user_id) ON DELETE CASCADE
);

-- GiST index phục vụ truy vấn ST_DWithin bán kính 1km
CREATE INDEX IF NOT EXISTS idx_user_temp_address_location
    ON "user_temporary_address" USING GIST (location);

-- B-Tree index phục vụ lọc cùng tỉnh/phường và TTL
CREATE INDEX IF NOT EXISTS idx_user_temp_address_province_ward
    ON "user_temporary_address"(province, ward);

CREATE INDEX IF NOT EXISTS idx_user_temp_address_updated_at
    ON "user_temporary_address"(updated_at);

-- Functional B-Tree indexes trên LOWER(TRIM(ward)) giúp query chuẩn hóa tận dụng Index Scan
CREATE INDEX IF NOT EXISTS idx_user_temp_address_lower_trim_ward
    ON "user_temporary_address" (LOWER(TRIM(ward)));

CREATE INDEX IF NOT EXISTS idx_user_address_lower_trim_ward
    ON "user_address" (LOWER(TRIM(ward)));

-- Đảm bảo user_address có B-Tree index (idempotent với V36)
CREATE INDEX IF NOT EXISTS idx_user_address_province_ward
    ON "user_address"(province, ward);

