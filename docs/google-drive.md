# Configurar Google Drive para Finanzas

Google identifica la instalación por el nombre del paquete y la huella SHA-1 de su certificado. Configura ambos en el mismo proyecto de Google Cloud que usará la aplicación.

## 1. Crear el proyecto y habilitar Drive

1. Abre [Google Cloud Console](https://console.cloud.google.com/projectcreate) con la cuenta que administrará el proyecto.
2. Selecciona **Nuevo proyecto**, escribe un nombre, elige la organización o ubicación si corresponde y pulsa **Crear**.
3. Selecciona el proyecto nuevo en la barra superior. Abre **APIs y servicios → Biblioteca**, busca [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com) y pulsa **Habilitar**.

## 2. Configurar el consentimiento

1. En [Google Auth Platform](https://console.cloud.google.com/auth/overview), pulsa **Comenzar** si es la primera vez que configuras el proyecto.
2. En **Información de la aplicación**, escribe Finanzas y selecciona un correo de asistencia que controles.
3. En **Público** elige **Externo** para admitir cuentas personales. **Interno** solo sirve para usuarios de la misma organización de Google Workspace.
4. Completa la información de contacto, revisa las condiciones y confirma la creación.
5. En **Público → Usuarios de prueba → Agregar usuarios**, agrega las cuentas que usarás mientras el proyecto esté en pruebas y guarda los cambios.
6. En **Acceso a los datos → Agregar o quitar permisos**, busca y selecciona únicamente `https://www.googleapis.com/auth/drive.file`. Pulsa **Actualizar** y **Guardar**. Este permiso permite administrar los archivos que la persona comparte con Finanzas o que Finanzas crea en Drive.

Consulta la [guía de consentimiento de Google](https://developers.google.com/workspace/guides/configure-oauth-consent).

## 3. Obtener las huellas de firma

Desde la raíz del proyecto ejecuta

```sh
./gradlew :app:signingReport
```

Copia el valor **SHA1** de cada variante en la consola de Google. Si falta `keystore.properties`, la variante de publicación también usa la firma de depuración. Al cambiar de certificado registra la nueva combinación. Si distribuyes por Google Play con firma de aplicaciones, usa también la huella del certificado de firma de la aplicación que aparece en **Integridad de la aplicación** de Play Console. La clave de carga puede ser distinta.

## 4. Crear los clientes de Android

En [Google Auth Platform → Clientes](https://console.cloud.google.com/auth/clients) pulsa **Crear cliente** y selecciona **Android**. Asigna un nombre, escribe el paquete y pega la huella SHA-1 correspondiente. Pulsa **Crear** y repite para cada combinación.

| Variante | Paquete | Huella |
| --- | --- | --- |
| Depuración | `app.finanzas.debug` | SHA1 de debug |
| Publicación | `app.finanzas` | SHA1 de release |

Android resuelve el cliente mediante Google Play Services. No copies secretos, certificados ni credenciales al repositorio. Consulta [Crear credenciales de acceso](https://developers.google.com/workspace/guides/create-credentials).

## 5. Probar y publicar

En un celular con Google Play Services abre **Más → Respaldos**, conecta Drive con una cuenta de prueba, concede el permiso y pulsa **Respaldar ahora**. Comprueba que la copia aparezca en la lista y en la carpeta **Finanzas - Respaldos**.

En proyectos externos en pruebas el permiso puede vencer a los siete días. Si ocurre, vuelve a conectar Drive. Para quitar ese límite abre **Google Auth Platform → Público → Estado de publicación**, pulsa **Publicar aplicación** y confirma el paso a **En producción**. Completa la verificación si Google la solicita y vuelve a conectar las cuentas autorizadas durante las pruebas. Publicar la pantalla de consentimiento es independiente de publicar el APK en Google Play. Consulta las [condiciones de vencimiento de Google OAuth](https://developers.google.com/identity/protocols/oauth2#expiration).
