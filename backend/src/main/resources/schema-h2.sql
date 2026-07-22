-- H2 stand-in for the TimescaleDB hypertable (plain table, no chunking).
-- Only used by the 'local' profile so readings ingestion works without Postgres.
CREATE TABLE IF NOT EXISTS surface_temperatures (
    time        TIMESTAMP        NOT NULL,
    zone_id     BIGINT           NOT NULL,
    sensor_id   VARCHAR(255),
    temperature DOUBLE PRECISION NOT NULL
);
