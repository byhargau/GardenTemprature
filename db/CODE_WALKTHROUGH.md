# Database Code Walkthrough (Step by Step)

A guided tour of the **`db/` component** — Tier C's **Time-Series Engine**
(PostgreSQL + TimescaleDB). This is where the millions of sensor readings live.

The `db/` folder contains **three files**:

| File                  | Purpose                                                      |
|-----------------------|-------------------------------------------------------------|
| `init/01-timescale.sql` | The schema: hypertable, indexes, continuous aggregates, compression |
| `Dockerfile`          | A **migration image** that applies that SQL to a running DB |
| `migrate/apply.sh`    | The script that image runs (idempotent `psql` apply)        |

---

## 0. The big picture

The database is split across **two engines that share one PostgreSQL instance**:

```
                       ┌──────────────────────────────────────────┐
 Spring Boot (JPA)  ─▶ │  Relational engine:  users, zones tables │  ← Hibernate owns these
                       │                                          │
 Sensors → backend  ─▶ │  Time-series engine (TimescaleDB):       │  ← db/init owns this
                       │     surface_temperatures  (hypertable)   │
 Grafana (SQL)      ─▶ │     zone_daily_stats / zone_hourly_stats │
                       └──────────────────────────────────────────┘
```

**Who creates what?**
- `users` and `zones` → created by **Hibernate** at backend startup (`ddl-auto: update`).
- `surface_temperatures` + aggregates → created by **`db/init/01-timescale.sql`**.

This separation is intentional: relational data is small and object-mapped;
time-series data is huge and needs Timescale-specific features JPA can't express.

---

## 1. `init/01-timescale.sql` — the schema (the important file)

Read this top to bottom; each block builds on the previous one.

### 1a. Enable the extension
```sql
CREATE EXTENSION IF NOT EXISTS timescaledb;
```
Turns a plain PostgreSQL database into a TimescaleDB one (adds `create_hypertable`,
`time_bucket`, continuous aggregates, compression, etc.). `IF NOT EXISTS` makes it
safe to run repeatedly.

### 1b. The raw table
```sql
CREATE TABLE IF NOT EXISTS surface_temperatures (
    time        TIMESTAMPTZ      NOT NULL,
    zone_id     BIGINT           NOT NULL,
    sensor_id   TEXT,
    temperature DOUBLE PRECISION NOT NULL
);
```
- `time` is `TIMESTAMPTZ` (timezone-aware) — the **partitioning column**.
- **No serial primary key.** On a hypertable, the time column must be part of any
  unique constraint, so we keep it a plain "wide" table and let Timescale manage
  physical layout. (This is why the backend uses raw JDBC, not JPA, for it.)

### 1c. Turn it into a hypertable
```sql
SELECT create_hypertable('surface_temperatures', 'time', if_not_exists => TRUE);
```
A **hypertable** looks like one table but is automatically split into many
**chunks** by time range under the hood. Queries and inserts hit only the
relevant chunks, which is what keeps "millions of rows" fast.

### 1d. Index for common access patterns
```sql
CREATE INDEX IF NOT EXISTS idx_surface_zone_time
    ON surface_temperatures (zone_id, time DESC);
```
Optimizes "latest readings for a zone" and per-zone time-range scans (exactly
what the dashboards and alerts do).

### 1e. Continuous aggregate — daily stats
```sql
CREATE MATERIALIZED VIEW IF NOT EXISTS zone_daily_stats
    WITH (timescaledb.continuous) AS
SELECT time_bucket('1 day', time) AS bucket, zone_id,
       avg(temperature), min(temperature), max(temperature), count(*)
FROM surface_temperatures
GROUP BY bucket, zone_id
WITH NO DATA;
```
- A **continuous aggregate** is a materialized view TimescaleDB keeps **auto-updated**.
- `time_bucket('1 day', time)` groups readings into daily buckets.
- Pre-computing avg/min/max per day means dashboards read a small summary table
  instead of scanning every raw row — this is the key to fast analytics.
- `WITH NO DATA` → created empty; the policy below fills it.

### 1f. Refresh policy for the daily aggregate
```sql
SELECT add_continuous_aggregate_policy('zone_daily_stats',
    start_offset      => NULL,              -- materialize ALL history
    end_offset        => INTERVAL '1 hour',
    schedule_interval => INTERVAL '30 minutes', ...);
```
Runs every 30 min to keep the aggregate current. `start_offset => NULL` means it
covers *all* history — important so **seeded/backfilled** demo data shows up
(a normal setup would only aggregate recent data).

