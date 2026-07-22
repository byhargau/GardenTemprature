# Grafana Code Walkthrough (Step by Step)

A guided tour of the **`grafana/` component** — Tier D, the **Operational
Dashboard**. Grafana **bypasses the Spring Boot API** and queries
PostgreSQL/TimescaleDB **directly with SQL** to render fast dashboards and fire
heat/frost alerts.

Everything here is **"provisioning as code"**: config files that Grafana reads on
startup, so the dashboards, data source, and alerts exist automatically — nothing
is clicked together by hand.

| File                                       | Purpose                                   |
|--------------------------------------------|-------------------------------------------|
| `provisioning/datasources/datasource.yml`  | Connect Grafana → TimescaleDB             |
| `provisioning/dashboards/dashboards.yml`    | Tell Grafana where dashboard JSON lives   |
| `dashboards/garden-thermal.json`            | The actual dashboard (panels + SQL)       |
| `provisioning/alerting/rules.yaml`          | Alert rules (frost / heat)                |
| `provisioning/alerting/contactpoints.yaml`  | Where alerts are delivered (Telegram/…)   |
| `provisioning/alerting/policies.yaml`       | How alerts are grouped/throttled          |
| `Dockerfile`                                | Bakes all of the above into an image      |

---

## 0. The big picture

```
                 provisioning/datasources  ─┐
                 provisioning/dashboards    ─┼─▶  Grafana reads on startup
                 provisioning/alerting      ─┘
                          │
                          ▼   SQL over :5432
                 TimescaleDB (surface_temperatures, zone_daily_stats, zones)
                          │
   dashboards ◀───────────┘        alerts ──▶ Telegram / Discord / Email
```

Two independent capabilities, both defined as files:
1. **Dashboards** — visualize temperatures (timelines, heatmaps, stats).
2. **Alerting** — evaluate SQL on a schedule and notify on frost/heat.

---

## 1. `provisioning/datasources/datasource.yml` — the DB connection

```yaml
datasources:
  - name: TimescaleDB
    uid: timescaledb          # ← everything references this uid
    type: postgres
    url: timescaledb:5432
    user: $GF_DB_USER
    jsonData: { database: $GF_DB_NAME, sslmode: disable, postgresVersion: 1600, timescaledb: true }
    secureJsonData: { password: $GF_DB_PASSWORD }
    isDefault: true
```
- Defines one Postgres data source pointing at the `timescaledb` host (the service
  name, port 5432).
- **`uid: timescaledb`** is the stable id every panel and alert query uses.
- Credentials are **environment variables** (`$GF_DB_USER`, etc.) — injected from
  the `.env` file in Docker, or from the External Secret in Kubernetes. No secrets
  in the file.
- `timescaledb: true` unlocks Timescale macros/awareness in the query editor.

---

## 2. `provisioning/dashboards/dashboards.yml` — dashboard loader

```yaml
providers:
  - name: Garden Thermal
    folder: Garden
    type: file
    options: { path: /var/lib/grafana/dashboards }
```
Tells Grafana: "load any dashboard JSON found in `/var/lib/grafana/dashboards`
into a folder called *Garden*, and re-check every 30s." That directory is where
the `Dockerfile` copies `dashboards/garden-thermal.json`.

---

## 3. `dashboards/garden-thermal.json` — the dashboard

A dashboard is JSON: some top-level settings, a **template variable**, and a list
of **panels** (each panel = a chart + the SQL that feeds it).

### 3a. Top-level settings
- `"refresh": "1m"` → auto-refresh every minute.
- `"time": { "from": "now-7d", "to": "now" }` → default 7-day window.
- `tags`, `title`, `uid: garden-thermal`.

### 3b. Template variable `$zone` (the dropdown filter)
```json
"query": "SELECT name AS __text, id AS __value FROM zones ORDER BY name",
"multi": true, "includeAll": true
```
- Populates a **Zone** dropdown by querying the `zones` table.
- `__text`/`__value` = label shown vs. value used in queries.
- Every panel filters with `zone_id IN ($zone)`, so the whole dashboard reacts to
  this one control (multi-select + "All").

### 3c. The five panels
All use the `timescaledb` data source and **raw SQL** with Grafana **macros**:
- `$__timeFilter(time)` → expands to a `time BETWEEN ...` for the dashboard's range.
- `$__timeGroupAlias(time, '1h')` → buckets time into intervals for time series.
- `$zone` → the selected zone ids.

