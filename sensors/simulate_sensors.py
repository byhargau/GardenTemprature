#!/usr/bin/env python3
"""Garden Sensors component.

Simulates physical garden sensors that push a temperature reading for every
zone to the Spring Boot backend via HTTP POST on a fixed cadence (default: once
per minute). The backend persists them to PostgreSQL/TimescaleDB (JPA/SQL);
Grafana then reads the database directly for analytics & dashboards.

Uses only the Python standard library (no pip install needed).

The device authenticates with an X-Api-Key header (the owning user's device
key), so it can only read/write that user's zones.

Usage:
    python simulate_sensors.py [--backend http://localhost:8080] \
                               [--interval 60] [--api-key gt_...] [--once]

Env vars (used as defaults, handy for Docker): BACKEND_URL, INTERVAL_SECONDS,
API_KEY (defaults to the seeded demo user's key).
"""
import argparse
import json
import math
import os
import random
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone

# Alert thresholds (mirror the Grafana visual controls).
FROST = 10.0
HEAT = 28.0


# Device API key: identifies the owning user so the backend accepts readings
# only for that user's zones. Overridable via env/CLI.
API_KEY = os.environ.get("API_KEY", "gt_demo_device_key")


def _headers(extra=None):
    h = {"Accept": "application/json", "X-Api-Key": API_KEY}
    if extra:
        h.update(extra)
    return h


def http_get_json(url, timeout=10):
    req = urllib.request.Request(url, headers=_headers())
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode())


def http_post_json(url, payload, timeout=10):
    data = json.dumps(payload).encode()
    req = urllib.request.Request(
        url, data=data, method="POST",
        headers=_headers({"Content-Type": "application/json"}))
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.status


def zone_temperature(zone_id, baseline):
    """Realistic-ish reading: per-zone baseline + diurnal cycle + noise,
    with a small chance of a frost/heat excursion to exercise alerts."""
    hour = datetime.now(timezone.utc).hour + datetime.now(timezone.utc).minute / 60.0
    diurnal = 9.0 * math.sin((hour - 9) / 24 * 2 * math.pi)
    temp = baseline + diurnal + random.gauss(0, 1.2)
    roll = random.random()
    if roll < 0.03:
        temp = random.uniform(-2, 8)      # frost excursion
    elif roll > 0.97:
        temp = random.uniform(29, 40)     # heat-stress excursion
    return round(temp, 1)


def run_cycle(backend, baselines):
    # The device authenticates with X-Api-Key, so /api/zones returns exactly the
    # zones owned by that key's user — the only zones it may post readings to.
    zones = http_get_json(f"{backend}/api/zones")
    if not zones:
        print("[sensors] no zones for this device key yet; skipping cycle")
        return
    posted = 0
    for z in zones:
        zid = z["id"]
        baselines.setdefault(zid, random.uniform(9, 24))
        temp = zone_temperature(zid, baselines[zid])
        payload = {"zoneId": zid, "sensorId": f"sensor-{zid}", "temperature": temp}
        try:
            http_post_json(f"{backend}/api/readings", payload)
            flag = " (FROST)" if temp < FROST else " (HEAT)" if temp > HEAT else ""
            print(f"[sensors] zone {zid} '{z['name']}': {temp} C{flag}")
            posted += 1
        except urllib.error.URLError as e:
            print(f"[sensors] POST failed for zone {zid}: {e}")
    print(f"[sensors] cycle complete: {posted}/{len(zones)} readings posted "
          f"@ {datetime.now(timezone.utc).isoformat(timespec='seconds')}")


def main():
    global API_KEY
    ap = argparse.ArgumentParser()
    ap.add_argument("--backend", default=os.environ.get("BACKEND_URL", "http://localhost:8080"))
    ap.add_argument("--interval", type=int,
                    default=int(os.environ.get("INTERVAL_SECONDS", "60")))
    ap.add_argument("--api-key", default=API_KEY,
                    help="device API key (owning user); env API_KEY")
    ap.add_argument("--once", action="store_true", help="run a single cycle and exit")
    args = ap.parse_args()
    API_KEY = args.api_key

    print(f"[sensors] Garden Sensors online -> {args.backend} every {args.interval}s")
    baselines = {}
    while True:
        try:
            run_cycle(args.backend, baselines)
        except Exception as e:  # keep the sensor loop alive on transient errors
            print(f"[sensors] cycle error: {e}")
        if args.once:
            break
        time.sleep(args.interval)


if __name__ == "__main__":
    main()
