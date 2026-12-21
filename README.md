# CSED404 Mobile & Ubiquitous Computing project

<img src="docs/banner.svg#gh-light-mode-only" alt="Crossy Light" height="64">
<img src="docs/banner-dark.svg#gh-dark-mode-only" alt="Crossy Light" height="64">

An Android app that records when pedestrian lights are red or green. The user can tap what they see,
but the phone also works it out alone: it senses which crossing the user is at, whether they wait, and
when they walk across. From these logs, it estimates when each light turns green. The next step is to plan running
routes that wait as little as possible at the lights.

- [`data-logger/`](data-logger): the app described here (Kotlin, Jetpack Compose, UI in English or French).
- [`cloud/`](cloud): the AWS side, which estimates the cycles from everyone's logs.
- [`prototype/`](prototype): an earlier prototype, kept for reference only.

The main decisions and their reasons are in [Design choices](docs/design-choices.md).

| On the way | Logging by hand | A light's cycle | Recording a run | Running it again | Planning a route |
| --- | --- | --- | --- | --- | --- |
| ![Walking up to a crossroads: the pill announces the crossing ahead and the arrival time](docs/screenshots/approach.png) | ![The keypad with a countdown typed, above the green and red buttons](docs/screenshots/keypad.png) | ![The cycle panel of a light: its logs folded onto one cycle, with the uncertain margins hatched](docs/screenshots/cycle-panel.png) | ![A run being recorded: the path in orange, with distance, time and pace](docs/screenshots/run-recording.png) | ![A habit route run again: the next light and the wait expected there](docs/screenshots/habit-running.png) | ![A planned route with the wait expected at each light, and ? where the cycle is unknown](docs/screenshots/plan-route.png) |
| The next crossing, how far, and when | Countdown, then red or green, from the + over the map | This phone's logs on the cycle estimated from everyone's | Path, distance, time and pace, as a sports tracker | The next light and its expected wait, at the runner's own pace | The wait at each light, "?" where the cycle is unknown |

[Walkthrough](docs/walkthrough.md) follows a simulated walk and run at one crossroads, screen by screen.

## How it works

The project has three parts. Each one only knows what the previous one gives it, so each can be tested and judged alone.

```mermaid
flowchart LR
    A["1. Detect<br/>on the phone"] -->|"a log: which light, when, which colour"| B["2. Estimate<br/>in the cloud"]
    B -->|"a cycle, and how sure it is"| C["3. Plan<br/>on the phone"]
    C -->|"a route, and the expected waits"| D["Runner"]
```