### 1g. Hourly aggregate
`zone_hourly_stats` is the same idea at 1-hour granularity, refreshed more often
(every 15 min) over the last 30 days — used for smoother heatmaps and moving
averages over wide time ranges.

### 1h. Compression to keep storage cheap
```sql
ALTER TABLE surface_temperatures SET (
    timescaledb.compress,
    timescaledb.compress_segmentby = 'zone_id');
SELECT add_compression_policy('surface_temperatures', INTERVAL '14 days', ...);
```
Chunks older than 14 days are **columnar-compressed** (grouped by `zone_id`),
dramatically shrinking storage while staying queryable. This is what makes
long-term retention of millions of rows practical.

> **Mental model of the whole file:** raw table → make it scale (hypertable) →
> make reads fast (index + continuous aggregates) → make storage cheap (compression).

---

## 2. `Dockerfile` — the schema-migration image

```dockerfile
FROM postgres:16-alpine
COPY init/ /migrations/
COPY migrate/apply.sh /usr/local/bin/apply.sh
RUN chmod +x /usr/local/bin/apply.sh
ENTRYPOINT ["/usr/local/bin/apply.sh"]
```
- Based on `postgres:16-alpine` **only because it already contains the `psql`
  client** — this image doesn't run a database, it *connects to one*.
- Bakes the SQL from `init/` into `/migrations/` so the image is a **self-contained,
  versioned unit of schema** (the single source of truth referenced by the db CI pipeline).
- On Kubernetes this image runs as an **Argo CD PreSync Job** (see
  `deploy/charts/timescaledb`) so migrations always run *before* the apps roll out.

> Why an image instead of running SQL by hand? It makes the schema **auditable,
> testable in CI, and reproducible** across dev/staging/prod.

---

## 3. `migrate/apply.sh` — the apply script

```sh
until pg_isready >/dev/null 2>&1; do sleep 2; done   # wait for the DB
for f in /migrations/*.sql; do
  psql -v ON_ERROR_STOP=1 -f "${f}"                  # apply each file
done
```
- Connection details come from standard `PG*` environment variables
  (`PGHOST`, `PGUSER`, `PGPASSWORD`, ...) — supplied by the Kubernetes Job from
  the `timescaledb-credentials` Secret.
- `pg_isready` loop → tolerates the DB still starting up.
- `ON_ERROR_STOP=1` → fail loudly on any SQL error (so a bad migration fails the Job).
- Because every statement in the SQL is **idempotent** (`IF NOT EXISTS`,
  `if_not_exists => TRUE`), re-running the Job on every sync is safe.

---

## 4. Where the data comes from and goes

| Path                                  | Who                              |
|---------------------------------------|----------------------------------|
| **Writes** to `surface_temperatures` | Backend `ReadingService` (raw JDBC), fed by sensors/firmware |
| **Reads** for analytics               | Grafana (direct SQL) + backend `daily-stats` endpoint |
| **Schema management**                 | `db/init` via the migration image (prod) or `docker-entrypoint-initdb.d` (compose) |

Note: in local **H2** dev mode the backend uses a simplified `schema-h2.sql`
(plain table, no Timescale features) — so `time_bucket`/continuous-aggregate
queries only work against this real TimescaleDB.

---

## 5. Mini-glossary

- **Hypertable** — a table auto-partitioned into time-based **chunks**; scales writes/reads.
- **Chunk** — one physical partition of a hypertable (a time slice).
- **`time_bucket(interval, ts)`** — Timescale function that rounds timestamps into buckets.
- **Continuous aggregate** — an auto-refreshed materialized view of bucketed stats.
- **Compression policy** — background job that columnar-compresses old chunks.
- **`TIMESTAMPTZ`** — timestamp with time zone (stored as UTC).
- **Idempotent** — safe to run repeatedly with the same result.

### File index
```
db/
├─ init/01-timescale.sql   Schema: hypertable + aggregates + compression (§1)
├─ Dockerfile              Migration image (psql + baked SQL)           (§2)
└─ migrate/apply.sh        Idempotent apply script                      (§3)
```
