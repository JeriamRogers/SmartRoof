#include <Arduino.h>
#include <WiFi.h>
#include <ArduinoJson.h>
#include <ESP32Servo.h>
#include <esp_http_client.h>
#include <esp_crt_bundle.h>
#include <freertos/FreeRTOS.h>
#include <freertos/queue.h>
#include <freertos/semphr.h>
#include <freertos/task.h>
#include <math.h>
#include <time.h>

constexpr int tempPin = 34, lightPin = 35, rainPin = 27, servoPin = 18;
constexpr unsigned long sampleMs = 1000;
constexpr unsigned long cloudIntervalMs = 3000;
constexpr unsigned long stateHeartbeatMs = 12000;
constexpr unsigned long historyIntervalMs = 30000; // Cambiar aquí para ajustar la frecuencia.
constexpr unsigned long tokenUseMs = 3000000;
constexpr size_t historyQueueSize = 24;
constexpr size_t serialLineLimit = 3072;
constexpr time_t earliestValidTime = 1700000000;
const char* databaseUrl =
  "https://firestore.us-central1.rep.googleapis.com/v1/projects/smartroof-8f5c0/databases/(default)/documents";

struct Reading {
  float temperature;
  int lux;
  bool raining;
  int angle;
  bool automatic;
  time_t sampledAt;
};

struct HistoryEntry {
  Reading reading;
  uint32_t sequence;
};

struct Command {
  bool automatic;
  int angle;
};

struct Session {
  String apiKey, email, password, token;
  unsigned long tokenTime = 0;
  uint32_t revision = 0;
};

Servo motor;
Command activeCommand{true, 65};
QueueHandle_t stateQueue, historyQueue, commandQueue;
SemaphoreHandle_t sessionMutex;
Session session;
String serialLine;
bool serialOverflow = false;
unsigned long lastSample, lastHistory;
uint32_t bootIdHigh, bootIdLow, historySequence;

bool cloudReady() {
  return WiFi.status() == WL_CONNECTED && time(nullptr) >= earliestValidTime;
}

Session readSession() {
  xSemaphoreTake(sessionMutex, portMAX_DELAY);
  Session current = session;
  xSemaphoreGive(sessionMutex);
  return current;
}

void clearToken(const Session& current) {
  xSemaphoreTake(sessionMutex, portMAX_DELAY);
  if (session.revision == current.revision && session.token == current.token) {
    session.token = "";
  }
  xSemaphoreGive(sessionMutex);
}

bool usableToken(const Session& current) {
  return current.token.length() && millis() - current.tokenTime < tokenUseMs;
}

esp_err_t collect(esp_http_client_event_t* event) {
  if (event->event_id == HTTP_EVENT_ON_DATA) {
    auto& body = *static_cast<String*>(event->user_data);
    if (body.length() + event->data_len > 4096 ||
        !body.concat(static_cast<const char*>(event->data), event->data_len)) {
      return ESP_FAIL;
    }
  }
  return ESP_OK;
}

int request(const String& url, esp_http_client_method_t method, const String& payload,
            String& response, const String& idToken = "") {
  response = "";
  esp_http_client_config_t config{};
  config.url = url.c_str();
  config.crt_bundle_attach = esp_crt_bundle_attach;
  config.tls_version = ESP_HTTP_CLIENT_TLS_VER_TLS_1_2;
  config.timeout_ms = 12000;
  config.buffer_size_tx = 4096;
  config.buffer_size = 4096;
  config.disable_auto_redirect = true;
  config.max_authorization_retries = -1;
  config.event_handler = collect;
  config.user_data = &response;
  auto client = esp_http_client_init(&config);
  if (!client) return -1;

  esp_http_client_set_method(client, method);
  if (idToken.length()) {
    const String authorization = "Bearer " + idToken;
    esp_http_client_set_header(client, "Authorization", authorization.c_str());
  }
  if (payload.length()) {
    esp_http_client_set_header(client, "Content-Type", "application/json");
    esp_http_client_set_post_field(client, payload.c_str(), payload.length());
  }

  const esp_err_t result = esp_http_client_perform(client);
  const int status = esp_http_client_get_status_code(client);
  esp_http_client_cleanup(client);
  // El cliente puede devolver un error interno tras recibir un HTTP 401.
  return result == ESP_OK || status == 401 ? status : -1;
}

bool signIn(const Session& current) {
  JsonDocument body, result;
  body["email"] = current.email;
  body["password"] = current.password;
  body["returnSecureToken"] = true;
  String payload, response;
  serializeJson(body, payload);
  const int status = request(
    "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" + current.apiKey,
    HTTP_METHOD_POST, payload, response);
  if (status != 200 || deserializeJson(result, response) || !result["idToken"].is<String>()) {
    Serial.printf("Firebase Auth: resultado %d.\n", status);
    return false;
  }

  xSemaphoreTake(sessionMutex, portMAX_DELAY);
  if (session.revision == current.revision) {
    session.token = result["idToken"].as<String>();
    session.tokenTime = millis();
  }
  xSemaphoreGive(sessionMutex);
  return true;
}

