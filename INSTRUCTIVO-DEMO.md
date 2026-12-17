# SmartRoof · Instructivo de prueba y video

## 1. Estado de esta entrega

- **Acceso de operador** autentica las dos cuentas con Firebase Authentication. Ambas usan el mismo rol de operador y ven los mismos valores de Firestore.
- El ESP32 envía JSON por HTTPS. Firestore guarda el estado actual, el historial y la orden más reciente en documentos separados.
- En la prueba de Wokwi se observaron dos documentos con identificadores distintos y 30 segundos entre sus marcas de tiempo. Una orden de 45° desde el operador A se reflejó en el estado informado por el ESP32.
- El circuito y el firmware están en la carpeta `wokwi` del repositorio. La prueba del servo y los dos Android se realiza siguiendo las secciones 2 a 4.

## 2. Preparar dos Android

1. Abre `C:\dev\SmartRoof` en Android Studio y espera la sincronización de Gradle.
2. Abre **Tools → Device Manager** y arranca dos AVD distintos, por ejemplo Pixel 9 y Pixel 9 Pro. También puedes usar un AVD y un teléfono con depuración USB, o dos teléfonos. Ambos necesitan acceso a Internet.
3. Selecciona **app** y usa **Run** una vez por dispositivo. También puedes instalar el mismo APK en ambos con los comandos siguientes. Usa dos números de serie distintos.
4. Coloca ambos Android uno al lado del otro. Al abrir SmartRoof, cada uno muestra **Acceso de operador** si no tiene una sesión activa. Usa **operador-a** en el primero y **operador-b** en el segundo. Si la app ya tenía sesión, cierra sesión para elegir la cuenta correcta.
5. Una vez iniciado Wokwi, ambos deben mostrar **ESP32 en línea** y los mismos valores confirmados. Si aparece **Sin lecturas recientes del ESP32**, comprueba que Wokwi tenga red y publique un estado reciente.

```powershell
$adb = "$env:USERPROFILE\AppData\Local\Android\Sdk\platform-tools\adb.exe"
& $adb devices -l
& $adb -s emulator-5554 install -r 'C:\dev\SmartRoof\app\build\outputs\apk\debug\app-debug.apk'
& $adb -s emulator-5556 install -r 'C:\dev\SmartRoof\app\build\outputs\apk\debug\app-debug.apk'
```

### Credenciales en este PC

Las credenciales ficticias se guardaron cifradas para la misma cuenta de Windows, en `%LOCALAPPDATA%\SmartRoofDemo`. Con la grabación detenida, copia primero el correo y después la contraseña. Cambia `operador-a` por `operador-b` en el segundo Android. Puedes pegarlos en el emulador desde el equipo. Limpia el portapapeles al terminar.

```powershell
$cred = Import-Clixml "$env:LOCALAPPDATA\SmartRoofDemo\operador-a.xml"
$cred.UserName | Set-Clipboard
# Pega el correo y luego ejecuta la línea siguiente.
$cred.GetNetworkCredential().Password | Set-Clipboard
# Pega la contraseña, inicia sesión y luego limpia el portapapeles.
Set-Clipboard -Value ''
```

## 3. Preparar Wokwi

