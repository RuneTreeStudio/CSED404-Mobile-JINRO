# CSED404 Mobile & Ubiquitous Computing project

This repo holds two independent Android (Kotlin) projects. There is no root
Gradle build, so open each folder separately in Android Studio.

| Folder | What it is |
| --- | --- |
| [`data-logger/`](data-logger) | Active app: logs pedestrian traffic light states with a countdown value, GPS position and compass heading (Jetpack Compose). |
| [`prototype/`](prototype) | Earlier View-based prototype, kept for reference. |

## Build

Run Gradle from inside a project folder:

```
cd data-logger
./gradlew assembleDebug
```

On Windows, use `gradlew.bat` instead of `./gradlew`.

## Map data

Crossings and map tiles are © [OpenStreetMap](https://www.openstreetmap.org/copyright)
contributors, available under the ODbL. To refresh the crossing list, run
`python3 tools/fetch_crossings.py` from `data-logger/`.
