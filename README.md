# CSED404 Mobile & Ubiquitous Computing project

An Android app that records when pedestrian lights are red or green. The user can tap what they see,
but the phone also works it out alone: it senses which crossing the user is at, whether they wait, and
when they walk across.

- [`data-logger/`](data-logger): the app described here (Kotlin, Jetpack Compose, French UI).
- [`prototype/`](prototype): an earlier prototype, kept for reference only.

| On the way | At the crossing | Manual entry | Light history | Light map |
| --- | --- | --- | --- | --- |
| ![Tracking screen announcing the next crossing](docs/screenshots/tracking-approach.png) | ![Tracking screen showing the identified light](docs/screenshots/tracking-at-crossing.png) | ![Keypad with a countdown value](docs/screenshots/keypad.png) | ![States of each light](docs/screenshots/lights-list.png) | ![Map with one marker per light](docs/screenshots/lights-map.png) |
| Next crossing and arrival time | Crossing identified, ready to log | Countdown, then red or green | Tapped (*Saisi*) and inferred (*Déduit*) states | One marker per light |

## How it works

```mermaid
flowchart LR
    S["GPS, accelerometer, compass"] --> E["Motion and heading"]
    M["Crossing map"] --> C["Which crossing?"]
    E --> C
    C --> U["Live map, next crossing"]
    C --> X["Walked across?"]
    E --> X
    X -->|inferred state| L["History of each light"]
    T["User taps red or green"] -->|tapped state| L
    C -->|crossing| T
    C -.->|distance sets the sampling rate| S
```

The user starts and stops a session in the *Suivi* tab. It runs in a foreground service, so it continues
with the screen off while a notification shows that location is in use. Everything is computed and
stored on the phone; only map tiles need the internet.

### 1. Sample only as much as needed

The distance to the nearest crossing with a light sets the sampling rate, to save battery.

| Situation | GPS | Accelerometer and compass |
| --- | --- | --- |
| Within 30 m of a crossing | every 1 s | on |
| Within 150 m | every 2 s | off |
| Farther | every 10 s | off |
| Still for 2 min (5 min at a crossing) | every 30 s, low power | off |

- A zone is left farther out than it is entered (45 m and 200 m), so GPS noise does not make it flicker.
- While the live map is visible, GPS always runs every second.
- The app measures these distances itself. Android geofences can react minutes late and need a radius of
  about 100 m, too coarse to tell crossings apart.

### 2. Understand the user

- **Motion** (waiting, walking, running) combines GPS speed and accelerometer shaking. GPS alone lags, and
  the accelerometer alone mistakes handling the phone for walking. A change must last 1 s to count.
- **Heading** comes from the best source available: GPS course when moving; the compass when stopped, if
  the screen is on and the phone is fairly flat; otherwise the direction the user arrived from. The compass
  of a phone in a pocket says nothing about where its owner is facing.

### 3. Identify the crossing

Crossings come from OpenStreetMap, as segments between two kerbs. Those with a light within 30 m are
scored on the distance to their near kerb, given the GPS accuracy, and on how well they line up with the
heading.

- **Clear winner** (at least 75% of the total score): the crossing is selected.
- **Several fit:** the app asks instead of guessing, since a wrong match would corrupt the data. The user
  can also correct a match by tapping the map. Their choice holds until they walk away.
- **Walking towards one:** it is announced up to 300 m ahead, with the arrival time at the current pace.
- **Stopped 8 s where no light is known:** the user can report one, which adds it to the map.

### 4. Infer the light from the walk

| Behaviour | Recorded |
| --- | --- |
| Waits 5 s to 2 min at the kerb, then crosses | **Red → green** when they set off |
| Crosses without waiting, or after a shorter pause | **Green** while crossing |
| Waits over 2 min, then crosses | **Green** while crossing: no red lasts that long, so they were not waiting for it |

- The decision is made once the user is about 80% across. The path walked identifies the crossing far better
  than the heading while waiting. If two crossings still fit, nothing is recorded.
- Crossing without waiting gives less evidence, so its checks are stricter: a straight path of at least 10 m
  along the crossing, at walking or running speed, without a long stop. This excludes bikes and people on
  the opposite pavement.

These are estimates: people react late and sometimes cross on red. Green → red is never inferred, because
nothing in the walk shows it.

### 5. Build one history per light

- **One crossing is one light**, with a permanent number. Both directions share it, as their signals
  normally change together.
- **Tapped and inferred states are stored separately** and labelled, so estimates never pass for
  observations. Taps win: green tapped during the wait cancels the inferred red → green change, and red
  tapped while crossing marks the inferred green as contradicted.
- **A tap describes the moment it was made.** Its time is the first countdown digit typed, or the button press
  if there is none.
- **Taps without an identified crossing**, such as those made outside a session, are kept apart until the user
  picks their light.
- **Probable lights:** of the 505 crossings with a light, 349 are only assumed to have one because a traffic
  signal is within 35 m. Walking across does not prove it, so the app asks the user to confirm or reject it.

## Limits

- The crossing map only covers Pohang. Elsewhere, the user has to add crossings.
- Thresholds are starting values, to be tuned on real walks. Debug builds record each session's raw samples
  for this.
- The app is in development: a database change erases the stored data.

## Code

All paths are in `data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/`.

| Part | Where |
| --- | --- |
| Sampling, session and notification | `sensing/SensingService.kt`, `PollingPolicy.kt` |
| Motion, heading, matching, prediction | `sensing/MotionClassifier.kt`, `HeadingSelector.kt`, `CrossingMatcher.kt`, `ModeController.kt` |
| Inference from the walk | `sensing/CrossingDetector.kt` |
| All thresholds | `sensing/SensingConfig.kt` |
| Grouping states by light | `ui/LightLog.kt` |
| Storage (Room) | `data/db/` |

The sensing logic does not depend on Android, so unit tests can replay simulated walks through it.

## Build

```
cd data-logger
./gradlew installDebug        # gradlew.bat on Windows
./gradlew testDebugUnitTest
```

## Map data

Crossings and map tiles are © [OpenStreetMap](https://www.openstreetmap.org/copyright)
contributors, available under the ODbL. To refresh the crossing list, run
`python3 tools/fetch_crossings.py` from `data-logger/`.
