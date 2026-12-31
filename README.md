# Finanzas para Android

Finanzas personales en el celular, sin depender de un servidor. La aplicación incluye la web de Finanzas y su base de datos (PocketBase). Además lee los avisos de tus bancos y los registra como movimientos.

## Qué hace

- **Todo en el celular.** Resumen, gastos, ahorros, movimientos, cuentas y ajustes funcionan sin conexión.
- **Avisos del banco.** Cada notificación o SMS de un banco elegido crea un movimiento. Si falta un dato, el aviso queda en «Por revisar». Los códigos de verificación se descartan y su texto no se guarda.
- **Respaldos.** En Google Drive, a mano o cada día, y en archivos del celular. Pueden protegerse con clave. En Drive se conserva una copia por día de la última semana, una por semana de las últimas cuatro y una por mes de los últimos tres.
- **Modo servidor.** Muestra una dirección para abrir la vista de escritorio desde otro equipo de la misma red.
- **MCP.** Permite que un asistente consulte los datos y configure cuentas y avisos. Está apagado al instalar.
- **Bloqueo.** Usa la huella o el bloqueo de pantalla del celular.

## Capturas

Los nombres y montos son ficticios.

| Resumen | Movimientos | Análisis | Cuentas |
| --- | --- | --- | --- |
| <img src="docs/capturas/resumen.png" width="200" alt="Saldo, reservas, deudas y gastos del mes"> | <img src="docs/capturas/movimientos.png" width="200" alt="Movimientos de cada día"> | <img src="docs/capturas/analisis.png" width="200" alt="Gastos del mes por categoría"> | <img src="docs/capturas/cuentas.png" width="200" alt="Saldo de cada cuenta"> |

| Avisos del banco | Respaldos | Modo servidor | Actualizaciones |
| --- | --- | --- | --- |
| <img src="docs/capturas/avisos.png" width="200" alt="Avisos del banco por revisar"> | <img src="docs/capturas/respaldos.png" width="200" alt="Copias de seguridad en Google Drive y en archivos"> | <img src="docs/capturas/servidor.png" width="200" alt="Dirección para abrir Finanzas desde otro equipo"> | <img src="docs/capturas/actualizaciones.png" width="200" alt="Descarga de una versión nueva"> |

Vista de escritorio desde otro equipo, con el modo servidor activo:

<img src="docs/capturas/escritorio.png" width="820" alt="Resumen en la vista de escritorio">

## Instalar

Requiere Android 10 o posterior y un procesador ARM de 64 bits. Descarga el APK desde [Releases](https://github.com/wfpaisa/finanzas-app/releases/latest) y ábrelo en el celular, o instálalo por USB:

```sh
adb install -r Finanzas-1.1.6.apk
```

Android limita los permisos de notificaciones y SMS en las aplicaciones instaladas fuera de Play Store. Si aparece «Configuración restringida», abre la información de Finanzas en los ajustes de Android, toca el menú de tres puntos y elige **Permitir ajustes restringidos**.

## Configurar los avisos

1. Abre **Más → Avisos del banco → Configurar avisos**.
2. Finanzas marca los bancos conocidos que encuentre: Bancolombia, Nequi, Nubank y Bold. Elige la cuenta de cada uno o deja que se cree.
3. Concede los permisos y toca **Activar avisos**.

Para otro banco abre **Opciones avanzadas**. Ahí puedes elegir cualquier aplicación instalada, escribir el inicio de un SMS, agregar palabras de alerta, excluir aplicaciones, asignar cuentas por terminación, probar un aviso sin registrarlo o pegar la configuración exportada por la aplicación anterior.

## Actualizaciones

Cada vez que se abre, Finanzas consulta si hay una versión nueva en Releases y muestra un aviso para instalarla. Si cierras el aviso, puedes actualizar después en **Más → Actualizaciones**, donde también se desactiva la búsqueda al abrir. Al pulsar **Descargar e instalar**, la aplicación comprueba el tamaño, la huella SHA-256, el paquete y la firma del APK antes de abrir el instalador de Android. Android pide confirmar cada instalación y conserva tus datos.

Para que una versión se pueda instalar así, publica en Releases un solo APK firmado con la misma llave, con una etiqueta como `v1.2.0` y un `versionCode` mayor.

## Traer los datos de la versión web

En la web, entra a **Ajustes → Cuenta y datos** y toca **Exportar mis datos**. En el celular crea tu cuenta, entra a **Más → Respaldos → Importar y exportar** y toca **Importar datos**. Las copias de seguridad de esa misma pantalla guardan la base completa y solo se abren con la aplicación de Android.

## Google Drive

Cada persona que compile la aplicación necesita su propio identificador de Google. Los pasos están en [docs/google-drive.md](docs/google-drive.md). Sin él funcionan los respaldos en archivos.

## Modo servidor y MCP

En **Más → Modo servidor** activa el interruptor y abre la dirección indicada, por ejemplo `http://192.168.0.10:3434`, en un equipo de la misma red. La conexión usa HTTP sin cifrar: úsala solo en redes de confianza. El panel de administración de PocketBase no es accesible desde la red.

Para el MCP activa también **Acceso por MCP**, crea un token en **Ajustes → Acceso por API** y conecta el cliente a `http://<dirección>:3434/mcp` con la cabecera `Authorization: Bearer <token>`. Un token de lectura solo consulta; uno de escritura también crea cuentas, movimientos y reglas de avisos. Los cambios en los bancos permitidos muestran una notificación en el celular.

## Compilar

Necesitas JDK 21, Android SDK 36 y Bun.

```sh
(cd web && bun install)
scripts/preparar-servidor.sh   # compila la web y descarga PocketBase verificando su huella
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
```

Repite `preparar-servidor.sh` cuando cambies la web, los hooks o las migraciones.

### Firma

Sin `keystore.properties`, la versión de publicación se firma con la llave de depuración del equipo. Android solo actualiza una aplicación si el APK nuevo tiene la misma firma. Para usar una llave propia créala fuera del repositorio:

```sh
keytool -genkeypair -v -keystore ~/finanzas.jks -alias finanzas -keyalg RSA -keysize 4096 -validity 10000
```

Luego crea `keystore.properties` en la raíz, que git ignora:

```properties
storeFile=/ruta/a/finanzas.jks
storePassword=
keyAlias=finanzas
keyPassword=
```

Al cambiar de llave hay que desinstalar la aplicación anterior, lo que borra sus datos. Guarda antes un respaldo en un archivo y registra la nueva huella SHA-1 en Google.

## Pruebas

```sh
(cd web && bun run test && bun run check)
./gradlew testDebugUnitTest
```

Para probar en un emulador x86_64 desactiva el filtro seccomp de Android, que bloquea llamadas de la versión x86_64 de PocketBase: `adb root`, `adb shell setenforce 0` y reinicia el sistema con `adb shell stop` y `adb shell start`. Los celulares ARM no usan esas llamadas.

## Estructura

| Carpeta | Contenido |
| --- | --- |
| `app/` | Aplicación Android en Kotlin: avisos, respaldos, modo servidor y bloqueo |
| `web/` | Web en Svelte y hooks de PocketBase |
| `docs/` | Contratos internos, textos y Google Drive |
| `scripts/` | Preparación de la web y del servidor incluidos |
