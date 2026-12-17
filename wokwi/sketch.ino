#include <Arduino.h>
#include <atomic>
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
constexpr size_t historyQueueSize = 240; // Dos horas a 30 s por muestra.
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
  unsigned long capturedMs;
};

struct Command {
  bool automatic;
  int angle;
};

struct Session {
  String apiKey, email, password, token, refresh;
  unsigned long renewAfter = tokenUseMs;
  unsigned long tokenTime = 0;
  uint32_t revision = 0;
};

Servo motor;
Command activeCommand{true, 65};
QueueHandle_t stateQueue, historyQueue, commandQueue;
SemaphoreHandle_t sessionMutex, queueMutex, httpsMutex;
Session session;
String serialLine;
bool serialOverflow = false;
unsigned long lastSample, lastHistory;
uint32_t bootIdHigh, bootIdLow, historySequence;

// Prueba de contingencia: pausar solo la comunicación de esta placa.
std::atomic<bool> paused{false};

bool cloudReady() {
  return !paused.load() && WiFi.status() == WL_CONNECTED && time(nullptr) >= earliestValidTime;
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
  return current.token.length() && millis() - current.tokenTime < current.renewAfter;
}

struct HttpResponse {
  String& body;
  String* serverDate;
};

esp_err_t collect(esp_http_client_event_t* event) {
  auto& response = *static_cast<HttpResponse*>(event->user_data);
  if (event->event_id == HTTP_EVENT_ON_HEADER && response.serverDate &&
      strcasecmp(event->header_key, "Date") == 0) {
    *response.serverDate = event->header_value;
  }
  if (event->event_id == HTTP_EVENT_ON_DATA) {
    auto& body = response.body;
    if (body.length() + event->data_len > 4096 ||
        !body.concat(static_cast<const char*>(event->data), event->data_len)) {
      return ESP_FAIL;
    }
  }
  return ESP_OK;
}

int request(const String& url, esp_http_client_method_t method, const String& payload,
            String& response, const String& idToken = "", String* serverDate = nullptr,
            const char* contentType = "application/json") {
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
  HttpResponse resultData{response, serverDate};
  config.user_data = &resultData;
  // Solo una conexión TLS a la vez. El bucle de sensores nunca toma este mutex.
  xSemaphoreTake(httpsMutex, portMAX_DELAY);
  if (!cloudReady()) {
    xSemaphoreGive(httpsMutex);
    return -1;
  }
  auto client = esp_http_client_init(&config);
  if (!client) {
    xSemaphoreGive(httpsMutex);
    return -1;
  }

  esp_http_client_set_method(client, method);
  if (idToken.length()) {
    const String authorization = "Bearer " + idToken;
    esp_http_client_set_header(client, "Authorization", authorization.c_str());
  }
  if (payload.length()) {
    esp_http_client_set_header(client, "Content-Type", contentType);
    esp_http_client_set_post_field(client, payload.c_str(), payload.length());
  }

  const esp_err_t result = esp_http_client_perform(client);
  const int status = esp_http_client_get_status_code(client);
  esp_http_client_cleanup(client);
  xSemaphoreGive(httpsMutex);
  // El cliente puede devolver un error interno tras recibir un HTTP 401.
  return result == ESP_OK || status == 401 ? status : -1;
}

