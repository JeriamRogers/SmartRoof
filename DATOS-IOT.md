# SmartRoof · Datos IoT en Cloud Firestore

El ESP32 simulado lee el termistor, el sensor de luz y el interruptor de lluvia. Publica las mediciones en Cloud Firestore por HTTPS con JSON. Los dos Android escuchan Firestore mediante el SDK de Firebase y envían las órdenes al mismo documento.

Las 111 lecturas anteriores, el último estado, la última orden y los tres roles se copiaron a Firestore. La base anterior conserva su copia histórica. Android y el firmware consultan Firestore.

## Documentos y operaciones

| Ruta | Cliente y operación | Propósito |
|---|---|---|
| `roof/state` | ESP32, REST `PATCH` | Última medición y posición aplicada. |
| `roof/state/history/{id}` | ESP32, REST `POST` a la subcolección con `?documentId={id}` | Añade una muestra cada 30 segundos. |
| `roof/command` | Android, escritura con el SDK. ESP32, REST `GET` | Recibir y aplicar el último modo y ángulo solicitados. |
| `roles/{uid}` | Administrador del proyecto | Asigna `operador` o `dispositivo` en el campo `role`. |

Ejemplo del cuerpo JSON que el ESP32 envía con `Content-Type: application/json` y `Authorization: Bearer <ID token>`:

```json
{
  "fields": {
    "temperatureC": { "doubleValue": 24.0 },
    "illuminanceLux": { "integerValue": "500" },
    "raining": { "booleanValue": false },
    "angle": { "integerValue": "65" },
    "mode": { "stringValue": "AUTOMATIC" },
    "timestamp": { "timestampValue": "2026-12-11T20:00:30Z" }
  }
}
```

Firestore almacena cada lectura como un documento NoSQL con campos tipados. `timestamp` es una fecha nativa de Firestore. El ESP32 usa el endpoint regional oficial de Firestore en us-central1. El ESP32 sincroniza su hora por NTP. Si capturó una muestra antes de sincronizarse, utiliza la hora disponible al enviarla. Android escucha el estado y muestra las 12 marcas de tiempo más recientes del historial.

[API REST de Cloud Firestore](https://firebase.google.com/docs/firestore/use-rest-api)

## Frecuencia y errores

El control local lee los sensores y actualiza el servo aproximadamente cada segundo. El ESP32 consulta las órdenes aproximadamente cada tres segundos. Publica el estado si cambia una lectura o cuando pasan doce segundos sin publicar, para mantener visible la conexión y reducir las escrituras repetidas. Estas operaciones son independientes del intervalo histórico configurable en `historyIntervalMs`.

El historial conserva hasta 24 muestras en RAM mientras se recupera una conexión. Un reinicio vacía la cola. Cada captura conserva el mismo ID durante los reintentos. Si Firestore devuelve `ALREADY_EXISTS`, el ESP32 reconoce que ese documento ya quedó guardado. Un HTTP 401 invalida la sesión y la cola espera un token nuevo. Las reglas permiten crear lecturas y bloquean modificaciones y borrados desde los clientes.

## Configuración y demostración

1. En el proyecto de Firebase `smartroof-8f5c0` usa la base Firestore `(default)` y las reglas de `firestore.rules`. En una instalación nueva, crea primero la base en modo nativo, despliega con `firebase deploy --only firestore:rules --project smartroof-8f5c0` y asigna los tres documentos de rol usando los UID ya existentes de Firebase Authentication. Los operadores A y B tienen el mismo rol.
2. Abre el [proyecto SmartRoof en Wokwi](https://wokwi.com/projects/482431693944384513) y reemplaza `sketch.ino` con la versión local. Conserva el diagrama y las bibliotecas. Arranca la simulación, ejecuta `wokwi/Copiar-Token.ps1` en el PC, pega el token en el monitor serial y presiona Enter.
3. Cambia la temperatura en Wokwi. Comprueba que ambos Android actualicen el valor en vivo. Espera dos mensajes `Firestore historial: HTTP 200, id …`. En **Firestore Database → Datos → roof → state → history**, muestra los dos documentos y compara su `timestamp`. La diferencia será de unos 30 segundos de simulación.
4. Envía una orden de 45° desde un Android y muestra que el servo se mueve en Wokwi y el otro Android recibe el ángulo aplicado. Activa automático y lluvia y comprueba el cierre a 0°.