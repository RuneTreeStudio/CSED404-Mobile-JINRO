# Wiring the upload into the app

The four files in `data/cloud/` are new and touch nothing that exists. Written against `develop`
(entities `TrafficLightPoint` and `InferredGreen` unchanged). **They have not been compiled or run**:
there was no Android toolchain where they were written. Expect to fix an error or two.

They are in
`data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/data/cloud/`.

## 1. `app/build.gradle.kts`

The URL and key come from `local.properties` (already git-ignored by the repo), never from source.
Put the import on the first line of the file:

```kotlin
import java.util.Properties
```

then, above `android { ... }`:

```kotlin
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
```

and inside `android { ... }`:

```kotlin
    defaultConfig {
        // ...existing...
        buildConfigField("String", "CLOUD_URL", "\"${localProps.getProperty("CLOUD_URL", "")}\"")
        buildConfigField("String", "CLOUD_API_KEY", "\"${localProps.getProperty("CLOUD_API_KEY", "")}\"")
    }
    buildFeatures {
        compose = true       // existing
        buildConfig = true   // new
    }
```

`data-logger/local.properties` (next to the one Android Studio wrote, same file):

```
CLOUD_URL=https://xxxxxxxx.lambda-url.ap-northeast-2.on.aws
CLOUD_API_KEY=the ApiKey given to sam deploy
```

Left empty, `CloudSync.create(...)` returns `null` and the app behaves exactly as before.
The key ends up in the APK: it keeps strangers from filling the table, it is not a secret against
someone who unpacks the app. That is acceptable because the table holds no coordinates.

No new dependency: OkHttp, DataStore and `org.json` are already available, and the manifest already
has INTERNET.

## 2. One hook: `TrafficLightViewModel`

Every write (a tap, a reassignment, a crossing saved by the sensing service) ends in the same Room
tables, and the sync is idempotent. So one collector on those tables is enough: no call to add in
`submitPoint`, `assignPoint` or `SensingService.saveCrossed`, and little to merge with the
prediction branch.

```kotlin
// imports: kotlinx.coroutines.FlowPreview, kotlinx.coroutines.flow.combine, kotlinx.coroutines.flow.debounce,
//          com.mobilecomputing.manual_data_logger.data.cloud.CloudSync

// with the other private vals
private val cloud = CloudSync.create(application, database)

// in init { ... }
cloud?.let { sync ->
    viewModelScope.launch {
        @OptIn(FlowPreview::class)
        combine(dao.getAllPointsFlow(), dao.getAllInferredGreensFlow()) { _, _ -> }
            .debounce(15_000) // a burst of taps is sent once
            .collect { sync.syncNow() }
    }
}
```

It fires once at start (after the debounce) and after every change. Limit: it runs while the
ViewModel lives, so what a background session saves is sent the next time the app opens.

What is sent: taps and inferred crossings that have a crossing id (never coordinates, heading or
accuracy of the user's position). A failure is not retried by itself: the next change or launch
sends everything still missing.

## 3. Optional: let the user see their device id

`CloudStore.deviceId()` is the handle for asking that this phone's events be erased
(`cloud/tools/delete_device.py`). Showing it in a settings or debug screen is enough.

## Known limits

- A point deleted or reassigned **after** upload is not removed or corrected in the cloud.
- `local:<UUID>` crossings you add exist in the cloud only as ids: their geometry is not uploaded.
- A schema change wipes the local database (`fallbackToDestructiveMigration`) but not the cloud,
  and event ids come from timestamps, so nothing is sent twice.
- Needs the phone clock to be right within 30 s; otherwise `Result.ClockSkew` and nothing is sent.
