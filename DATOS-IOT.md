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

Firestore almacena cada lectura como un documento NoSQL con campos tipados. `timestamp` es una fecha nativa de Firestore. El ESP32 usa el endpoint regional oficial de Firestore en us-central1. El estado en vivo usa la hora de la respuesta HTTPS de Firestore. La hora de captura del historial se sincroniza por NTP. Si capturó una muestra antes de sincronizarse, utiliza la hora disponible al enviarla. Android escucha el estado y muestra las 12 marcas de tiempo más recientes del historial.

[API REST de Cloud Firestore](https://firebase.google.com/docs/firestore/use-rest-api)

## Frecuencia y errores

El control local lee los sensores y actualiza el servo aproximadamente cada segundo. El ESP32 consulta las órdenes aproximadamente cada tres segundos. Publica el estado si cambia una lectura o cuando pasan doce segundos sin publicar, para mantener visible la conexión y reducir las escrituras repetidas. Estas operaciones son independientes del intervalo histórico configurable en `historyIntervalMs`.

El historial conserva hasta 240 muestras en RAM (dos horas a 30 s), más una posible muestra en tránsito. Al saturarse reemplaza la más antigua en espera y avisa por el monitor serial. Si al capturar aún no había hora válida, estima la hora a partir del tiempo transcurrido hasta sincronizar el reloj. Un reinicio vacía la cola. Cada captura conserva el mismo ID durante los reintentos. Si Firestore devuelve `ALREADY_EXISTS`, el ESP32 reconoce que ese documento ya quedó guardado. Un HTTP 401 invalida el token de acceso. La sesión renovable solicita otro y la temporal requiere uno nuevo del operador. Las reglas permiten crear lecturas y bloquean modificaciones y borrados desde los clientes.

## Configuración y demostración

1. En el proyecto de Firebase `smartroof-8f5c0` usa la base Firestore `(default)` y las reglas de `firestore.rules`. En una instalación nueva, crea primero la base en modo nativo, despliega con `firebase deploy --only firestore:rules --project smartroof-8f5c0` y asigna los tres documentos de rol usando los UID ya existentes de Firebase Authentication. Los operadores A y B tienen el mismo rol.
2. Abre el [proyecto SmartRoof en Wokwi](https://wokwi.com/projects/482431693944384513) y reemplaza `sketch.ino` con la versión local. Conserva el diagrama y las bibliotecas. Arranca la simulación, ejecuta `wokwi/Copiar-Token.ps1` en el PC, pega el token en el monitor serial y presiona Enter.
3. Cambia la temperatura en Wokwi. Comprueba que ambos Android actualicen el valor en vivo. Espera dos mensajes `Firestore historial: HTTP 200, id …`. En **Firestore Database → Datos → roof → state → history**, muestra los dos documentos y compara su `timestamp`. La diferencia será de unos 30 segundos de simulación.
4. Envía una orden de 45° desde un Android y muestra que el servo se mueve en Wokwi y el otro Android recibe el ángulo aplicado. Activa automático y lluvia y comprueba el cierre a 0°.
## Contingencia y autenticación · Unidad 4

El ESP32 continúa leyendo los sensores y aplicando la lógica local durante el corte. En manual mantiene la última orden recibida. Al volver, consulta la orden vigente y procesa el historial en otra tarea. El estado actual se envía por separado. Las tareas de red comparten un mutex para evitar dos conexiones TLS simultáneas. La captura de sensores y el servo no esperan ese mutex. Una desconexión larga puede superar la capacidad de RAM. El almacenamiento permanente sigue en Firestore.

Android recupera la última lectura y hasta 12 registros disponibles en la caché local de Firestore para la misma cuenta previamente autorizada. Indica la fecha y bloquea el envío al detectar la desconexión. Al salir de la cuenta elimina la autorización local de lectura de caché. Una revocación remota solo puede detectarse al recuperar red.

El modo renovable intercambia la credencial de renovación por un token de acceso mediante POST HTTPS a securetoken.googleapis.com/v1/token con un formulario codificado. Sustituye la credencial si Firebase entrega otra. Solicita la renovación cinco minutos antes del vencimiento habitual de una hora o al recibir HTTP 401. Los reintentos fallidos se espacian hasta dos minutos. Una credencial revocada o un reinicio requieren volver a provisionar la sesión. El firmware no escribe las credenciales en flash.

Referencia técnica [API REST de Firebase Authentication](https://firebase.google.com/docs/reference/rest/auth).

### Evidencia de recuperación en Wokwi · 16 de diciembre de 2026

La prueba pausó el tráfico de la placa mediante OFFLINE. Tras ONLINE, Firestore devolvió HTTP 200 para cuatro documentos y el contador llegó a cero. Las primeras tres capturas se hicieron durante la pausa. La cuarta se tomó durante la recuperación. Se consultaron los documentos con la cuenta de operador en la ruta `roof/state/history`.

| Documento | Captura UTC | Creación UTC |
|---|---|---|
| b1f95793c19e4ed7-00000001 | 13:42:13 | 13:44:01 |
| b1f95793c19e4ed7-00000002 | 13:42:43 | 13:44:19 |
| b1f95793c19e4ed7-00000003 | 13:43:13 | 13:44:37 |
| b1f95793c19e4ed7-00000004 | 13:43:43 | 13:44:56 |

El ESP32 recuperó la orden manual de 45°. Se observaron fallos TLS intermitentes antes de incorporar la exclusión mutua de conexiones. La prueba cubre una pausa breve. La capacidad de dos horas es un cálculo de diseño y no corresponde a la duración medida del ensayo.

En el Pixel 9 se cerró y se abrió SmartRoof con modo avión. El operador A pudo consultar los 45° y el historial en caché. Tras restaurar la red volvió el indicador de ESP32 en línea. En el PC, Firebase emitió un nuevo token de 3600 segundos y aceptó la consulta de la orden. Este resultado no valida el temporizador de renovación en el microcontrolador.

En la segunda prueba, con las conexiones TLS serializadas, dos peticiones de renovación con datos ficticios fallaron en la negociación TLS antes de recibir respuesta HTTP. La cola conservó las capturas. Tras ingresar un token temporal válido, el monitor confirmó tres respuestas HTTP 200 (serie `a4f97e754542c51c`, secuencias 1 a 3) y cero pendientes. Firestore registró las capturas a las 13:47:29, 13:48:00 y 13:48:32 UTC. El intervalo configurado es de 30 segundos y puede variar con la carga de la simulación. Durante la recuperación, el estado informó inicialmente 65° en automático hasta que se publicó la siguiente lectura de 45° en manual. El Pixel 9 terminó en línea, con 45° en manual. Queda pendiente verificar la renovación autónoma con una identidad de prueba en hardware de confianza.

## Pronóstico del cultivo

Android consulta [Open-Meteo](https://open-meteo.com/en/docs) por HTTPS para los próximos siete días, incluido hoy. Muestra el estado previsto del cielo, las temperaturas mínima y máxima en °C y la mayor probabilidad horaria de precipitación de cada día. Destaca el máximo de la semana si alcanza el 50 %. Un guion indica ausencia de dato.

La ubicación inicial de ejemplo es Santiago. Cambiar permite buscar una localidad chilena mediante el [geocodificador de Open-Meteo](https://open-meteo.com/en/docs/geocoding-api) con datos de GeoNames. La búsqueda transmite el nombre introducido y el pronóstico usa las coordenadas de la localidad seleccionada. No se solicita GPS. Cada instalación conserva su elección y la última respuesta. La app intenta renovar el pronóstico cuando tiene una hora de antigüedad o cambia el día local. Actualizar fuerza una consulta.

Para demostrarlo, abre el panel, toca la franja de siete días sobre el techo y luego Cambiar, busca Temuco y elige la región correspondiente. Comprueba los siete días y la fecha de actualización. En modo avión vuelve a abrir la app con la misma sesión y compara las previsiones guardadas. Restaura la conexión. El pronóstico es orientativo y no altera los sensores, las órdenes de Firestore ni el servo.
