# GardenThermal — Zonal Temperature Tracking Platform

A multi-tier system for tracking, analyzing, and alerting on the temperature of
individual garden surfaces ("zones"), built to the requirements below.

## Architecture

```
 PHYSICAL LAYER (garden)                 NETWORK & APP TIER                 DATA TIER
 ┌───────────────────────┐        ┌──────────────────────────┐      ┌──────────────────────┐
 │ DS18B20 probe          │        │ Spring Boot Backend       │      │ PostgreSQL           │
 │   │ 1-Wire             │  HTTP  │  → Tomcat (embedded)      │ JDBC │  (TimescaleDB engine)│
 │ ESP32 / NodeMCU  ──────┼──POST──▶  → Spring Data JPA/Hibern.│─5432─▶  surface_temperatures │
 │ (C++ firmware)         │ JSON/  │  → HikariCP pool          │commit│   (hypertable)       │
 └───────────────────────┘ per min└──────────────────────────┘      └──────────────────────┘
                                              ▲                                  │
 [ Frontend App ]──(user registration: REST)─┘         [ Grafana UI ]──(direct SQL read)┘
```

| Tier | Component | Tech | Port |
|------|-----------|------|------|
| A | Frontend Application | Static app served by nginx (proxies `/api`) — user registration | http://localhost:3000 |
| Physical | Garden Firmware | **ESP32 + DS18B20**, C++/Arduino, HTTP POST JSON once/min (`firmware/`) | outbound |
| — | Garden Sensors (dev) | Python software stand-in for the ESP32 (`sensors/`) | outbound |
| B | Backend API | Spring Boot 3 / Java 17 / Maven → Tomcat → JPA/Hibernate → HikariCP | http://localhost:8080 |
| C | Data Tier | PostgreSQL 16 + TimescaleDB (`surface_temperatures` hypertable) | localhost:5432 |
| D | Operational Dashboard | Grafana 11 (reads TimescaleDB directly, sends alerts) | http://localhost:3001 |

### Two separate codebases
1. **Backend system** (`backend/`, this runs on your laptop/server) — Java / Spring Boot / Maven. Waits to receive readings and registrations.
2. **Garden firmware** (`firmware/`, runs on the ESP32 chip) — C++ in the Arduino IDE. Boots, joins Wi-Fi, reads the 1-Wire probe, sends an HTTP POST, and deep-sleeps. See `firmware/README.md` for wiring & flashing.

## How each requirement is met

- **User Registration Flow** — `POST /api/auth/register`; passwords hashed with BCrypt, stored via JPA in the relational `users` table.
- **Zonal Tracking** — `zones` table (e.g. "Tomato Bed North"); `surface_temperatures` hypertable maps every reading to a `zone_id`.
- **Garden Sensors (every 1 min)** — `sensors/simulate_sensors.py` posts a reading per zone to `POST /api/readings` every minute; the backend syncs them to TimescaleDB. Runs as the `sensors` service in Docker, or standalone locally.
- **Real-Time Analytics** — TimescaleDB `create_hypertable` + continuous aggregates (`zone_daily_stats`, `zone_hourly_stats`) with refresh & compression policies keep daily avg/min/max and moving averages fast over millions of rows. Also exposed at `GET /api/readings/zones/{id}/daily-stats`.
- **Visual Dashboards** — Grafana dashboard `Garden Zonal Temperature`: color-coded timeline, state-timeline, and a temperature heatmap, all using the `$__timeFilter` macro.
- **Automated Alerting** — Provisioned Grafana alert rules (frost `< 10°C`, heat stress `> 28°C`) notify a `Garden Alerts` contact point supporting **Telegram, Discord, and Email**.

### Visual threshold controls
- 🔵 **Blue** — below 10 °C (Frost Risk)
- 🟢 **Green** — 10 °C – 28 °C (Optimal Growing Environment)
- 🔴 **Red** — above 28 °C (Heat Stress Warning)

## Quick start

Requires Docker + Docker Compose.

```bash
cp .env.example .env          # optional: add Telegram/Discord/Email credentials
docker compose up --build
```

Then open:
- Frontend: http://localhost:3000
- Grafana:  http://localhost:3001  (login `admin` / `admin` unless changed in `.env`) → folder **Garden** → **Garden Zonal Temperature**
- API health: http://localhost:8080/actuator/health

On first boot the backend seeds 4 demo zones and ~14 days of simulated hourly
readings, so the dashboards render immediately. Disable with `APP_SEED_ENABLED=false`.

## REST API

| Method | Path | Purpose |
|--------|------|---------|
| POST | `/api/auth/register` | Register a user |
| GET / POST / DELETE | `/api/zones` `/api/zones/{id}` | Manage garden zones |
| POST | `/api/readings` | Ingest one sensor reading |
| POST | `/api/readings/batch` | Ingest many readings |
| GET | `/api/readings/zones/{id}/daily-stats?days=30` | Daily avg/min/max + 7-day moving average |

Example:

```bash
curl -X POST http://localhost:8080/api/readings \
  -H 'Content-Type: application/json' \
  -d '{"zoneId":1,"temperature":31.5,"sensorId":"s-1"}'
```

## Enabling real phone notifications

Set any of these in `.env` and restart Grafana:

```
TELEGRAM_BOT_TOKEN=123456:ABC...
TELEGRAM_CHAT_ID=987654321
DISCORD_WEBHOOK_URL=https://discord.com/api/webhooks/...
ALERT_EMAIL=you@example.com   # also configure SMTP in Grafana for email
```

Placeholder defaults are used otherwise so provisioning stays valid and Grafana boots.

## Project layout

```
docker-compose.yml
db/init/01-timescale.sql          # hypertable + continuous aggregates
backend/                          # Spring Boot (Maven)
  src/main/java/com/garden/thermal/{user,zone,reading,config,common}
sensors/simulate_sensors.py       # Garden Sensors: HTTP POST every 1 min
grafana/
  provisioning/{datasources,dashboards,alerting}
  dashboards/garden-thermal.json
frontend/public/                  # index.html, app.js, styles.css
  serve_local.py                  # local static + /api proxy (no Docker/nginx)
```

## Running the Garden Sensors locally (no Docker)

With the backend running, start the sensor loop:

```bash
python sensors/simulate_sensors.py --backend http://localhost:8080 --interval 60
# add --once to post a single cycle and exit
```
