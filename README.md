# Sofia Transit / София Транспорт (Android)

Интерфейсът е на английски; имената на спирки, посоки и линии идват от официалните английски преводи в GTFS (търсенето работи и на кирилица). Неофициално Android приложение за градския транспорт в София. Работи с отворените GTFS данни на
Центъра за градска мобилност: https://www.sofiatraffic.bg/bg/info-center/gtfs-danni

## Какво може

- **Спирки**: търсене по име или код (кирилица и латиница), близки спирки по GPS, любими.
- **Виртуално табло**: следващите тръгвания за 3 часа напред, по линии или хронологично.
  Комбинира разписанието с прогнозите в реално време; показва закъснения и отменени курсове.
  Обновява се на всеки 30 секунди, докато е на екрана.
- **Линии**: всички автобуси, трамваи, тролейбуси и метро; маршрут по посоки със спирките и
  превозните средства, които в момента са на спирка или наближават.
- **Карта**: превозни средства на живо (OpenStreetMap + Leaflet, без API ключ), спирки при приближаване,
  маршрут на избрана линия, „моето местоположение“.
- **Известия**: активните промени в движението, с филтър по линия.

## Източници на данни

| Фийд | URL | Формат |
|---|---|---|
| Статично разписание | `https://gtfs.sofiatraffic.bg/api/v1/static` | GTFS ZIP (~20 MB) |
| Прогнози | `https://gtfs.sofiatraffic.bg/api/v1/trip-updates` | GTFS-RT protobuf |
| Позиции | `https://gtfs.sofiatraffic.bg/api/v1/vehicle-positions` | GTFS-RT protobuf |
| Известия | `https://gtfs.sofiatraffic.bg/api/v1/alerts` | GTFS-RT protobuf |

Лиценз на данните: CC BY 4.0 (авторството е посочено в приложението).

## Как работи

- При първо пускане приложението изтегля статичния GTFS (~20 MB) и го импортира в компактна SQLite база
  (~700 хил. реда разписание, календар за 45 дни напред). Опреснява го автоматично на всеки 5 дни.
  Новата база се строи в отделен файл и заменя старата едва при успех.
- Спирките се групират по `stop_code`, защото една физическа спирка има отделни `stop_id` за всеки вид
  транспорт (напр. `A1006` и `TB1006`). Метростанциите се групират по `parent_station`.
- Нощните курсове след 24:00 (до 28:54) се обработват чрез проверка на предишния ден на обслужване.
- GTFS-RT се декодира с малък собствен protobuf четец (`data/ProtoReader.kt`), без генериран код.
- Без външни зависимости извън AndroidX/Compose.

## Компилиране

Изисквания: Android Studio (AGP 9.2.1, Gradle 9.4.1, Kotlin 2.3.21), JDK 17+, Android SDK 36.

```bash
./gradlew testDebugUnitTest   # unit тестове
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease     # минифициран APK, подписан с локалния debug ключ
```

За публикуване в Google Play сменете `signingConfig` в `app/build.gradle.kts` със собствен ключ.

## Структура

```
data/  Csv, ProtoReader, GtfsRealtime (парсер), GtfsImporter, GtfsDatabase, Departures (merge), Repository
ui/    AppRoot (навигация), StopsScreen, StopScreen (табло), LinesScreen, LineScreen, MapScreen, AlertsScreen
assets/map/  index.html + Leaflet 1.9.4 (BSD-2)
```
