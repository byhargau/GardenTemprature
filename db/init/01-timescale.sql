-- Tier C: Time-Series Engine bootstrap.
-- Runs once on first container init, BEFORE the Spring Boot backend starts.
-- The relational tables (users, zones) are managed by Hibernate/JPA at backend
-- startup; here we only create the high-volume time-series objects.

CREATE EXTENSION IF NOT EXISTS timescaledb;

-- High-volume streaming surface-temperature events from the garden sensors
-- (ESP32 + DS18B20 probes). No serial PK: on a hypertable the partitioning
-- column (time) must be part of any unique constraint, so we keep this as a
-- plain wide table and let TimescaleDB chunk it.
CREATE TABLE IF NOT EXISTS surface_temperatures (
    time        TIMESTAMPTZ      NOT NULL,
    zone_id     BIGINT           NOT NULL,
    sensor_id   TEXT,
    temperature DOUBLE PRECISION NOT NULL
);

SELECT create_hypertable('surface_temperatures', 'time', if_not_exists => TRUE);

-- Fast "latest per zone" and per-zone range scans.
CREATE INDEX IF NOT EXISTS idx_surface_zone_time
    ON surface_temperatures (zone_id, time DESC);

-- Continuous aggregate: pre-computed daily average / min / max per zone.
-- This is what keeps analytics fast across millions of rows.
CREATE MATERIALIZED VIEW IF NOT EXISTS zone_daily_stats
    WITH (timescaledb.continuous) AS
SELECT
    time_bucket('1 day', time) AS bucket,
    zone_id,
    avg(temperature) AS avg_temp,
    min(temperature) AS min_temp,
    max(temperature) AS max_temp,
    count(*)         AS sample_count
FROM surface_temperatures
GROUP BY bucket, zone_id
WITH NO DATA;

-- Keep the aggregate current automatically.
-- start_offset NULL materializes all history (so seeded/backfilled data shows).
SELECT add_continuous_aggregate_policy('zone_daily_stats',
    start_offset      => NULL,
    end_offset        => INTERVAL '1 hour',
    schedule_interval => INTERVAL '30 minutes',
    if_not_exists     => TRUE);

-- Hourly aggregate for smoother heatmaps / moving averages on wide ranges.
CREATE MATERIALIZED VIEW IF NOT EXISTS zone_hourly_stats
    WITH (timescaledb.continuous) AS
SELECT
    time_bucket('1 hour', time) AS bucket,
    zone_id,
    avg(temperature) AS avg_temp,
    min(temperature) AS min_temp,
    max(temperature) AS max_temp
FROM surface_temperatures
GROUP BY bucket, zone_id
WITH NO DATA;

SELECT add_continuous_aggregate_policy('zone_hourly_stats',
    start_offset      => INTERVAL '30 days',
    end_offset        => INTERVAL '30 minutes',
    schedule_interval => INTERVAL '15 minutes',
    if_not_exists     => TRUE);

-- Compress old chunks to keep "millions of records" cheap to store/scan.
ALTER TABLE surface_temperatures SET (
    timescaledb.compress,
    timescaledb.compress_segmentby = 'zone_id'
);
SELECT add_compression_policy('surface_temperatures', INTERVAL '14 days', if_not_exists => TRUE);