// Firebase Secure Token usa un formulario HTTPS. Nunca se imprime la credencial.
String formValue(const String& value) {
  String out;
  for (size_t i = 0; i < value.length(); ++i) {
    const unsigned char c = value[i];
    if (isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') out += char(c);
    else {
      char encoded[4];
      snprintf(encoded, sizeof(encoded), "%%%02X", unsigned(c));
      out += encoded;
    }
  }
  return out;
}

bool signIn(const Session& current) {
  const bool renewing = current.refresh.length() > 0;
  JsonDocument result;
  String payload, response;
  int status;
  if (renewing) {
    payload = "grant_type=refresh_token&refresh_token=" + formValue(current.refresh);
    status = request("https://securetoken.googleapis.com/v1/token?key=" + current.apiKey,
                     HTTP_METHOD_POST, payload, response, "", nullptr,
                     "application/x-www-form-urlencoded");
  } else {
    JsonDocument body;
    body["email"] = current.email;
    body["password"] = current.password;
    body["returnSecureToken"] = true;
    serializeJson(body, payload);
    status = request("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" +
                     current.apiKey, HTTP_METHOD_POST, payload, response);
  }
  const char* idKey = renewing ? "id_token" : "idToken";
  const char* refreshKey = renewing ? "refresh_token" : "refreshToken";
  if (status != 200 || deserializeJson(result, response) ||
      !result[idKey].is<String>() || !result[refreshKey].is<String>()) {
    Serial.printf("Firebase Auth: HTTP %d. Se conserva la cola.\n", status);
    return false;
  }
  const long seconds = result[renewing ? "expires_in" : "expiresIn"].as<long>();
  xSemaphoreTake(sessionMutex, portMAX_DELAY);
  if (session.revision == current.revision) {
    session.token = result[idKey].as<String>();
    session.refresh = result[refreshKey].as<String>();
    session.password = "";
    session.email = "";
    session.renewAfter = seconds > 300 && seconds <= 3600 ? (seconds - 300) * 1000UL : tokenUseMs;
    session.tokenTime = millis();
    Serial.println(renewing ? "Firebase: sesion renovada." : "Firebase: sesion iniciada.");
  }
  xSemaphoreGive(sessionMutex);
  return true;
}

String databasePath(const char* path) {
  return String(databaseUrl) + path;
}

void readCommand(const Session& current, String& serverDate) {
  String response;
  const int status = request(databasePath("/roof/command"), HTTP_METHOD_GET, "", response, current.token, &serverDate);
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

String encodeReading(const Reading& reading, const String* serverDate = nullptr) {
  time_t capturedAt = reading.sampledAt < earliestValidTime ? time(nullptr) : reading.sampledAt;
  struct tm utc{};
  // El estado actual usa la hora HTTPS de Firestore. El historial conserva la hora de captura.
  if (!serverDate || !strptime(serverDate->c_str(), "%a, %d %b %Y %H:%M:%S GMT", &utc)) {
    gmtime_r(&capturedAt, &utc);
  }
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
  unsigned long retryMs = 15000;
  Reading lastPublished{};
  bool published = false;
  uint32_t revision = 0;
  for (;;) {
    const unsigned long cycleStart = millis();
    if (cloudReady()) {
      Session current = readSession();
      if (current.revision != revision) {
        revision = current.revision;
        retryMs = 15000;
        lastLogin = millis() - retryMs;
        published = false;
      }
      if (!usableToken(current) && (current.refresh.length() || current.email.length()) && millis() - lastLogin >= retryMs) {
        lastLogin = millis();
        retryMs = signIn(current) ? 15000UL : min(retryMs * 2, 120000UL);
        current = readSession();
      }
      if (usableToken(current)) {
        String serverDate;
        readCommand(current, serverDate);
        Reading latest;
        if (xQueuePeek(stateQueue, &latest, 0) == pdTRUE &&
            (!published || cycleStart - lastPublishedAt >= stateHeartbeatMs ||
              changedReading(lastPublished, latest))) {
          String response;
          const int status = request(databasePath("/roof/state"), HTTP_METHOD_PATCH,
                                     encodeReading(latest, &serverDate), response, current.token);
          if (status == 401) clearToken(current);
          if (status == 200) {
            if (!published || latest.angle != lastPublished.angle || latest.automatic != lastPublished.automatic) {
              Serial.printf("Firestore estado confirmado: %s, %d grados.\n",
                            latest.automatic ? "AUTOMATIC" : "MANUAL", latest.angle);
            }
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
  // Mantener la muestra en vuelo fuera de la cola evita sacar otra al recibir el ACK.
  HistoryEntry entry{};
  bool inFlight = false;
  for (;;) {
    unsigned long waitMs = 1000;
    if (cloudReady()) {
      const Session current = readSession();
      if (usableToken(current) && !inFlight) {
        xSemaphoreTake(queueMutex, portMAX_DELAY);
        inFlight = xQueueReceive(historyQueue, &entry, 0) == pdTRUE;
        xSemaphoreGive(queueMutex);
      }
      if (usableToken(current) && inFlight) {
        if (entry.reading.sampledAt < earliestValidTime) {
          entry.reading.sampledAt = time(nullptr) - (millis() - entry.capturedMs) / 1000;
        }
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
          inFlight = false;
          Serial.printf("Firestore historial: HTTP %d, id %s, pendientes %u.\n", status, id, unsigned(uxQueueMessagesWaiting(historyQueue)));
        } else if (status == 400) {
          inFlight = false;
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
  if (line == "OFFLINE" || line == "ONLINE") {
    paused.store(line == "OFFLINE");
    Serial.println(paused.load() ? "Sincronizacion pausada." : "Sincronizacion reanudada.");
    return;
  }
  if (line == "RENOVAR") {
    const Session current = readSession();
    if (current.refresh.length()) clearToken(current);
    else Serial.println("Esta sesion no permite renovar.");
    return;
  }
  Session update;
  if (line.startsWith("RENOVAR|")) {
    const int split = line.indexOf('|', 8);
    if (split <= 8 || line.length() < split + 50) return;
    update.apiKey = line.substring(8, split);
    update.refresh = line.substring(split + 1);
  } else if (line.startsWith("TOKEN|")) {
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
  queueMutex = xSemaphoreCreateMutex();
  httpsMutex = xSemaphoreCreateMutex();
  serialLine.reserve(serialLineLimit);
  if (stateQueue && historyQueue && commandQueue && sessionMutex && queueMutex && httpsMutex) {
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
  Serial.println("Credenciales solo en RAM. Pruebas: OFFLINE, ONLINE, RENOVAR.");
  lastSample = millis() - sampleMs;
  lastHistory = millis();
}

void loop() {
  for (int i = 0; i < 128 && Serial.available(); ++i) {
    const char character = Serial.read();
    if (character == '\n' || character == '\r') {
      if (serialOverflow) Serial.println("Entrada serial demasiado larga.");
      else if (sessionMutex && serialLine.length()) applySerialConfiguration(serialLine);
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
    if (historyQueue && queueMutex && now - lastHistory >= historyIntervalMs) {
      xSemaphoreTake(queueMutex, portMAX_DELAY);
      lastHistory = now;
      const HistoryEntry entry{latest, ++historySequence, now};
      if (xQueueSend(historyQueue, &entry, 0) != pdTRUE) {
        HistoryEntry oldest;
        if (xQueueReceive(historyQueue, &oldest, 0) == pdTRUE) {
          Serial.printf("Cola llena: se retiro la muestra %lu.\n", (unsigned long)oldest.sequence);
        }
        if (xQueueSend(historyQueue, &entry, 0) != pdTRUE) Serial.println("Error de cola.");
      }
      xSemaphoreGive(queueMutex);
      Serial.printf("Historial en RAM: %u/%u.\n", unsigned(uxQueueMessagesWaiting(historyQueue)),
                    unsigned(historyQueueSize));
    }
  }
  delay(10);
}
