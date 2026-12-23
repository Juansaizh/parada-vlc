# Parada VLC

![Platform](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Build](https://img.shields.io/badge/GitHub%20Actions-APK%20Release-2088FF?logo=githubactions&logoColor=white)

Aplicación Android nativa para consultar tiempos de llegada en tiempo real, explorar paradas y recorridos en el mapa y programar avisos recurrentes con notificación fija en pantalla de bloqueo para el transporte público de **València** y **Alicante**.

---

## Servicios soportados

El selector de servicios del mapa **filtra automáticamente los operadores según la ciudad más cercana a la zona visible del mapa**: al desplazarte manualmente a Alicante o València, el desplegable muestra únicamente los servicios de esa ciudad.

| Ciudad | Servicio | Operador / Fuente | Datos disponibles |
| :--- | :--- | :--- | :--- |
| **València** | **EMT València** | EMT / Open Data València | Llegadas en tiempo real, posición en vivo de autobuses en ruta, líneas diurnas y red nocturna |
| **València** | **MetroBus** | ATMV (GTFS oficial) | Horarios, paradas y trazados del área metropolitana |
| **València** | **Metrovalencia** | FGV (API en vivo + GTFS) | Previsiones en directo por andén con respaldo GTFS, colores y trazados oficiales (L1–L10) |
| **Alicante** | **Bus Alicante** | Vectalia / TAM (ISAE + GTFS) | Tiempos de paso en tiempo real con respaldo GTFS, paradas urbanas y rutas |
| **Alicante** | **TRAM d'Alacant** | FGV (API en vivo + GTFS) | Previsiones en directo por andén con respaldo GTFS, colores y trazados oficiales (L1–L5, L9) |

---

## Características principales

- **Mapa interactivo inteligente**:
  - Integración nativa con **Google Maps** (`maps-compose`) y mapa interactivo de respaldo en **Canvas** cuando no se configura `MAPS_API_KEY`.
  - Detección automática de la ciudad más cercana al encuadre actual del mapa para cambiar de forma fluida entre los servicios de València y Alicante.
  - Visualización de trazados de líneas, paradas cercanas, buscador por nombre o número de parada, favoritos y apodos personalizados para tus paradas habituales.
- **Avisos programados por franja horaria**:
  - Programa alertas recurrentes seleccionando parada, líneas a vigilar, días de la semana y franja horaria (por ejemplo, de lunes a viernes de 07:45 a 08:30).
  - Utiliza alarmas exactas (`AlarmManager`) y un servicio en primer plano (`LiveWindowMonitorService`) para mostrar una **notificación fija en vivo** en la pantalla de bloqueo con cuenta atrás actualizada, barra visual de aproximación y acciones rápidas (**Actualizar** y **Ya subí**).
- **Diseño Material 3 adaptativo**:
  - Soporte para **Material You** (color dinámico del sistema), tema claro, oscuro o automático.
  - Navegación adaptativa con barra inferior (`NavigationBar`) en teléfonos y barra lateral (`NavigationRail`) en pantallas anchas y tablets.
- **Diagnóstico de permisos y caché local**:
  - Comprobación integrada de permisos de notificaciones, alarmas exactas y exención de optimización de batería para garantizar la puntualidad de los avisos.
  - Intervalo de refresco configurable (30 s / 60 s / 90 s) y gestión del catálogo local de paradas.

---

## Arquitectura y stack técnico

La aplicación sigue el patrón **MVVM** con flujo de estado unidireccional (`StateFlow` + `ViewModel`) y concurrencia mediante **Kotlin Coroutines & Flow**.

- **UI**: Jetpack Compose, Material Design 3, Navigation Compose (`navigation-compose`).
- **Mapas y ubicación**: `maps-compose`, Google Play Services Maps & Location, además de un visor Canvas integrado como fallback.
- **Persistencia local**: Room (catálogo de paradas, favoritos y avisos) y DataStore Preferences (ajustes de usuario).
- **Red y datos**: OkHttp, Retrofit, Moshi y parseo local de feeds GTFS.
- **Segundo plano**: `AlarmManager` (alarmas exactas), `BroadcastReceiver` (arranque y disparos de ventana), `ForegroundService` y `RemoteViews` personalizados para notificaciones en vivo.
- **Toolchain**: Gradle 9.3 (Kotlin DSL), Android Gradle Plugin 9.1, Kotlin 2.4, KSP, `minSdk 24`, `targetSdk / compileSdk 36`.

---

## Descarga e instalación (APK)

Puedes descargar la última versión compilada directamente desde la pestaña **[Releases](../../releases)** del repositorio:

1. Abre la release más reciente y descarga el archivo `ParadaVLC-<versión>.apk`.
2. Ábrelo en tu dispositivo Android (Android 7.0 o superior) y autoriza la instalación de aplicaciones desconocidas si el sistema lo solicita.

---

## Compilación local

### Requisitos previos

- **JDK 21**
- **Android SDK** con `ANDROID_SDK_ROOT` / `ANDROID_HOME` configurado (compileSdk 36)

### 1. Clonar el repositorio

```bash
git clone <url-del-repositorio>
cd <nombre-del-repositorio>
```

### 2. Configurar Google Maps (opcional)

La aplicación utiliza el Secrets Gradle Plugin leyendo el archivo `.env` en la raíz del proyecto (o `.env.example` como respaldo). Si deseas activar los mapas nativos de Google Maps, crea un archivo `.env` en la raíz con tu clave:

```dotenv
MAPS_API_KEY=tu_clave_de_google_maps
```

> Si no defines `MAPS_API_KEY`, la app compila y funciona igualmente usando el mapa interactivo de respaldo integrado.

### 3. Compilar el APK

```bash
./gradlew :app:assembleDebug
```

El APK generado se ubicará en `app/build/outputs/apk/debug/app-debug.apk`.

---

## Publicación automática de APKs (GitHub Actions)

El repositorio incluye el workflow [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) (**Build & Release APK**), que compila el APK en la nube y publica automáticamente una Release en GitHub con el archivo adjunto `ParadaVLC-<tag>.apk`.

### Cómo lanzar una nueva release

- **Manual (desde el navegador o la app móvil de GitHub)**:
  1. Ve a la pestaña **Actions** → **Build & Release APK**.
  2. Pulsa **Run workflow**, indica opcionalmente un tag (por ejemplo `v1.2.0`) y un título, y confirma.
- **Automática mediante tag Git**:
  ```bash
  git tag v1.2.0
  git push origin v1.2.0
  ```

### Secrets opcionales en GitHub

En **Settings → Secrets and variables → Actions** puedes añadir opcionalmente:

| Secret | Uso |
| :--- | :--- |
| `MAPS_API_KEY` | Activa las teselas nativas de Google Maps en el APK compilado |
| `RELEASE_KEYSTORE_BASE64` | Keystore de firma de producción codificado en Base64 (opcional) |
| `STORE_PASSWORD` | Contraseña del keystore de producción |
| `KEY_PASSWORD` | Contraseña de la clave del keystore de producción |

Si no se configuran los secrets de firma de producción, el workflow firma el APK automáticamente con la clave de depuración incluida para permitir instalarlo y actualizarlo sin configuración adicional.

---

## Estructura del proyecto

```text
.
├── .github/workflows/
│   └── release-apk.yml                # CI/CD: compilación y publicación de APK en Releases
├── app/src/main/java/com/example/
│   ├── MainActivity.kt                # Actividad principal y configuración edge-to-edge
│   ├── ParadaVlcApplication.kt        # Inicialización de dependencias y canales de notificación
│   ├── background/
│   │   ├── AlertReceivers.kt          # Receptores de alarmas, reinicio y acciones de notificación
│   │   ├── AlertScheduler.kt          # Programación de ventanas horarias con AlarmManager
│   │   ├── LiveWindowMonitorService.kt# Servicio en primer plano para refresco en tiempo real
│   │   └── NotificationHelper.kt      # Construcción de notificación fija y RemoteViews
│   ├── data/
│   │   ├── local/                     # Base de datos Room, DAOs, entidades y DataStore
│   │   ├── remote/                    # Clientes EMT, MetroBus, Metrovalencia, Bus Alicante y TRAM
│   │   └── repository/                # Repositorios de paradas, llegadas, rutas y avisos
│   └── ui/
│       ├── ParadaViewModel.kt         # Estado global de mapa, servicios, paradas y avisos
│       ├── ParadaVlcApp.kt            # Navegación principal y layout adaptativo
│       ├── components/                # Componentes reutilizables (mapa, tarjetas, insignias)
│       ├── screens/                   # Pantallas de Mapa, Avisos y Ajustes
│       └── theme/                     # Tema Material 3, tipografía y esquema dinámico
├── .env.example                       # Plantilla de variables de entorno (MAPS_API_KEY)
└── gradle/libs.versions.toml          # Catálogo centralizado de dependencias
```