String databasePath(const char* path) {
  return String(databaseUrl) + path;
}

void readCommand(const Session& current) {
  String response;
  const int status = request(databasePath("/roof/command"), HTTP_METHOD_GET, "", response, current.token);
  if (status == 401) clearToken(current);
  if (status != 200) return;

  JsonDocument command;
  if (deserializeJson(command, response)) return;
  const auto fields = command["fields"].as<JsonObjectConst>();
  const String mode = fields["mode"]["stringValue"] | "";
  const char* value = fields["angle"]["integerValue"] | "";
  char* end;
  const long angle = strtol(value, &end, 10);
  if (end == value || *end != '\0') return;
  if ((mode != "AUTOMATIC" && mode != "MANUAL") || angle < 0 || angle > 90) return;
  Command next{mode == "AUTOMATIC", static_cast<int>(angle)};
  xQueueOverwrite(commandQueue, &next);
}

Reading sample() {
  int tempRaw = constrain(analogRead(tempPin), 1, 4094);
  int lightRaw = constrain(analogRead(lightPin), 1, 4094);
  float temperature = 1.0 / (log(1.0 / (4095.0 / tempRaw - 1.0)) / 3950.0 + 1.0 / 298.15) - 273.15;
  float resistance = 10000.0 * lightRaw / (4095.0 - lightRaw);
  int lux = lround(pow(50000.0 * pow(10.0, 0.7) / resistance, 1.0 / 0.7));
  bool raining = digitalRead(rainPin) == LOW;
  int angle = activeCommand.automatic ? (raining ? 0 : (lux >= 30000 ? 25 : 65)) : activeCommand.angle;
  motor.write(angle);
  return {temperature, lux, raining, angle, activeCommand.automatic, time(nullptr)};
}

String encodeReading(const Reading& reading) {
  time_t capturedAt = reading.sampledAt < earliestValidTime ? time(nullptr) : reading.sampledAt;
  struct tm utc{};
  gmtime_r(&capturedAt, &utc);
  char timestamp[24];
  strftime(timestamp, sizeof(timestamp), "%Y-%m-%dT%H:%M:%SZ", &utc);

  JsonDocument json;
  auto fields = json["fields"].to<JsonObject>();
  fields["temperatureC"]["doubleValue"] = round(reading.temperature * 10) / 10.0;
  // Firestore representa los enteros de 64 bits como cadenas en su API JSON.
  fields["illuminanceLux"]["integerValue"] = String(reading.lux);
  fields["raining"]["booleanValue"] = reading.raining;
  fields["angle"]["integerValue"] = String(reading.angle);
  fields["mode"]["stringValue"] = reading.automatic ? "AUTOMATIC" : "MANUAL";
  fields["timestamp"]["timestampValue"] = timestamp;
  String payload;
  serializeJson(json, payload);
  return payload;
}

bool changedReading(const Reading& previous, const Reading& current) {
  return round(previous.temperature * 10) != round(current.temperature * 10)
    || previous.lux != current.lux || previous.raining != current.raining
    || previous.angle != current.angle || previous.automatic != current.automatic;
}


void syncState(void*) {
  unsigned long lastLogin = millis() - 15000;
  unsigned long lastPublishedAt = 0;
  Reading lastPublished{};
  bool published = false;
  uint32_t revision = 0;
  for (;;) {
    const unsigned long cycleStart = millis();
    if (cloudReady()) {
      Session current = readSession();
      if (current.revision != revision) {
        revision = current.revision;
        lastLogin = millis() - 15000;
      }
      if (!usableToken(current) && current.email.length() && millis() - lastLogin >= 15000) {
        lastLogin = millis();
        signIn(current);
        current = readSession();
      }
      if (usableToken(current)) {
        readCommand(current);
        Reading latest;
        if (xQueuePeek(stateQueue, &latest, 0) == pdTRUE &&
            (!published || cycleStart - lastPublishedAt >= stateHeartbeatMs ||
              changedReading(lastPublished, latest))) {
          String response;
          const int status = request(databasePath("/roof/state"), HTTP_METHOD_PATCH,
                                     encodeReading(latest), response, current.token);
          if (status == 401) clearToken(current);
          if (status == 200) {
            lastPublished = latest;
            lastPublishedAt = cycleStart;
            published = true;
          } else {
            Serial.printf("Firestore estado: HTTP %d.\n", status);
          }
        }
      }
    }
    const unsigned long elapsed = millis() - cycleStart;
    vTaskDelay(pdMS_TO_TICKS(elapsed < cloudIntervalMs ? cloudIntervalMs - elapsed : 10));
  }
}