| # | Panel                                   | Type            | What its SQL does |
|---|-----------------------------------------|-----------------|-------------------|
| 1 | Zone Temperature Timeline               | `timeseries`    | avg temp per zone over time; **color thresholds** blue/green/red at 10/28°C |
| 2 | Current Zone Status                     | `stat`          | latest 15-min avg per zone as colored tiles |
| 3 | Color-Coded Zone Timeline               | `state-timeline`| hourly avg per zone as frost/optimal/heat bands |
| 4 | Temperature Distribution Heatmap        | `heatmap`       | hourly avg across selected zones, RdYlBu color scheme |
| 5 | Daily Avg/Min/Max                       | `timeseries`    | reads the **`zone_daily_stats` continuous aggregate** (fast), unions avg/min/max |

> Key point: panels 1–4 read the **raw** `surface_temperatures` table filtered by
> the time window; panel 5 reads the **pre-aggregated** `zone_daily_stats` view —
> demonstrating the fast-analytics path from the `db` component.

The **thresholds** (`blue @ null`, `green @ 10`, `red @ 28`) implement the exact
color rules from the requirements, and match the legend on the frontend.

---

## 4. Alerting — three files working together

### 4a. `alerting/rules.yaml` — when to alert
Two rules, evaluated every `1m`, each firing only after the condition holds
`for: 5m`:
- **Frost Risk** (`garden-frost-risk`): query A averages each zone's temp over the
  last 10 min; expression C fires if `avg < 10`.
- **Heat Stress** (`garden-heat-stress`): same query; C fires if `avg > 28`.

Each rule has two "nodes":
- **refId A** — the `rawSql` that joins `surface_temperatures` to `zones` and
  computes `avg(temperature)` per zone over the last 10 minutes.
- **refId C** — a `threshold` expression on A (`lt 10` or `gt 28`). `condition: C`
  means C's result decides firing.

`noDataState: OK` / `execErrState: OK` → don't alarm just because there's no data
or a transient query error.

### 4b. `alerting/contactpoints.yaml` — where to send it
Defines one contact point **"Garden Alerts"** with three receivers: **Telegram**,
**Discord**, and **Email**. All credentials are env vars
(`$TELEGRAM_BOT_TOKEN`, `$DISCORD_WEBHOOK_URL`, `$ALERT_EMAIL`, …) with the message
templated from `.Annotations.summary`. Placeholder defaults keep it valid on first
boot; real values come from secrets.

### 4c. `alerting/policies.yaml` — how to route/throttle
The notification policy sends everything to "Garden Alerts" and controls noise:
- `group_by: [grafana_folder, alertname, zone_id]` → one notification per zone per rule.
- `group_wait 30s`, `group_interval 2m`, `repeat_interval 1h` → batch bursts and
  don't re-nag more than hourly.

> Flow: **rules** detect → **policies** group/route → **contact points** deliver.

---

## 5. `Dockerfile` — packaging for Kubernetes

```dockerfile
FROM grafana/grafana:11.1.0
COPY provisioning/ /etc/grafana/provisioning/
COPY dashboards/   /var/lib/grafana/dashboards/
```
Bakes all provisioning + dashboards into the image, so the Kubernetes deployment
is a plain container (no mounted config). Runtime secrets (DB creds, alert tokens)
still arrive as **environment variables** from the External Secret — matching the
`$GF_*` / `$TELEGRAM_*` placeholders in the YAML.

> In Docker Compose the same files are bind-mounted instead; the content is identical.

---

## 6. Mini-glossary

- **Provisioning** — configuring Grafana from files on disk instead of the UI.
- **Data source** — a connection Grafana queries (here, TimescaleDB via SQL).
- **Panel** — one visualization on a dashboard + the query behind it.
- **Template variable (`$zone`)** — a dashboard-wide dropdown injected into queries.
- **Macro (`$__timeFilter`, `$__timeGroupAlias`)** — Grafana placeholders expanded
  into SQL using the current time range/interval.
- **Thresholds** — value cutoffs that drive color (blue/green/red at 10/28°C).
- **Contact point / notification policy** — where alerts go / how they're grouped.
- **Continuous aggregate** — the pre-computed `zone_daily_stats` view panel 5 uses.

### File index
```
grafana/
├─ provisioning/datasources/datasource.yml   DB connection            (§1)
├─ provisioning/dashboards/dashboards.yml     Dashboard loader         (§2)
├─ dashboards/garden-thermal.json             Panels + SQL             (§3)
├─ provisioning/alerting/rules.yaml           Frost/heat alert rules   (§4a)
├─ provisioning/alerting/contactpoints.yaml   Telegram/Discord/Email   (§4b)
├─ provisioning/alerting/policies.yaml        Grouping/throttling      (§4c)
└─ Dockerfile                                 Image with provisioning  (§5)
```
