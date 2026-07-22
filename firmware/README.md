# Garden Firmware (ESP32 / DS18B20)

The **second, separate codebase**: C++ firmware that runs on an ESP32 (or
NodeMCU) microcontroller in the garden. It reads a DS18B20 soil temperature
probe over 1-Wire and pushes one reading per minute to the Spring Boot backend
via a synchronous HTTP POST — exactly the Physical Layer in the architecture.

```
[ DS18B20 probe ] --1-Wire--> [ ESP32 ] --HTTP POST (JSON, /min, WiFi)--> [ Spring Boot ] --> PostgreSQL/TimescaleDB
```

## Wiring (DS18B20 → ESP32)

| DS18B20 | ESP32 |
|---------|-------|
| VDD (red) | 3V3 |
| GND (black) | GND |
| DATA (yellow) | GPIO4 (`ONEWIRE_GPIO`) |

Add a **4.7 kΩ pull-up resistor** between DATA and 3V3 (required for 1-Wire).

## Build & flash (Arduino IDE)

1. Install ESP32 board support: **Boards Manager → "esp32" by Espressif**.
2. Install libraries (**Library Manager**):
   - `OneWire` by Paul Stoffregen
   - `DallasTemperature` by Miles Burton
3. Open `garden-sensor/garden-sensor.ino`.
4. Edit `garden-sensor/config.h`:
   - `WIFI_SSID` / `WIFI_PASSWORD` — your home network.
   - `BACKEND_URL` — the **LAN IP** of the machine running the backend (e.g. `http://192.168.1.100:8080`), not `localhost`.
   - `API_KEY` — the **device API key** of the account that owns the zone. Log in
     to the frontend → **My Profile** to copy (or rotate) it. The seeded demo
     account's key is `gt_demo_device_key`.
   - `ZONE_ID` — must match a zone **owned by that API key's user**.
   - `SENSOR_ID` — any label for this probe.
   - `USE_DEEP_SLEEP` — run model (see below).
   - `USE_SIMULATED_SENSOR` — `1` to test the flow with no probe (see below).
5. Select **Board: "ESP32 Dev Module"**, pick the COM port, and click **Upload**.
6. Open **Serial Monitor** @ 115200 baud to watch it read → POST → repeat.

## Run model (`USE_DEEP_SLEEP` in config.h)

| Value | Behavior | Best for |
|-------|----------|----------|
| `0` (default) | Classic `loop()`: connects Wi-Fi once, then reads + POSTs every `SLEEP_SECONDS` **forever**. | USB wall-adapter (always powered) |
| `1` | Boots → connects → reads + POSTs → **deep sleep** → reboots each cycle. | Battery (lowest power draw) |

Both send one reading per minute; only the power/idle behavior differs.

## Test the flow without a physical sensor (`USE_SIMULATED_SENSOR`)

Set `USE_SIMULATED_SENSOR 1` in `config.h` (it's the shipped default). The C
firmware then **generates** a temperature internally — a mean-reverting random
walk around `SIM_BASELINE_C` with occasional frost/heat excursions — instead of
reading the DS18B20. Everything else is unchanged: it still connects to Wi-Fi
and POSTs to the backend, so you exercise the real read → POST → backend → DB
path with **no probe wired up**.

- Flash it to any ESP32 (nothing needs to be connected to GPIO4), or
- run it in an ESP32 simulator (e.g. Wokwi) if you don't have a board.

Set it back to `0` for real-probe deployments.

> Note: running the C firmware itself requires either an ESP32 board or an ESP32
> simulator. If you just want to prove the backend ingestion path on this
> machine, `sensors/simulate_sensors.py` already posts simulated readings over
> HTTP (same JSON contract) with no compiler needed.

## Run in the Wokwi simulator (no hardware)

A PlatformIO + Wokwi setup is included so the firmware can run in a virtual
ESP32 on your computer. Files: `platformio.ini`, `wokwi.toml`, `diagram.json`.

1. Install PlatformIO: `python -m pip install --user platformio`.
2. Build the simulator firmware:
   ```bash
   cd firmware
   python -m platformio run -e wokwi
   ```
   (Produces `.pio/build/wokwi/firmware.{bin,elf}` referenced by `wokwi.toml`.)
3. Install the **Wokwi for VS Code** extension and request a free license
   (F1 → "Wokwi: Request a License").
4. Open `firmware/diagram.json`, then F1 → **"Wokwi: Start Simulator"**.
   The Serial Monitor shows `read → POST` every few seconds.

Networking: the `wokwi` env points `BACKEND_URL` at `http://host.wokwi.internal:8085`
(the special hostname Wokwi uses to reach services on the **host machine**) and
joins the built-in `Wokwi-GUEST` Wi-Fi, with `USE_SIMULATED_SENSOR=1`. Make sure
the backend is running on the host (port 8085 locally, or adjust the flag in
`platformio.ini` — e.g. to your public/AWS endpoint).

## Deploy to the garden

Unplug from the laptop, plug the ESP32 into a **USB wall adapter or battery
pack**, and it runs on its own — reading the probe and POSTing over Wi-Fi on the
cadence above. No further connection to your computer is needed.

## JSON contract

The firmware POSTs to `POST {BACKEND_URL}/api/readings` with an `X-Api-Key`
header identifying the owning user:

```
POST /api/readings
Content-Type: application/json
X-Api-Key: gt_demo_device_key

{ "zoneId": 1, "sensorId": "esp32-tomato-north", "temperature": 21.75 }
```

The backend accepts the reading only if `zoneId` belongs to the API key's user
(a `404` otherwise). This is identical to what `sensors/simulate_sensors.py`
sends, so that Python script is a drop-in **software stand-in** for the hardware
during development (no ESP32 required).
