# Sensors Code Walkthrough (Step by Step)

A guided tour of the **`sensors/` component** — the **software stand-in for the
physical garden sensors**. In a real garden, ESP32 boards (see `firmware/`) POST
readings to the backend. This component does exactly the same thing in software,
so you can generate live data with no hardware.

| File                  | Purpose                                                      |
|-----------------------|--------------------------------------------------------------|
| `simulate_sensors.py` | The simulator: fetch zones, generate temps, POST readings    |
| `Dockerfile`          | Packages the simulator to run as a container                 |

---

## 0. The big picture

```
simulate_sensors.py
   │  GET  /api/zones           (which zones exist?)
   │  POST /api/readings        (one reading per zone, every 60s)
   ▼
Spring Boot backend  ──▶  surface_temperatures (TimescaleDB)  ──▶  Grafana
```

It behaves like the firmware's HTTP contract: the same `POST /api/readings` with
`{zoneId, sensorId, temperature}`. It uses **only the Python standard library**
(no `pip install`).

---

## 1. `simulate_sensors.py` — the simulator

Read it in five small pieces.

### 1a. HTTP helpers
```python
def http_get_json(url, ...):  # GET + parse JSON
def http_post_json(url, payload, ...):  # POST JSON, return status
```
Thin wrappers over `urllib.request` (standard library) so the rest of the code
reads cleanly. `FROST = 10.0` and `HEAT = 28.0` mirror the alert thresholds.

### 1b. Generating a realistic reading — `zone_temperature(zone_id, baseline)`
```python
hour = <current UTC hour, fractional>
diurnal = 9.0 * math.sin((hour - 9) / 24 * 2*pi)   # day/night curve, peak ~15:00
temp = baseline + diurnal + random.gauss(0, 1.2)   # + random noise
roll = random.random()
if   roll < 0.03: temp = uniform(-2, 8)   # 3% chance: frost excursion
elif roll > 0.97: temp = uniform(29, 40)  # 3% chance: heat excursion
return round(temp, 1)
```
- **baseline** = each zone's own "normal" temperature.
- **diurnal** = a sine wave so temps rise during the day and fall at night.
- **noise** = small Gaussian jitter for realism.
- **excursions** = occasional extreme values so the **frost/heat alerts actually
  fire** during a demo.

### 1c. One cycle — `run_cycle(backend, baselines)`
```python
zones = http_get_json(f"{backend}/api/zones")     # discover zones
for z in zones:
    baselines.setdefault(zid, uniform(9, 24))      # assign a stable baseline once
    temp = zone_temperature(zid, baselines[zid])
    payload = {"zoneId": zid, "sensorId": f"sensor-{zid}", "temperature": temp}
    http_post_json(f"{backend}/api/readings", payload)
```
- **Discovers zones dynamically** each cycle (so newly added zones start reporting
  automatically — no config).
- `baselines` is a dict remembered across cycles so each zone keeps a consistent
  personality run-to-run.
- Prints a line per zone (flagging FROST/HEAT), then a cycle summary. A failed POST
  for one zone is caught and logged without killing the loop.

### 1d. The main loop — `main()`
```python
--backend  (env BACKEND_URL, default http://localhost:8080)
--interval (env INTERVAL_SECONDS, default 60)
--once     (run a single cycle and exit)
while True:
    try: run_cycle(...)
    except Exception as e: print(...)   # loop survives transient errors
    if args.once: break
    time.sleep(args.interval)
```
- Config comes from **CLI args or environment variables** (env is what the
  container/K8s uses).
- The `try/except` around `run_cycle` keeps the simulator alive if the backend is
  momentarily unreachable.
- `--once` is handy for tests/CI (one cycle, no infinite loop).

> Design note: this is deliberately a **producer** that only knows the backend's
> public REST contract — the same contract the ESP32 firmware uses. Nothing here
> touches the database directly.

---

## 2. `Dockerfile` — running it as a container

```dockerfile
FROM python:3.12-slim
WORKDIR /app
COPY simulate_sensors.py .
ENTRYPOINT ["python", "-u", "simulate_sensors.py"]
```
- Tiny image; no dependencies to install (standard library only).
- **`-u`** = unbuffered output, so `print(...)` logs appear immediately in
  `docker logs` / `kubectl logs` (buffered stdout was why an earlier local run
  showed an empty log file).
- `BACKEND_URL` and `INTERVAL_SECONDS` are supplied via environment (Docker Compose
  or the Helm values), which the script reads as defaults.

---

## 3. How to run it

**Locally:**
```bash
python sensors/simulate_sensors.py --backend http://localhost:8080 --interval 60
# single cycle:
python sensors/simulate_sensors.py --once
```

**In the stack:** the `sensors` service/Deployment sets `BACKEND_URL=http://backend:8080`
and `INTERVAL_SECONDS=60`. In **prod** the overlay scales it to 0 replicas because
real ESP32 hardware posts the data instead.

---

## 4. Relationship to the `firmware/` component

| Aspect            | `sensors/` (software)          | `firmware/` (hardware)              |
|-------------------|--------------------------------|-------------------------------------|
| Runs on           | a container / your laptop      | an ESP32 microcontroller in the garden |
| Temperature from  | simulated (sine + noise)       | a real DS18B20 probe                |
| Sends to backend  | `POST /api/readings` (same!)   | `POST /api/readings` (same!)        |
| Purpose           | demos, testing, CI             | production data collection          |

Because both speak the **identical HTTP contract**, the backend, database, and
Grafana can't tell them apart — which is exactly what makes the simulator useful.

---

## 5. Mini-glossary

- **Diurnal cycle** — the daily temperature rise/fall modeled by the sine wave.
- **Baseline** — a zone's steady-state temperature before daily variation.
- **Excursion** — a deliberate extreme value to trigger frost/heat alerts.
- **`urllib`** — Python's standard-library HTTP client (no external deps).
- **Unbuffered (`-u`)** — flush prints immediately so logs are live.
- **`--once`** — run a single cycle (useful for tests).

### File index
```
sensors/
├─ simulate_sensors.py   Fetch zones → generate temps → POST readings loop (§1)
└─ Dockerfile            python:3.12-slim image, unbuffered entrypoint     (§2)
```