void syncHistory(void*) {
  for (;;) {
    unsigned long waitMs = 1000;
    HistoryEntry entry;
    if (cloudReady()) {
      const Session current = readSession();
      if (usableToken(current) && xQueuePeek(historyQueue, &entry, 0) == pdTRUE) {
        char id[32];
        snprintf(id, sizeof(id), "%08lx%08lx-%08lx", (unsigned long)bootIdHigh,
                 (unsigned long)bootIdLow, (unsigned long)entry.sequence);
        String response;
        const int status = request(databasePath("/roof/state/history?documentId=") + id,
                                   HTTP_METHOD_POST, encodeReading(entry.reading), response, current.token);
        if (status == 401) {
          clearToken(current);
        } else if (status == 200 || status == 201 ||
                   (status == 409 && response.indexOf("ALREADY_EXISTS") >= 0)) {
          xQueueReceive(historyQueue, &entry, 0);
          Serial.printf("Firestore historial: HTTP %d, id %s.\n", status, id);
        } else if (status == 400) {
          xQueueReceive(historyQueue, &entry, 0);
          Serial.println("Firestore historial: HTTP 400, muestra inválida descartada.");
        } else {
          Serial.printf("Firestore historial: HTTP %d. Se reintentará con el mismo ID.\n", status);
          waitMs = 15000;
        }
      }
    }
    vTaskDelay(pdMS_TO_TICKS(waitMs));
  }
}


void applySerialConfiguration(String line) {
  line.trim();
  Session update;
  if (line.startsWith("TOKEN|")) {
    update.token = line.substring(6);
    if (update.token.length() < 100 || update.token.indexOf('.') < 0) {
      Serial.println("Token temporal incompleto.");
      return;
    }
    update.tokenTime = millis();
  } else {
    const int first = line.indexOf('|');
    const int second = line.indexOf('|', first + 1);
    if (first <= 0 || second <= first + 1 || second + 1 >= (int)line.length()) return;
    update.apiKey = line.substring(0, first);
    update.email = line.substring(first + 1, second);
    update.password = line.substring(second + 1);
  }

  xSemaphoreTake(sessionMutex, portMAX_DELAY);
  update.revision = session.revision + 1;
  session = update;
  xSemaphoreGive(sessionMutex);
  Serial.println("Configuración recibida en RAM. Esperando Firebase.");
}

void setup() {
  Serial.setRxBufferSize(4096);
  Serial.begin(115200);
  analogReadResolution(12);
  pinMode(rainPin, INPUT_PULLUP);
  motor.setPeriodHertz(50);
  motor.attach(servoPin, 500, 2400);
  stateQueue = xQueueCreate(1, sizeof(Reading));
  historyQueue = xQueueCreate(historyQueueSize, sizeof(HistoryEntry));
  bootIdHigh = esp_random();
  bootIdLow = esp_random();
  commandQueue = xQueueCreate(1, sizeof(Command));
  sessionMutex = xSemaphoreCreateMutex();
  serialLine.reserve(serialLineLimit);
  if (stateQueue && historyQueue && commandQueue && sessionMutex) {
    WiFi.mode(WIFI_STA);
    WiFi.setAutoReconnect(true);
    WiFi.begin("Wokwi-GUEST", "", 6);
    configTime(0, 0, "pool.ntp.org", "time.google.com");
    const BaseType_t stateStarted = xTaskCreate(syncState, "FirebaseEstado", 8192, nullptr, 1, nullptr);
    const BaseType_t historyStarted = xTaskCreate(syncHistory, "FirebaseHistorial", 8192, nullptr, 1, nullptr);
    if (stateStarted != pdPASS || historyStarted != pdPASS) Serial.println("No se iniciaron todas las tareas de red.");
  } else {
    Serial.println("Recursos insuficientes para Firebase. El control local continúa.");
  }
  Serial.println("Entrada serial: TOKEN|token o APIKEY|correo|clave.");
  lastSample = millis() - sampleMs;
  lastHistory = millis();
}

void loop() {
  for (int i = 0; i < 128 && Serial.available(); ++i) {
    const char character = Serial.read();
    if (character == '\n' || character == '\r') {
      if (!serialOverflow && sessionMutex) applySerialConfiguration(serialLine);
      serialLine = "";
      serialOverflow = false;
    } else if (serialLine.length() < serialLineLimit) {
      serialLine += character;
    } else {
      serialOverflow = true;
    }
  }

  Command received;
  const bool changed = commandQueue && xQueueReceive(commandQueue, &received, 0) == pdTRUE &&
    (received.automatic != activeCommand.automatic ||
     (!received.automatic && received.angle != activeCommand.angle));
  if (changed) activeCommand = received;
  const unsigned long now = millis();
  if (changed || now - lastSample >= sampleMs) {
    lastSample = now;
    const Reading latest = sample();
    if (stateQueue) xQueueOverwrite(stateQueue, &latest);
    Serial.printf("T %.1f C | %d lx | lluvia %d | %d grados\n",
                  latest.temperature, latest.lux, latest.raining, latest.angle);
    if (now - lastHistory >= historyIntervalMs) {
      lastHistory = now;
      const HistoryEntry entry{latest, ++historySequence};
      if (historyQueue && xQueueSend(historyQueue, &entry, 0) != pdTRUE) {
        Serial.println("Cola histórica llena: se omitió la nueva muestra histórica.");
      }
    }
  }
  delay(10);
}
