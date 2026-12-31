# Plan de Finanzas para Android

## Objetivo

Una sola app con la vista móvil actual (igual o mejor), registro automático desde avisos bancarios, respaldos en Google Drive y un modo servidor que muestra la vista de escritorio desde otro equipo por IP. Funciona sin internet y sin servidor externo.

## Arquitectura

```
App Android (app.finanzas, minSdk 29, targetSdk 36)
├─ WebView ── http://127.0.0.1:3434 ── vista móvil (web/, Svelte)
│     └─ puente JSON "FinanzasAndroid" (solo ese origen)
├─ Proceso hijo PocketBase 0.40.4 (libpocketbase.so en nativeLibraryDir)
│     └─ filesDir/pb_data · hooks, migraciones y web sacados de assets
├─ Captura: NotificationListenerService + SMS → filtro → cola cifrada (Room/SQLCipher)
│     └─ POST /api/finanzas/dispositivo/aviso → movimiento
├─ Respaldos: WorkManager → copia de PocketBase → cifrado → Google Drive
└─ Modo servidor: servicio en primer plano; PocketBase escucha en 0.0.0.0:3434
```

Decisiones:
- Se conserva PocketBase para no reescribir reglas, programados, adjuntos, API, invitaciones ni vista de escritorio.
- Puerto fijo 3434: el origen no puede cambiar, porque ahí viven la sesión y las preferencias del WebView.
- Apagado, el servidor solo escucha en 127.0.0.1. En modo servidor escucha en 0.0.0.0.
- Sin Compose. Las pantallas nuevas se hacen en Svelte con los componentes actuales. Lo nativo muestra solo la carga, el error de arranque y el bloqueo.

## Seguridad

- Cada arranque crea una clave aleatoria `FINANZAS_DEVICE_KEY` (variable de entorno del proceso hijo). Las rutas `/api/finanzas/dispositivo/*` exigen la cabecera `X-Finanzas-Dispositivo` y origen loopback; si falta la variable responden 404.
- Antes de cargar el WebView, la app comprueba que quien responde en 3434 es su proceso: `GET /api/finanzas/dispositivo/hola?nonce=…` devuelve HMAC-SHA256(nonce, clave) en hex. Si otra app ocupa el puerto se muestra un error y no se carga nada.
- Desde equipos que no son loopback se bloquean `/_/`, `/api/collections/_superusers/*`, `/api/backups*`, `/api/settings*`, `/api/logs*` y `/api/finanzas/setup` (POST).
- Límite de intentos de entrada activado en PocketBase.
- El WebView solo navega a su origen. Los enlaces externos abren el navegador. Depuración web solo en debug. El puente valida origen y marco principal.
- No se registran en logcat textos de avisos, claves ni la salida de PocketBase.
- Notificaciones con código de verificación: nunca se guarda su texto.
- Tráfico en claro permitido solo para 127.0.0.1 (network_security_config); Drive va por HTTPS.

## Rutas del servidor para el celular

- `GET /dispositivo/hola?nonce=` → `{ firma }`.
- `POST /dispositivo/aviso` con `{ owner, external_id, origin, sms, sender, title, text, received_at (ms), choice? }`. `origin` es `app:<paquete>` o `sms:<prefijo normalizado>`. `choice` = `{ type?, amount?, account?, to_account?, category?, description?, remember? }`. Respuesta 200 siempre que se entendió la petición:
  - `{ status: "created"|"duplicate", transaction }`
  - `{ status: "review", reason: "account"|"to_account"|"type"|"amount"|"currency", parsed: { type, amount, currency, description, ref, account, to_account } }`
  - `{ status: "ignored", reason: "declined"|"deleted" }`
- `GET /dispositivo/reglas?owner=` y `POST /dispositivo/reglas` `{ owner, origin, ref, account }` (account vacío la borra).
- `POST /dispositivo/automatico` → registra programados y ahorros pendientes de todos.
- `POST /dispositivo/respaldo` → `{ name }`, archivo en `pb_data/backups/`.