| | [1. Detect](#part-1-detect-a-crossing) | [2. Estimate](#part-2-estimate-the-cycle-of-a-light) | [3. Plan](#part-3-plan-a-running-route) |
| --- | --- | --- | --- |
| **Question** | Which light did I cross, and when? | What will this light show at a given time? | Where should I run to wait the least? |
| **Uses** | GPS, motion sensors, crossing map | Everyone's logs, length of the crossings, signal plans of other cities | Cycles, map of the streets, pace |
| **Gives** | A log: light, direction, time, colour | A cycle, and how sure it is | A route, and the expected waits |
| **Judged on** | Crossings found, error on the departure | Cycles that are right, error on the start of the green | Waiting time saved, extra distance |
| **Status** | Works | Works, not yet compared with a real light | 3.1 and a first part of 3.2 are in the app, not yet tried on a real run |

The app has a single screen: a map of the user and the lights, with a sheet under it for each button of the bottom
bar. *Suivi* starts a session and records the lights. *Parcours* records a run or plans a route, and keeps either as a habit route
to run again, under *Mes parcours*. *Réglages* holds the exchanges with the cloud and the list of the lights logged: touching one, or one
of its states, shows it on the map with its details in the sheet, which can be pulled up to see more.

The user starts and stops a session from *Suivi*. It runs in a foreground service, so it continues
with the screen off while a notification shows that location is in use. Crossings are
detected on the phone and work offline. The logs are sent to the cloud about once a day, without any position, and the
cycles estimated from everyone's logs come back (see [cloud/README.md](cloud/README.md)).

## Part 1: detect a crossing

```mermaid
flowchart LR
    S["GPS, accelerometer, compass, gyroscope"] --> E["Motion and heading"]
    M["Crossing map"] --> C["Which crossing?"]
    E --> C
    C --> U["Live map, next crossing"]
    C --> X["Walked across?"]
    E --> X
    X -->|inferred state| L["History of each light"]
    L --> P["Cycle patterns"] --> F["State and countdown on the light map"]
    T["User taps red or green"] -->|tapped state| L
    C -->|crossing| T
    C -.->|distance sets the sampling rate| S
```

### 1.1 Sample only as much as needed

The distance to the nearest crossing with a light sets the sampling rate, to save battery.

| Situation | GPS | Motion sensors |
| --- | --- | --- |
| Within 30 m of a crossing | every 1 s | on |
| Within 150 m | every 2 s | on |
| Farther | every 10 s | off |
| Still for 2 min (5 min at a crossing) | every 30 s | off |

- A zone is left farther out than it is entered (45 m and 200 m), so GPS noise does not make it flicker.
- While the live map is visible, GPS always runs every second.
- Positions always come from GPS. Android's low-power positioning relies on Wi-Fi and cell towers, which takes
  internet access: without it, the app would lose the user.
- The app measures these distances itself. Android geofences can react minutes late and need a radius of
  about 100 m, too coarse to tell crossings apart.

### 1.2 Understand the user

- **Motion** (waiting, walking, running) comes from the accelerometer first. Steps have a steady rhythm, which
  handling the phone does not. GPS speed settles the rest: alone, it notices a departure 2 to 20 s late. A
  change must last 1 s to count, but is dated to when it began, usually to within half a second.
- **Heading** comes from the best source available: GPS course when moving; the compass when stopped, if
  the screen is on and the phone is fairly flat; otherwise the direction the user arrived from.
- **The direction of the steps**, for when GPS cannot tell, comes from how the phone is turned:
  - *In the hand* (screen on), it points ahead. But a compass can be wrong for minutes: on one real walk it
    showed west all the way around a crossroads. So it is only believed if it turned as much as the gyroscope.
  - *In a pocket* (screen off), it points anywhere, but the angle between the phone and the walk stays the same
    until it is taken out. The app learns this angle on straight stretches, by comparing with GPS. It does the
    same in the hand if the compass cannot be believed, with the gyroscope alone.

### 1.3 Identify the crossing

Crossings come from OpenStreetMap, as segments between two kerbs, plus 669 that it lacked, traced once from
satellite imagery (see [Design choices](docs/design-choices.md#1-detecting-a-crossing)). Those with a light within 30 m are
scored on the distance to their near kerb, given the GPS accuracy, and on how well they line up with the
heading.

- **Clear winner** (at least 75% of the total score): the crossing is selected.
- **Several fit:** the app asks instead of guessing, since a wrong match would corrupt the data. The user
  can also correct a match by tapping the map. Their choice holds until they walk away.
- **Walking towards one:** it is announced up to 300 m ahead, with the arrival time at the current pace.
- **Stopped 8 s where no light is known:** the user can report one, which adds it to the map.

### 1.4 Infer the light from the walk

| Behaviour | Recorded |
| --- | --- |
| Waits 5 s to 3 min 20 s at the kerb, then crosses | **Red → green** when they set off |
| Crosses without waiting, or after a shorter pause | **Green** while crossing |
| Waits longer, then crosses | **Green** while crossing: no red lasts that long, so they were not waiting for it |

There are two ways to tell that the user crossed:

- **Following them on GPS.** The decision is made once they are about 75% across. The path walked identifies
  the crossing far better than the heading while waiting.
- **From their steps, when GPS cannot follow.** Between tall buildings GPS can be 20 m off, on the wrong side
  of the street, and still claim 3 m. There it only tells which crossings are near. The user must have waited
  facing one of them, then walked straight in its direction for long enough to cross it. Someone looking at
  shops also stops and starts, but mostly for a few seconds and without going straight, so the shorter the
  wait, the better the rest has to fit. In a pocket this may only be settled up to 2 min later, once the angle
  of the phone is known, but the departure is still dated to the second.

The app judges GPS by whether it keeps up with the steps. If it does, it has the last word. If it only notices
a crossing late, the departure still comes from the steps. If two crossings fit, nothing is recorded.

- Crossing without waiting gives less evidence, so its checks are stricter: a straight path of at least 10 m
  along the crossing, at walking or running speed, without a long stop. This excludes bikes and people on
  the opposite pavement.

These are estimates: people react late and sometimes cross on red. Green → red is never inferred, because
nothing in the walk shows it.

### 1.5 Build one history per light

- **One crossing is one light**, with a permanent number. Both directions share it, as their signals
  normally change together.
- **Tapped and inferred states are stored separately** and labelled, so estimates never pass for
  observations. Taps win: green tapped during the wait cancels the inferred red → green change, and red
  tapped while crossing marks the inferred green as contradicted.
- **The crossing being walked stays selected** until the far kerb, even across a wide road where its near kerb is
  soon too far to be matched.
- **Nothing is inferred in a vehicle.** A bus stopping at a red light then setting off looks like someone who
  waited, so a wait is ignored when GPS saw more than 7 m/s from a minute before it to 20 s after, or more than 2.5 m/s without
  steps as it ended. Above 7 m/s the app shows "En véhicule".
- **A tap describes the moment it was made.** Its time is the first countdown digit typed, or the button press
  if there is none.
- **Each tap shows its crossing** with a blue halo that blinks for 10 s. "Changer" lets the user tap another
  crossing within 60 m. Without a crossing, the user can tap one or draw one from their position and heading,
  then drag its ends from kerb to kerb.
- **A crossing the user picks on the map** takes the next taps as long as they stay within about 10 m. Tapping it
  again opens its light.
- **Taps without an identified crossing** are kept apart until the user picks their light.
- **Probable lights:** of the 726 crossings with a light, 569 are only assumed to have one because a traffic
  signal is within 35 m. Walking across does not prove it. Matching gives them less weight than sure lights,
  and the user can mark one "Pas de feu à ce passage".

## Part 2: estimate the cycle of a light

It answers one question: what will this light show at a given time, and how sure is it? The cloud finds the cycle
(2.1), and the phone turns it into a state and a countdown (2.2). Part 3 asks the same question, for the moment the runner will
arrive.

### 2.1 Find the cycle

**A first estimate needs few logs.** Two or three crossings after a wait can be enough for the length of the cycle and
when the green starts, above all if lights nearby were logged too. How long the green lasts first comes from the width
of the road, that is the length of the crossing. More logs then confirm or correct it. On 16 December 2026, with the
logs of two phones, 6 lights out of 12 had a cycle sure enough to show: four with 4 to 6 logs, and two neighbours with
2 logs each. The six others had a single log.

- **Every common cycle is scored** by how well it explains the waits, crossings, taps and countdowns.
- **Lights within 60 m** are taken as one intersection with one cycle.
- **Intersections within 600 m pool their evidence**, as neighbours often share a cycle. Two lights downtown, each
  seen twice, both pointed to 180 s without being sure: together, they settle it. Those whose own logs say
  otherwise keep their own cycle.
- **A green ends before the next light's starts.** At a crossroads, greens take turns, and nobody notices when one
  ends. The start of the next one shows how long it can last.
- **A light is assumed to run one pattern at all hours, every day**, until logs show otherwise. Visits that
  contradict it start a second pattern and leave the first untouched. From then on, the one seen at the
  closest hours and days applies; for the same hours, the newer one.
- **All times come from GPS**, not from the phone's clock. Nothing corrects that clock without a network: it was
  2.7 s fast after two walks.

Pohang publishes no signal timings, so two rules come from elsewhere. How common each cycle is comes from the
[signal plans of Incheon](https://www.data.go.kr/data/15095520/fileData.do), where 98% of evening cycles are
multiples of 10 s; so does how often a light keeps its cycle between periods of the day, or shares it with the next
light. Until someone taps red as a green ends or enters its countdown, its length is only an estimate: 12 s plus
0.6 s per metre, the line that best fits 7,737 crossings of
[14 other Korean cities](https://www.data.go.kr/data/15028201/standard.do).

Several of these ideas come from [SignalGuru](https://dspace.mit.edu/handle/1721.1/72478) (Koukoumidis et al., MobiSys
2011), where phones behind windscreens film traffic lights: one common clock, the start of one phase giving the end of
the other, pooled observations. It foresaw the changes of fixed-time lights to 0.66 s on average. Here, from how people
walk, departures were foreseen to about 1 s once the cycle was known, on seven of them so far.
[Cycle estimation](docs/cycle-estimation.md) says where each number comes from, how it was tested and what was left out.

### 2.2 Show it on the map

The map shows what each light should be showing now, the seconds left and how reliable that is, for the lights
logged by anyone. These are estimates, so while a light is open the map reminds the user to look at the light. Touching a light opens its cycle.
The lights nobody logged yet are small grey dots, seen when zoomed in, and hollow if the light is only probable.

- **Below 90% confidence in the cycle, the light shows "?"** with the likeliest values, not a countdown.
- **Tapping a light draws its cycle**: the logs of this phone folded onto one cycle, a row per visit, where the light
  is now, and hatching where a change is uncertain, such as the end of a green nobody saw. Tapping a log explains
  it. Other people's logs are not shown: the cloud does not send them.
- **Reliability** multiplies how sure the cycle is, how likely the pattern is to apply now, and how likely
  greens are to start at the same seconds as on the day they were logged. The last two are assumed (97%)
  while nothing contradicts them.

The cloud estimates the cycles from everyone's logs, and the phone downloads them. It estimates none
itself: a light just logged appears once its logs were sent, used and the cycles downloaded again. The phone turns the
patterns into countdowns, which keeps them smooth, and keeps the last download for when it is offline. A crossing that someone else added by hand is not shown: its position never leaves their phone.

## Part 3: plan a running route

**3.1 is built, and the start of 3.2.** In the *Parcours* tab, **Planifier un parcours** lets the user tap the map to place the arrival and any points to go
through, come back to the start, and set a pace. The route then shows the wait expected at each light, or "?" if its cycle is not known.
**Partir** plans again from there and then. During the run, the app shows the next light with the wait expected, updated at each
position, and finds another route if the runner leaves the first one. After a minute or so of running, it measures their
real pace, leaving out the stops, and uses it instead of the chosen one. More than 10% off, it plans again with it. It also counts about 2 s to set off after each
stop, then the runner's own delay, measured at the greens it foresaw. At **Partir**, it counts down to the best
moment to leave in the next minute, and plans again if the runner leaves more than 5 s early or late. It was tested in simulation and in an emulator, not yet on a real run. The choices and the results are in [Design choices](docs/design-choices.md#3-planning-a-running-route).

**Habit routes.** The *Parcours* tab first records a run, as a sports tracker does: the path is drawn on the map with the
distance, time and average pace, GPS stays at one position a second even with the screen off, and the run can be
paused. Once finished, it can be kept under a name as a habit route, as can a planned route with **Garder**. They are
listed under **Mes parcours**, beside **Planifier**, rather than over the map. **Courir ce parcours** follows one again as it was
run or planned, with the lights it went across and the wait expected at each, the same countdown to the best moment to leave, and
the runner's real pace. It is never planned again: off it, the runner is told so. These runs are location traces, so they
stay on the phone.

It estimates nothing itself. For every light of a route, it asks part 2 what the light will show when the runner gets
there: the departure time, plus the distance divided by the pace.

| Step | When | What it does |
| --- | --- | --- |
| **3.1 Plan** | Before the run | Finds the route that waits the least, for a pace and a departure time, without a long detour. It prefers paths and quiet streets to main roads |
| **3.2 Adapt** | During the run | Compares the runner with the plan. If they would reach a red light, it suggests slowing down a little, or another way if that clearly saves time |
| **3.3 Guide** | During the run | Tells the runner with a short sound or vibration, only when there is something to do |

A light without a settled cycle counts as an average wait, so known lights are preferred. The app never says that it is
safe to cross: the runner always looks at the light.

**How 3.1 works.** The streets come from OpenStreetMap. A runner follows one side of a street, so changing side, or going
straight over a road, means crossing it: at its light, or not at all on a large road without any crossing there. The
route is found with Dijkstra's algorithm, sped up by the distance left (A*). The cost of a street is the time to run it,
times a weight for its kind. The cost of a light is the wait at the moment the runner gets there.
[Route planning](docs/route-planning.md) has the formulas, the classes, the comparison with the papers and the full results.

## Limits

- Assuming that a light never changes pattern is optimistic: most of Incheon's do during the day. A high
  reliability at hours without any log rests on that assumption. Public holidays count as ordinary days.
- No forecast has been compared with a real light yet, only with when people set off. Lights that only turn green on
  request do not follow a fixed pattern.
- Where GPS is poor, crossings are often left out after a wait of less than 20 s, or when there are others
  within about 40 m, as around a crossroads. Those made without waiting are rarely found. In the hand, the
  phone also needs a gyroscope, and to be held as one reads it.
- The crossing map only covers Pohang. Elsewhere, the user has to add crossings.
- Thresholds are starting values, to be tuned on real walks. Debug builds record each session's raw samples
  for this.
- The app is in development: a database change erases the stored data.

## Code

All paths are in `data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/`.

| Part | What | Where |
| --- | --- | --- |
| 1 | Sampling, session and notification | `sensing/SensingService.kt`, `PollingPolicy.kt` |
| 1 | Motion, heading, matching, prediction | `sensing/Gait.kt`, `MotionClassifier.kt`, `HeadingSelector.kt`, `CrossingMatcher.kt`, `ModeController.kt` |
| 1 | Inference from the walk | `sensing/CrossingDetector.kt` (GPS), `SetOffDetector.kt` and `WalkCompass.kt` (steps) |
| 1 | All thresholds | `sensing/SensingConfig.kt` |
| 1 | Grouping states by light | `ui/LightLog.kt` |
| 2 | The estimation of the cycles (Python, run by the cloud) | `cloud/src/estimator/`, explained in [docs/cycle-estimation.md](docs/cycle-estimation.md) |
| 2 | An older version of it for a copy of the database, with predictions (Python) | `data-logger/tools/estimate_cycles.py` |
| 2 | Countdown from a cycle | `cycle/Forecast.kt` |
| 2 | Cycles downloaded from the cloud, and the lights of the map | `data/cloud/CycleDownload.kt`, `ui/MapLights.kt` |
| 3 | Streets and crossings as a pedestrian sees them | `routing/StreetGraph.kt` |
| 3 | Finding the route, its weights, and the waits from the cycles | `routing/RoutePlanner.kt`, `RoutingConfig.kt`, `LightWaits.kt` |
| 3 | A whole run through chosen points | `routing/RunPlanner.kt` |
| 3 | Where the runner is on the route, and whether they left it | `routing/RouteFollower.kt` |
| 3 | Choosing the route in *Parcours*, and drawing it | `ui/RouteViewModel.kt`, `RoutePanel.kt`, `RouteOverlays.kt`, `RouteText.kt` |
| 3 | Recording a run, and the lights it went across | `routing/TrackRecorder.kt`, `TrackLights.kt`, `sensing/SensingSession.kt` |
| 3 | The *Parcours* tab, and the runs kept as habit routes | `ui/RunsPanel.kt`, `RunsViewModel.kt`, `RunText.kt`, `data/db/RunRoute.kt` |
| 3 | Turning the map to where the user is facing | `ui/MapHeading.kt`, `SensingMap.kt` |
| 3 | Simulated runs with made-up lights (a test, not in the app) | `routing/RouteSimulation.kt`, under `app/src/test/` |
| All | Distances and directions | `geo/Geo.kt` |
| All | Storage (Room) | `data/db/` |
| All | The time, from GPS | `data/location/GpsClock.kt` |

The sensing, cycle and routing logic does not depend on Android, so unit tests can replay simulated walks through it.

## Build

```
cd data-logger
./gradlew installDebug        # gradlew.bat on Windows
./gradlew testDebugUnitTest
python3 -m unittest discover tools
python3 tools/estimate_cycles.py copy-of-database.sqlite    # --help for the options
```

## Map data

Crossings and map tiles are © [OpenStreetMap](https://www.openstreetmap.org/copyright)
contributors, available under the ODbL. To refresh the crossing list, run
`python3 tools/fetch_crossings.py` from `data-logger/`, then `python3 tools/fetch_streets.py` for the streets.
The crossings OpenStreetMap lacked were traced from Esri World Imagery (Esri, Maxar, Earthstar Geographics and the GIS
User Community) by `tools/trace_crossings.py`, once, into `tools/imagery_crossings.tsv`, which `fetch_crossings.py`
merges.
