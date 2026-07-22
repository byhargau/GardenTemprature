// ---------------------------------------------------------------------------
// Garden Sensor firmware configuration.
// Edit these for a real deployment. Each value is wrapped in #ifndef so a build
// system (e.g. the PlatformIO "wokwi" env) can override it via -D build flags
// without touching this file.
// ---------------------------------------------------------------------------
#pragma once

// --- Wi-Fi (home network) ---
#ifndef WIFI_SSID
#define WIFI_SSID       "YOUR_WIFI_SSID"
#endif
#ifndef WIFI_PASSWORD
#define WIFI_PASSWORD   "YOUR_WIFI_PASSWORD"
#endif

// --- Backend (Spring Boot) ---
// Use the LAN IP of the machine running the backend, not localhost.
#ifndef BACKEND_URL
#define BACKEND_URL     "http://192.168.1.100:8080"
#endif
#ifndef READINGS_PATH
#define READINGS_PATH   "/api/readings"
#endif

// Device API key of the owning user (frontend -> My Profile shows/rotates it).
// Sent as the "X-Api-Key" header; the backend accepts readings only for zones
// owned by this key's user. "gt_demo_device_key" is the seeded demo account.
#ifndef API_KEY
#define API_KEY         "gt_demo_device_key"
#endif

// --- This sensor's identity ---
// ZONE_ID must match an existing zone id created via the frontend/API.
#ifndef ZONE_ID
#define ZONE_ID         1
#endif
#ifndef SENSOR_ID
#define SENSOR_ID       "esp32-tomato-north"
#endif

// --- Hardware ---
#ifndef ONEWIRE_GPIO
#define ONEWIRE_GPIO    4        // DS18B20 data pin (with 4.7k pull-up to 3V3)
#endif

// --- Sensor source (test the flow without a physical probe) ---
// 0 = read the real DS18B20 over 1-Wire.
// 1 = the C code reads a SIMULATED temperature (no probe/hardware sensor
//     needed) so you can test the full read -> POST -> backend flow.
#ifndef USE_SIMULATED_SENSOR
#define USE_SIMULATED_SENSOR 1
#endif
#ifndef SIM_BASELINE_C
#define SIM_BASELINE_C       20.0f   // mean temperature the simulation reverts to
#endif

// --- Cadence ---
#ifndef SLEEP_SECONDS
#define SLEEP_SECONDS   60       // seconds between readings (once per minute)
#endif
#ifndef WIFI_TIMEOUT_MS
#define WIFI_TIMEOUT_MS 15000    // give up connecting after this long
#endif

// --- Run model ---
// 0 = always-on loop(): stays powered & Wi-Fi connected, reads every
//     SLEEP_SECONDS via delay(). Best for USB wall-adapter deployment.
// 1 = deep sleep: read -> POST -> deep sleep -> reboot each cycle.
//     Best for battery power (lowest current draw).
#ifndef USE_DEEP_SLEEP
#define USE_DEEP_SLEEP  0
#endif