Reglas del intérprete (`pb_hooks/lib/avisos.js`, funciones puras, con pruebas en Bun):
- **Monto.** `$90,500.00`→90500; `$72.310,25`→72310.25; `$7,45`→7.45; `$640.500`→640500; `COP 50.000`; `$1000000`. Un separador final seguido de 1 o 2 dígitos es decimal; de 3 es de miles. Ignora los montos precedidos por saldo, cupo, disponible o comisión. USD u otra moneda → `review/currency`.
- **Rechazos.** “rechazada”, “no fue exitosa”, “declinada”, “fallida”, “no se pudo”, “sin fondos” → `ignored/declined`.
- **Tipo.** Ingreso: recibiste, te enviaron, te transfirieron, te consignaron, consignación, abono, nómina, devolución, reverso, reembolso. Transferencia: pago de tu tarjeta de crédito, o envío a una cuenta propia reconocida por ref; exige ambas cuentas. Gasto: compraste, compra, pagaste, pago, enviaste, transferiste, retiraste, retiro, débito. Sin verbo reconocible → `review/type`.
- **Comercio.** Lo que sigue a “en”, “a” o “de” (ingreso), sin fecha, hora, tarjeta, saldo ni teléfono; máximo 80 caracteres. Sin comercio: “Aviso de <banco>”.
- **Cuenta.** 1) regla (origen, terminación); 2) terminación en `accounts.refs`; 3) regla del origen sin terminación; 4) la única cuenta activa. Si ninguna, `review/account`. Una terminación desconocida nunca usa la regla general si existe otra regla para el mismo origen con una terminación distinta.
- **Categoría.** La del movimiento más reciente de esa persona con la misma descripción y tipo; si no hay, vacía. Así basta corregirla una vez.
- **Repetidos.** Por `external_id`; por marca en `ignored_imports` (la persona lo borró) → `ignored/deleted`; y por mismo dueño, tipo, monto y cuenta con otro `origin` a menos de 10 minutos (SMS y app avisan lo mismo) → `duplicate`. Dos compras iguales del mismo origen sí cuentan. Un traslado entre cuentas propias puede traer dos avisos, el de salida y el de ingreso: queda solo la transferencia.
- **Mensajes informativos.** Resúmenes y publicidad con monto no son movimientos → `ignored/informative`: “gastaste $… en 2026”, “fue tu gasto en …”, “tu informe”, “te pedimos disculpas”, “tienes … disponibles”, “cupo aprobado”, “tu factura vence”, “recuerda pagar”. Se evalúa antes que el tipo.
- **Formas que debe entender** (datos ficticios): `Banco Demo: Compraste COP60.000,00 en TIENDA DEMO con tu T.Cred *1234, el 26/12/2026 a las 09:30. Si tienes dudas, encuentranos aqui: 6010000000`; `Banco Demo: Transferiste $85,000 desde tu cuenta *1234 a la cuenta *00000005678 el 30/12/2026 a las 10:15. ¿Dudas? Llamanos al 018000000000`; `Banco Demo: Recibiste un pago de Nomina de EMPRESA DEMO por $2,500,000.00 en tu cuenta de Ahorros *1234`; título `Compra aprobada por $45.000,00` con texto `Tu compra en Tienda Demo por $45.000,00 con tu tarjeta terminada en 1234 ha sido APROBADA.` “Recibiste un pago” es ingreso. La ref de origen es la de “con tu/desde tu”; la de destino, la de “a la cuenta”. Los teléfonos nunca son montos ni refs. Se quita la puntuación del final del comercio y se muestra en formato de título si viene en mayúsculas.
- **Fecha.** Si el texto trae fecha y hora válidas, no futuras y con menos de 60 días, se usan en lugar de `received_at` (los avisos pueden llegar tarde).
- Todo en una transacción de base de datos. `source = "notificacion"`. Notas: “Registrado desde un aviso de <remitente>.” sin copiar el texto. La fecha es la del día en Colombia (UTC-5) de `received_at`, con el mismo formato que usa la app.

Datos nuevos: `accounts.refs`; `aviso_rules` (owner, origin, ref, account); `avisos` (owner, external_id, origin, received_at, type, amount, account, transaction), ambas sin acceso por API. `transactions.source` acepta `notificacion`. `aviso_rules` y `accounts.refs` viajan en el respaldo JSON. Se apaga el respaldo automático de PocketBase: lo hace la app.

## Configuración sencilla

- Catálogo `web/src/lib/bancos.ts` (público, sin datos personales): Bancolombia (`co.com.bancolombia.personas.superapp`, SMS `Bancolombia:`), Nequi (`com.nequi.MobileApp`), Nubank (`com.nu.production`), Bold (`co.bold`, SMS `BoldCF:`). Palabras de alerta sugeridas: Pagaste, Recibiste, Transferiste, Compraste.
- La app detecta cuáles están instaladas y las propone ya marcadas; la persona elige la cuenta de cada una y toca “Activar avisos”. Nada se activa sin ese toque. Las palabras de alerta sugeridas se activan en el mismo paso.
- “Agregar otro banco” conserva la configuración manual: cualquier app instalada, inicio de SMS, palabras de alerta y apps excluidas.
- “Pegar configuración” acepta el texto exportado por la app anterior y usa solo `app:`, `prefijo:`, `alerta:` y `excluir:`; ignora el resto sin guardarlo.