1. Abre el [proyecto SmartRoof en Wokwi](https://wokwi.com/projects/482431693944384513) y carga el `sketch.ino` local. Si preparas una copia, incluye `diagram.json` y `libraries.txt` con **ArduinoJson 7** y **ESP32Servo**.
2. Confirma que aparezcan la placa, el termistor, el sensor de luz, el interruptor de lluvia y el servo. Inicia la simulación y abre **Serial Monitor**. Antes de grabar, envía al monitor una línea de configuración para esta ejecución. El firmware conserva los valores en RAM y debes ingresarlos de nuevo si reinicias el ESP32.
3. Si el monitor indica que la autenticación falló, verifica que usaste la identidad **dispositivo**. Si aún no llega telemetría, comprueba la salida Wi‑Fi y la sincronización de hora que usa TLS. Mantén la grabación pausada mientras configuras el dispositivo.

```powershell
& 'C:\dev\SmartRoof\wokwi\Copiar-Token.ps1'
```

Usa únicamente las identidades ficticias y mediciones de la demostración. La pasarela pública de Wokwi monitorea conexiones. Excluye contraseñas, tokens y la línea de configuración de las capturas, el video y los archivos compartidos. [Red de ESP32 en Wokwi](https://docs.wokwi.com/guides/esp32-wifi)

## 4. Pruebas para demostrar

| Prueba | Acción | Resultado que debes mostrar |
|---|---|---|
| Acceso | Prueba una contraseña incorrecta y luego entra en ambos Android con sus cuentas. | El primer intento se rechaza. A y B ven el panel mediante sesiones distintas. |
| Control entre dos Android | En A fija 45° y pulsa **Aplicar manual · 45°**. | A registra la orden. En Wokwi gira el servo. B muestra 45° en **Ángulo aplicado**, sin pulsar nada. |
| Lluvia y modo automático | Desde A activa **Automático**. Luego alterna el interruptor de lluvia en Wokwi. | Wokwi detecta la lluvia y aplica 0°. Ambos Android muestran lluvia y 0°. |
| Temperatura y luz | Cambia cada sensor en Wokwi por separado. | Los valores cambian en ambos paneles. La medición queda en el historial con hora y valores cuando se cumple el intervalo de 30 segundos. |
| Conectividad Android | Desactiva la red de B durante unos segundos y vuelve a activarla. Mientras está desconectado, cambia una medición en Wokwi. | B informa que perdió Firebase, deshabilita las órdenes y recupera el estado y el historial al reconectarse. |
| Conectividad ESP32 | Si el entorno permite cortar su red sin reiniciar el ESP32, interrumpe la conexión durante varias muestras y restáurala. | La app pasa a **Sin lecturas recientes del ESP32** cuando caduca el estado y al volver aparecen las muestras retenidas. Si detienes la simulación, solo estás demostrando pérdida y recuperación del enlace. |
| Seguridad | Enseña las reglas publicadas y la evidencia de la prueba REST de roles. | Solo operador escribe órdenes, solo dispositivo publica datos, se rechazan 91° y las escrituras indebidas, y el dispositivo no puede reescribir una lectura histórica. |

El microcontrolador conserva hasta 240 muestras en RAM durante un corte. Al reiniciar pierde la cola de RAM. Si se llena, reemplaza la más antigua en espera. La app recupera la caché de la misma sesión autorizada y sincroniza el historial mientras el panel está abierto. Si el dispositivo deja de reportar, puedes guardar la última orden en Firebase para cuando se reconecte. Los controles se bloquean si Android pierde Firebase. **Ángulo aplicado** es el valor que el firmware aplicó al servo simulado. La demo no incluye un sensor independiente de posición.

## 5. Qué justificar ante el docente

- **Problema y alcance.** SmartRoof permite monitorear temperatura, luz y lluvia y ajustar una pérgola. En esta evaluación, el ESP32, los sensores y el servo corren en Wokwi. Android y Firebase intervienen en la demostración.
- **Diseño y herramientas.** Kotlin, Compose y Material 3 construyen las pantallas. MVVM y repositorios separan la vista, el estado y Firebase. Para el mockup, presenta tres cuadros con flechas **Acceso → panel → control e historial**. Incluye qué muestra cada pantalla y dónde actúa el usuario.
- **Comunicación.** Android A → Firestore → ESP32 → Firestore → Android B. Wi‑Fi ofrece alcance dentro de su red e Internet permite comunicar equipos en redes distintas. El dispositivo actualiza el estado y consulta órdenes con frecuencia. En una tarea aparte envía al historial una medición cada 30 segundos. Justifica el intervalo por capacidad de respuesta y frecuencia de transmisión. El consumo energético sigue pendiente de medición.
- **Almacenamiento.** Cloud Firestore guarda el último estado y las entradas históricas. Abre **Firestore Database → Datos → roof → state → history** y muestra dos IDs distintos y sus marcas de tiempo, separadas por unos 30 segundos. Enseña los mismos valores en Android. Explica que la petición de A y el estado informado son operaciones distintas.
- **Seguridad alineada con la guía ISO 27400.** Muestra TLS, autenticación separada por operador y dispositivo, denegación por defecto y validación de modo y ángulo. Usa evidencia de pruebas concretas al explicar cada medida.
- **Criterios 3.1.** Confirma con el docente si se evalúan ahora. El monitor serial se usa para configurar el ESP32 y observar su diagnóstico. La comunicación entre Android y el ESP32 va por Wi‑Fi y Firebase. Quedan por demostrar la comunicación serial bidireccional con Android, mediciones de consumo y las pruebas de compatibilidad que indique el docente.

## 6. Guion de video de 4 a 5 minutos

| Tiempo aproximado | Qué mostrar y decir |
|---|---|
| 0:00–0:35 | Presenta la pérgola y su problema. Enseña el esquema con los dos Android, Firebase y el ESP32 de Wokwi. |
| 0:35–1:10 | Enseña el circuito, enumera sus componentes y abre ambos Android. Muestra el rechazo de un acceso y el acceso correcto sin exponer la contraseña. |
| 1:10–2:10 | Deja visibles la app A, Wokwi y la app B. Envía 45° desde A y espera a que B muestre 45° y se vea mover el servo. |
| 2:10–3:05 | Activa automático y lluvia. Muestra 0°, el estado de lluvia en ambos paneles y la entrada nueva con fecha y hora en Firebase. |
| 3:05–4:05 | Muestra un corte de red y la recuperación. Abre las reglas y explica los permisos y el rechazo de un ángulo fuera del rango. |
| 4:05–4:40 | Resume por qué se usaron Wi‑Fi y Firebase, qué se probó y qué quedó para la etapa siguiente. |

Antes de grabar haz el recorrido completo una vez. En AAI, la guía pide un archivo de texto con el enlace real al video y el enlace real al repositorio de GitHub. Abre ambos enlaces con una sesión que tenga los mismos permisos que tendrá el docente y verifica que se puedan consultar.

Consulta [DATOS-IOT.md](DATOS-IOT.md) para ver el JSON, los métodos HTTP y el proceso de validación del historial.

## Pruebas de contingencia · Unidad 4

Usa la versión local de `wokwi/sketch.ino`. Comprueba que al arrancar aparece el mensaje de pruebas con OFFLINE, ONLINE y RENOVAR. Evita usar dos simulaciones autenticadas a la vez.

1. En Android inicia sesión con red. Espera una lectura e historial. Activa el modo avión solo en el emulador, cierra y vuelve a abrir la app sin cerrar sesión. Muestra la fecha de la última lectura y los controles deshabilitados. Restablece la red y verifica que reaparecen los datos actuales.
2. Con el ESP32 conectado envía `OFFLINE` por el monitor serial. Se pausa la sincronización de la placa, sin cortar la red del PC. Una solicitud en curso puede finalizar. Cambia la temperatura y espera 95 segundos de simulación. Muestra el contador de RAM y el control local. No reinicies la placa.
3. Envía `ONLINE`. Verifica que disminuye el contador de pendientes. Comprueba en Firestore los ID únicos y las horas de captura de las muestras recuperadas. Los envíos pueden llegar juntos. La separación de 30 segundos corresponde a las capturas.
4. Para comprobar desde el PC la renovación y el acceso del dispositivo sin copiar credenciales ejecuta `& .\wokwi\Copiar-Token.ps1 -VerificarRenovacion`.
5. Para la demo pública conserva el modo temporal habitual. Solo en una placa o simulación de confianza, con cuenta exclusiva de pruebas, ejecuta `& .\wokwi\Copiar-Token.ps1 -Renovable`. Pega una vez en el monitor serial, pulsa Enter y limpia el portapapeles. La línea contiene una credencial duradera. Exclúyela de capturas, grabaciones, archivos y GitHub.
6. Tras el primer mensaje de sesión renovada, envía `RENOVAR` sin parámetros para forzar otro intercambio sin esperar una hora. Espera el segundo mensaje y verifica una escritura posterior. Este ensayo comprueba el intercambio forzado. Para validar el temporizador deja la sesión activa durante al menos 55 minutos de simulación y observa una nueva renovación sin intervención.
