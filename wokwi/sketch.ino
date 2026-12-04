#include <Arduino.h>
#include <WiFi.h>
#include <ArduinoJson.h>
#include <ESP32Servo.h>
#include <esp_http_client.h>
#include <esp_crt_bundle.h>
#include <time.h>

constexpr int tempPin = 34, lightPin = 35, rainPin = 27, servoPin = 18;
constexpr unsigned sampleMs = 5000;
const char* db = "https://smartroof-8f5c0-default-rtdb.firebaseio.com";
String apiKey, email, password, token;
unsigned long tokenTime, lastSample, lastCloud, lastLogin;
bool autoMode = true;
int targetAngle = 65;
Servo motor;

struct Reading { float temperature; int lux; bool rain; int angle; bool automatic; time_t when; uint32_t sequence; };
Reading queueData[24];
unsigned head = 0, count = 0;
uint32_t sequence = 0, bootId;
Reading latest{};
bool sampled = false;

esp_err_t collect(esp_http_client_event_t* event) {
  if (event->event_id == HTTP_EVENT_ON_DATA) {
    auto& body = *static_cast<String*>(event->user_data);
    if (body.length() + event->data_len > 12000) return ESP_FAIL;
    body.concat(static_cast<const char*>(event->data), event->data_len);
  }
  return ESP_OK;
}

// El cliente verifica TLS con las autoridades del SDK; no se escriben tokens en el monitor.
int request(String url, esp_http_client_method_t method, const String& payload, String& response) {
  response = "";
  esp_http_client_config_t cfg{};
  cfg.url = url.c_str();
  cfg.crt_bundle_attach = esp_crt_bundle_attach;
  cfg.tls_version = ESP_HTTP_CLIENT_TLS_VER_TLS_1_2;
  cfg.timeout_ms = 12000;
  // La URL de Realtime Database incluye el token de Firebase.
  cfg.buffer_size_tx = 4096;
  cfg.buffer_size = 4096;
  cfg.event_handler = collect;
  cfg.user_data = &response;
  esp_http_client_handle_t client = esp_http_client_init(&cfg);
  if (!client) return -1;
  esp_http_client_set_method(client, method);
  if (payload.length()) {
    esp_http_client_set_header(client, "Content-Type", "application/json");
    esp_http_client_set_post_field(client, payload.c_str(), payload.length());
  }
  esp_err_t err = esp_http_client_perform(client);
  int status = err == ESP_OK ? esp_http_client_get_status_code(client) : -1;
  esp_http_client_cleanup(client);
  return status;
}

bool signIn() {
  JsonDocument body, result;
  body["email"] = email;
  body["password"] = password;
  body["returnSecureToken"] = true;
  String payload, response;
  serializeJson(body, payload);
  int status = request("https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" + apiKey,
                       HTTP_METHOD_POST, payload, response);
  if (status != 200) {
    if (status < 0) Serial.println("Firebase Auth: fallo de transporte HTTPS.");
    else Serial.printf("Firebase Auth: respuesta HTTP %d.\n", status);
    return false;
  }
  if (deserializeJson(result, response) || !result["idToken"].is<String>()) return false;
  token = result["idToken"].as<String>();
  tokenTime = millis();
  Serial.println("Firebase Auth: dispositivo autenticado.");
  return true;
}

Reading readSensors() {
  int t = constrain(analogRead(tempPin), 1, 4094);
  int l = constrain(analogRead(lightPin), 1, 4094);
  float temp = 1.0 / (log(1.0 / (4095.0/t - 1.0))/3950.0 + 1.0/298.15) - 273.15;
  float resistance = 10000.0 * l / (4095.0 - l);
  int lux = lround(pow(50000.0 * pow(10.0, 0.7) / resistance, 1.0/0.7));
  bool rain = digitalRead(rainPin) == LOW;
  if (autoMode) targetAngle = rain ? 0 : (lux >= 30000 ? 25 : 65);
  motor.write(targetAngle);
  return {temp, lux, rain, targetAngle, autoMode, time(nullptr), ++sequence};
}

void rememberReading() {
  latest = readSensors();
  sampled = true;
  if (count == 24) { head = (head + 1) % 24; count--; }
  queueData[(head + count++) % 24] = latest;
  Serial.printf("T %.1f C | %d lx | lluvia %d | %d grados | cola %u\n",
    latest.temperature, latest.lux, latest.rain, latest.angle, count);
}