## Modo MCP

- Interruptor propio en Modo servidor, apagado por defecto (`FINANZAS_MCP=1` al proceso; apagado, `/mcp` responde 404). Desde otro equipo requiere el modo servidor encendido.
- `POST /mcp`, Streamable HTTP sin estado con respuestas JSON (initialize, notifications/initialized → 202, ping, tools/list, tools/call); GET → 405. Valida `Origin` si viene. Autenticación: `Authorization: Bearer <token de Acceso por API>`. Un token de solo lectura no ve ni ejecuta herramientas que cambian datos.
- Herramientas: `resumen_mes`, `listar_cuentas`, `crear_cuenta`, `editar_cuenta` (incluye terminaciones), `listar_categorias`, `crear_categoria`, `buscar_movimientos`, `registrar_movimiento`, `listar_programados`, `crear_programado`, `ver_configuracion_avisos`, `asignar_cuenta_aviso`, `permitir_origen_aviso`, `quitar_origen_aviso`. Sin herramientas para borrar cuentas, movimientos, usuarios ni respaldos. Todo se limita al dueño del token.
- Los orígenes permitidos viven en el celular. Las dos últimas herramientas dejan una solicitud en `aviso_solicitudes`; la app la aplica al recibirla y muestra una notificación. Rutas: `GET /dispositivo/solicitudes?owner=`, `POST /dispositivo/solicitudes/aplicadas` `{ ids }` y `POST /dispositivo/origenes` `{ owner, items }` (copia para `ver_configuracion_avisos`).
- La vista muestra la dirección `http://IP:3434/mcp`, un enlace a Acceso por API para el token y una configuración lista para copiar.
- Puente: `servidor.mcp` `{ activo }`, `origenes.sugeridos`, `origenes.activar` `{ items, activos }` (`activos: false` pausa la lectura y conserva la configuración), `origenes.importar` `{ texto }`.

## Puente

`FinanzasAndroid.postMessage(JSON)` con `{ id, method, params }`; responde `{ id, ok, result }` o `{ id, ok:false, error }` (texto listo para mostrar). Eventos: `{ event, data }`.

| Método | Resultado |
|---|---|
| `estado` | `{ version, avisos:{ activos, permisoNotificaciones, permisoSms, permisoPublicar, sinRestriccionBateria, pendientes, porRevisar, falloEn }, respaldo:{…}, servidor:{…}, bloqueo:{ activo, disponible } }` |
| `sesion` `{ userId }` | Guarda de quién son los avisos. Vacío al salir: la cola espera |
| `tema` `{ background, dark }` | Colorea las barras del sistema |
| `permiso.pedir` `{ cual: notificaciones\|sms\|publicar\|bateria }` | Abre la solicitud o los ajustes |
| `avisos.listar` `{ grupo: revisar\|registrados\|descartados, antes?, limite? }` | `{ items, hayMas }` |
| `avisos.resolver` `{ id, choice }` | Registra el aviso con lo elegido |
| `avisos.reintentar`, `avisos.descartar`, `avisos.eliminar`, `avisos.recuperar` `{ id }` | |
| `origenes.listar` / `origenes.guardar` `{ tipo: app\|sms\|alerta\|excluida, valor }` / `origenes.eliminar` | |
| `origenes.apps` | Apps instaladas `{ paquete, nombre }` |
| `avisos.visibles` / `avisos.agregarVisible` `{ clave }` | Notificaciones que siguen en la barra |
| `exploracion.estado` / `.iniciar` `{ dias }` / `.detener` / `.listar` / `.borrar` | |
| `reglas.listar` / `reglas.guardar` | Cuentas por origen (pasa al servidor) |
| `avisos.probar` `{ tipo, valor, texto }` | Qué registraría, sin guardar nada |
| `respaldo.estado` / `.conectar` / `.desconectar` / `.configurar` `{ activo, soloWifi, clave? , quitarClave? }` / `.ahora` / `.listar` / `.restaurar` `{ id, clave? }` | |
| `respaldo.guardarArchivo` / `.restaurarArchivo` `{ clave? }` | Selector de archivos de Android |
| `servidor.estado` / `servidor.cambiar` `{ activo }` | `{ activo, direcciones:[url] }` |
| `bloqueo.cambiar` `{ activo }` | |
| `archivo.inicio` `{ nombre, tipo }` / `.parte` `{ id, base64 }` / `.fin` `{ id }` | Exportaciones de la web al selector de archivos |

