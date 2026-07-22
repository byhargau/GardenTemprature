// ===========================================================================
// GardenThermal — Garden Firmware (Tier: Physical Layer)
//
// Runs on an ESP32 / NodeMCU. Reads a DS18B20 soil probe over 1-Wire and sends
// one synchronous HTTP POST (JSON) to the Spring Boot backend once per minute.
//
// Two run models, selectable via USE_DEEP_SLEEP in config.h:
//   USE_DEEP_SLEEP = 0  -> classic loop(): connect Wi-Fi once, then read+POST
//                          every SLEEP_SECONDS forever (USB wall-adapter).
//   USE_DEEP_SLEEP = 1  -> boot -> connect -> read+POST -> deep sleep -> reboot
//                          each cycle (battery friendly).
//
// This is a completely separate codebase from the Java backend. Flash it with
// the Arduino IDE (Board: "ESP32 Dev Module").
//
// Required libraries (Arduino Library Manager):
//   - "OneWire"           by Paul Stoffregen
//   - "DallasTemperature" by Miles Burton
// ===========================================================================
#include <WiFi.h>
#include <HTTPClient.h>
#include <OneWire.h>
#include <DallasTemperature.h>
#include "config.h"

OneWire oneWire(ONEWIRE_GPIO);
DallasTemperature sensors(&oneWire);

// Reads the surface temperature in °C. Either from the real DS18B20 probe, or
// (when USE_SIMULATED_SENSOR=1) from an in-firmware simulator so the flow can
// be tested with no hardware sensor attached.
#if USE_SIMULATED_SENSOR
static float simTemp = SIM_BASELINE_C;
static float readTemperature() {
  // Mean-reverting random walk with rare frost/heat excursions.
  float noise = (float)random(-100, 101) / 100.0f;          // -1.0 .. +1.0 °C
  simTemp += noise + (SIM_BASELINE_C - simTemp) * 0.05f;
  long roll = random(0, 100);
  if (roll < 3)        simTemp = (float)random(-20, 80) / 10.0f;   // -2 .. 8  (frost)
  else if (roll > 96)  simTemp = (float)random(290, 400) / 10.0f;  // 29 .. 40 (heat)
  return simTemp;
}
#else
static float readTemperature() {
  sensors.requestTemperatures();
  return sensors.getTempCByIndex(0);
}
#endif

static bool connectWifi() {
  Serial.printf("Connecting to Wi-Fi '%s'", WIFI_SSID);
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  unsigned long start = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - start < WIFI_TIMEOUT_MS) {
    delay(300);
    Serial.print(".");
  }
  Serial.println();
  if (WiFi.status() == WL_CONNECTED) {
    Serial.print("Connected. IP: ");
    Serial.println(WiFi.localIP());
    return true;
  }
  Serial.println("Wi-Fi connection FAILED.");
  return false;
}

// Sends {"zoneId":N,"sensorId":"...","temperature":T} to the backend.
static bool postReading(float tempC) {
  HTTPClient http;
  String url = String(BACKEND_URL) + READINGS_PATH;
  if (!http.begin(url)) {
    Serial.println("http.begin() failed");
    return false;
  }
  http.addHeader("Content-Type", "application/json");
  http.addHeader("X-Api-Key", API_KEY);   // authenticate this device to its owner

  char payload[128];
  snprintf(payload, sizeof(payload),
           "{\"zoneId\":%d,\"sensorId\":\"%s\",\"temperature\":%.2f}",
           ZONE_ID, SENSOR_ID, tempC);

  Serial.print("POST ");
  Serial.print(url);
  Serial.print(" -> ");
  Serial.println(payload);

  int code = http.POST((uint8_t *)payload, strlen(payload));
  Serial.printf("HTTP status: %d\n", code);
  http.end();
  return code >= 200 && code < 300;
}

static void goToSleep() {
  Serial.printf("Deep sleeping for %d seconds...\n", SLEEP_SECONDS);
  esp_sleep_enable_timer_wakeup((uint64_t)SLEEP_SECONDS * 1000000ULL);
  esp_deep_sleep_start();
}

// Read the probe once and push it to the backend. Reconnects Wi-Fi if dropped.
static void doReadingCycle() {
  float tempC = readTemperature();

#if !USE_SIMULATED_SENSOR
  if (tempC == DEVICE_DISCONNECTED_C) {
    Serial.println("DS18B20 not detected — check wiring / pull-up resistor.");
    return;
  }
  Serial.printf("Surface temperature: %.2f C\n", tempC);
#else
  Serial.printf("Surface temperature: %.2f C (simulated)\n", tempC);
#endif

  if (WiFi.status() == WL_CONNECTED || connectWifi()) {
    postReading(tempC);
  }
}

void setup() {
  Serial.begin(115200);
  delay(100);
  Serial.println("\n[GardenThermal] Garden sensor booting.");
  sensors.begin();
  randomSeed(esp_random());   // vary the simulated readings between boots

#if USE_DEEP_SLEEP
  connectWifi();
  doReadingCycle();
  WiFi.disconnect(true);
  goToSleep();            // reboots into setup() after SLEEP_SECONDS
#else
  connectWifi();          // stay connected for the always-on loop()
#endif
}

void loop() {
#if USE_DEEP_SLEEP
  // Never reached: deep sleep restarts from setup() each cycle.
#else
  doReadingCycle();
  delay((unsigned long)SLEEP_SECONDS * 1000UL);
#endif
}