void readCommand() {
  String response;
  int status = request(String(db) + "/roof/command.json?auth=" + token, HTTP_METHOD_GET, "", response);
  if (status == 401) token = "";
  JsonDocument cmd;
  if (status != 200 || deserializeJson(cmd,response) || !cmd["angle"].is<int>()) return;
  String mode = cmd["mode"] | "";
  int angle = cmd["angle"];
  if ((mode != "AUTOMATIC" && mode != "MANUAL") || angle < 0 || angle > 90) return;
  bool automatic = mode == "AUTOMATIC";
  if (autoMode != automatic || (!automatic && targetAngle != angle)) {
    autoMode = automatic;
    targetAngle = angle;
    rememberReading();
  }
}

void putSample(JsonObject obj, const Reading& r) {
  obj["temperatureC"] = round(r.temperature * 10) / 10.0;
  obj["illuminanceLux"] = r.lux;
  obj["raining"] = r.rain;
  obj["mode"] = r.automatic ? "AUTOMATIC" : "MANUAL";
  obj["angle"] = r.angle;
  if (r.when > 1700000000) obj["timestamp"] = int64_t(r.when) * 1000;
  else obj["timestamp"][".sv"] = "timestamp";
}

void publish() {
  if (!count || !sampled || !token.length()) return;
  JsonDocument patch;
  putSample(patch["state"].to<JsonObject>(),latest);
  for (unsigned i=0; i<count; ++i) {
    const Reading& r = queueData[(head+i)%24];
    char path[72];
    snprintf(path,sizeof(path),"history/%010lld-%08lx-%010lu",(long long)r.when,
             (unsigned long)bootId,(unsigned long)r.sequence);
    putSample(patch[path].to<JsonObject>(),r);
  }
  String payload,response;
  serializeJson(patch,payload);
  int status = request(String(db) + "/roof.json?auth=" + token, HTTP_METHOD_PATCH, payload,response);
  if (status == 200) {
    count = 0;
    Serial.println("Firebase: estado e historial publicados.");
  } else {
    Serial.printf("Firebase Database: resultado %d al publicar.\n", status);
  }
  if (status == 401) token = "";
}

void setup() {
  Serial.begin(115200);
  Serial.setTimeout(200);
  analogReadResolution(12);
  pinMode(rainPin, INPUT_PULLUP);
  motor.setPeriodHertz(50);
  motor.attach(servoPin,500,2400);
  bootId = esp_random();
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin("Wokwi-GUEST","",6);
  configTime(0,0,"pool.ntp.org","time.google.com");
  Serial.println("Equipo de demostracion. Configuracion privada en RAM por monitor: APIKEY|correo|clave");
}

void loop() {
  if (Serial.available()) {
    String line = Serial.readStringUntil('\n');
    line.trim();
    if (line.startsWith("TOKEN|")) {
      String temporaryToken = line.substring(6);
      if (temporaryToken.length() >= 100 && temporaryToken.indexOf('.') > 0) {
        apiKey = "";
        email = "";
        password = "";
        token = temporaryToken;
        tokenTime = millis();
        lastCloud = millis() - 2500;
        Serial.println("Token temporal recibido. Probando Firebase Database.");
      } else {
        Serial.println("Token temporal incompleto. Pega la linea completa.");
      }
    } else {
      int first = line.indexOf('|');
      int second = line.indexOf('|', first + 1);
      if (first > 0 && second > first + 1 && second + 1 < (int)line.length()) {
        apiKey = line.substring(0, first);
        email = line.substring(first + 1, second);
        password = line.substring(second + 1);
        token = "";
        lastLogin = millis() - 15000;
      }
    }
  }
  if (!sampled || millis() - lastSample >= sampleMs) {
    lastSample = millis();
    rememberReading();
  }
  if (WiFi.status() != WL_CONNECTED || time(nullptr) < 1700000000) {
    delay(10);
    return;
  }
  if (token.length() && millis() - tokenTime >= 3000000) {
    token = "";
    if (!email.length()) Serial.println("Genera un nuevo token temporal.");
  }
  if (!token.length() && email.length() && millis() - lastLogin >= 15000) {
    lastLogin = millis();
    if (!signIn()) Serial.println("No se pudo autenticar el dispositivo.");
  }
  if (token.length() && millis() - lastCloud >= 2500) {
    lastCloud = millis();
    readCommand();
    publish();
  }
  delay(10);
}