Eventos: `estado` (algo cambió), `movimientos` (se registró un aviso: recargar), `atras`.

## Vistas

Base visual: la vista móvil actual, con sus tarjetas, `TopBar`, `BackButton`, `Segmented`, `m-menu`, `switch`, `Button`, `Modal`, modo oscuro, tinte y estilo sólido. Áreas táctiles de 44 px o más. Sin desplazamiento horizontal a 360 px. Todas las pantallas tienen estado de carga, vacío y error.

1. **Carga (nativa).** Logo y “Abriendo tus finanzas”. Si falla: qué pasó y “Reintentar”.
2. **Bloqueo (nativo).** Logo, “Finanzas está bloqueada” y “Desbloquear”. Se bloquea tras 1 minuto en segundo plano.
3. **Primer uso (Login).** “Crear cuenta” como hoy y, solo en la app sin usuarios, “Restaurar un respaldo” (Google Drive o archivo).
4. **Resumen, Gastos e ingresos, Ahorros, Movimientos, Cuentas y Análisis.** Iguales. Resumen muestra arriba, solo en la app y si hace falta, una tarjeta breve: avisos por revisar o permiso faltante, con su botón.
5. **Más.** Grupo nuevo “Este celular” antes de Preferencias: Avisos del banco (con contador), Respaldos, Modo servidor (con su estado) e interruptor “Bloqueo de la app”.
6. **Avisos del banco (`?ver=avisos`).** Estado de la lectura; pestañas Por revisar, Registrados y Descartados. Cada fila: comercio, monto, origen y hora. Por revisar abre una hoja con el texto original, tipo, monto, cuenta (y destino si es transferencia), categoría, descripción, “Usar esta cuenta para los próximos avisos de …” y “Registrar movimiento” / “Descartar aviso”. Registrados abre el movimiento. Descartados explica el motivo y permite “Registrar de todos modos”. Botón “Notificaciones visibles”.
7. **Configurar avisos (`?ver=avisos-config`).** Pasos con estado: permisos; bancos permitidos (apps instaladas o inicio del SMS) con su cuenta; cuentas por terminación; palabras de alerta; modo exploración (3, 7 o 14 días); probar un aviso.
8. **Respaldos (`?ver=respaldos`).** Último respaldo, conectar Google Drive, respaldo diario, solo por Wi-Fi, proteger con clave, “Respaldar ahora”, lista de copias con “Restaurar”, y “Guardar en un archivo” / “Restaurar desde un archivo”. Restaurar confirma que reemplaza todos los datos y que antes se guarda la copia actual.
9. **Modo servidor (`?ver=servidor`).** Interruptor, dirección grande con “Copiar dirección”, pasos para abrirla (misma red Wi-Fi, mismo correo y clave) y advertencia de red de confianza.
10. **Escritorio por IP.** La vista actual completa, sin el grupo “Este celular”.

## Respaldos

- `play-services-auth` (AuthorizationClient) con alcance `drive.file`; API REST de Drive con OkHttp; carpeta “Finanzas - Respaldos”; nombres `finanzas-AAAA-MM-DD-HHmm.zip` o `.finz` si va cifrado; se conservan 30.
- Cifrado opcional, sugerido: PBKDF2-HMAC-SHA256 (600 000), AES-256-GCM por bloques con contador y marca de bloque final. La clave se guarda con Keystore para los respaldos automáticos. Sin esa clave el archivo no se puede recuperar.
- Diario con WorkManager. Si el permiso de Google venció, notificación “Vuelve a conectar Google Drive”.
- Restaurar: descargar → descifrar → validar ZIP (sin rutas fuera de la carpeta, con `data.db` íntegra) → copia de seguridad local → detener PocketBase → cambiar carpeta → arrancar y comprobar → si falla, volver a la anterior. Sirve también un respaldo de PocketBase de otra instalación.
- En debug, la dirección de Drive y el token se pueden sustituir para probar con un servidor simulado. En release no existe esa opción.

## Etapas

1. Base nativa: proceso, WebView, puente, bloqueo, archivos.
2. Servidor: migración, intérprete, rutas y pruebas.
3. Avisos, respaldos y modo servidor nativos.
4. Vistas Svelte.
5. Revisión, pruebas en emulador (capturas a 360×800 y 412×915, claro y oscuro) y documentación.
