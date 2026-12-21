# Route planning: how it works and why

This page explains part 3 of the project in detail: the model, the formulas, the classes, what was taken from the papers and
what was not. The [README](../README.md#part-3-plan-a-running-route) gives the short version, and
[Design choices](design-choices.md#3-planning-a-running-route) the main decisions.

**What exists today:** step 3.1, which finds a route before the run, through points chosen on the map. It is in the *Parcours* tab of the
app, which also records runs and follows them again as habit routes ([below](#habit-routes)). Its gains were measured in simulation only, not on real runs. Step 3.2 (adapt) is started: the app follows
the runner along the route, measures their real pace and how long they take to set off at a green, counts down to the best moment to leave, and plans again if they leave it or go more than 10% faster or slower. Step 3.3 (guide) is not built.

1. [In short](#1-in-short)
2. [What counts in a route, and what does not](#2-what-counts-in-a-route-and-what-does-not)
3. [The map: streets, sides and crossings](#3-the-map-streets-sides-and-crossings)
4. [The formulas](#4-the-formulas)
5. [The search](#5-the-search)
6. [The classes](#6-the-classes)
7. [Compared with the papers](#7-compared-with-the-papers)
8. [The simulation](#8-the-simulation)
9. [Limits, and what comes next](#9-limits-and-what-comes-next)

## 1. In short

The planner receives a start, a destination, a departure time, a pace, and the cycles of the lights. It looks for the route with
the lowest cost, in seconds:

> **cost = time to run each street × how unpleasant the street is + 2 × time to wait at the lights**

```mermaid
flowchart LR
    O["OpenStreetMap"] -->|"fetch_streets.py, once"| G["Streets and crossings"]
    P["Part 2: cycles of the lights"] --> W["Wait at a light, at a given time"]
    U["Start, destination,<br/>departure time, pace"] --> S["Search for the cheapest route"]
    G --> S
    S <-->|"if I get there at 19:04:10?"| W
    S --> D{"At most 15% longer<br/>than the shortest?"}
    D -->|no: distance counts more| S
    D -->|yes| R["Route, and the expected waits"]
```

The wait is not an average: it is the one foreseen **at the moment the runner gets to that light**. The route may be at
most 15% longer than the shortest one.

## 2. What counts in a route, and what does not

| | In the cost? | How |
| --- | --- | --- |
| Distance and pace | Yes | Time to run each street |
| Waiting at lights | Yes | From the cycle of each light, at the time of arrival |
| Lights with an unknown cycle | Yes | An average wait of 55 s |
| Noise and traffic | **Partly** | Only through the type of street. Neither is measured |
| Large roads without a crossing | Yes | They cannot be crossed there |
| Steps | Yes | Weight of 2 |
| Greenery, parks, riverside | **No** | A path in a park and a pavement along a large road, if drawn as a path, weigh the same |
| Beauty, smells, sounds, social places | **No** | |
| Surface, slope, street lighting | **No** | Not filled in well enough in OpenStreetMap, or not in it (slope) |
| Safety, crime | **No** | |
| Opinions of other runners | **No** | See [Considered, not done](design-choices.md#considered-not-done) |

So the streets are ranked by type, and that is all. This is the weight $w_k$ of the formulas below:

| Kind in the code | Streets in OpenStreetMap | Weight $w_k$ | In Pohang |
| --- | --- | --- | --- |
| `PATH` | footway, path, cycleway, pedestrian, track | 1.0 | 703 km |
| `QUIET` | residential, living street, unclassified, service | 1.1 | 1,196 km |
| `MEDIUM` | tertiary | 1.2 | 193 km |
| `MAIN` | secondary, primary, trunk | 1.4 | 354 km |
| `STEPS` | steps | 2.0 | 2 km |

**The order follows the papers, the values are ours.** Both papers of [section 7](#7-compared-with-the-papers) prefer streets with
less traffic, and judge it from the same tags. But 1.1, 1.2, 1.4 and 2.0 are starting values: no runner was
asked. A weight of 1.4 means that 100 m along a main road cost as much as 140 m on a path.

Motorways, roads reserved for cars, private ways, driveways and the aisles of car parks are left out.

## 3. The map: streets, sides and crossings

`tools/fetch_streets.py` turns OpenStreetMap into 20,002 junctions and 28,751 streets between them.

**A place is a corner, not a junction.** OpenStreetMap mostly draws the middle of the streets. Following it, a runner could go
straight over a large road without meeting its light. So the planner follows **one side** of each street. Around a junction
of four streets, there are four corners, called a to d here:

![On the left, a route along the middle of the streets goes straight through a junction without meeting a light. On the right, a route along one side goes from corner c to corner b by crossing the south street, while a right turn at c needs no crossing.](figures/corners.svg)

- **Along a street**, one goes from a corner to the matching corner of the next junction, on the same side.
- **From c to b**, one crosses the street going south. From a to b, the one going east.
- **Turning right on the same pavement** needs no crossing. Going straight on from west to east means crossing either the north
  or the south street, depending on the side.

This gives 57,502 corners: as many around a junction as there are streets.

**Which light is it?** For each end of a street, the script looks for a crossing drawn over it, within 45 m of the junction. It
uses the same list as the rest of the app (`pohang_crossings.tsv`), so the ids of the lights match those of the cycles. That
list includes the crossings OpenStreetMap lacks, traced from satellite imagery
([Design choices](design-choices.md#1-detecting-a-crossing)): without them, half of the junctions with traffic lights had no
crossing, and their main road could not be crossed at all.

When the crossing is set back and drawn as a path of its own, it meets the street at another junction. The street is then crossed
there only, with its light, and no longer in the middle of the main junction: the route makes the detour to the crossing, as a
pedestrian does. A quiet street without a light can still be crossed at the corner.

| What is found near the junction | How the street is crossed (`CrossingRule`) |
| --- | --- |
| A crossing with a light | `AtLight`: the runner waits as long as the cycle says |
| A crossing without a light | `Free`: no cost |
| Nothing, on a `MAIN` street | `Impossible` |
| Nothing, on another street | `Free`: no cost |

689 of the 726 lights of Pohang are used this way. The two halves of a wide road have the same light, so it is only waited for
once if met again within 60 m.

**Where the route is drawn.** The search runs on the middle of the streets, but a route drawn there seems to run on the road.
So each street also gets an **offset**: how far from its line one walks, on either side. The map draws the route that far
to the side the runner takes, and over each street crossed from one kerb to the other. Only the drawing changes: the
length, the times, the places of the lights and the following of the runner stay on the middle of the streets
(`Route.line`), and the map places the runner on the drawn line (`Route.drawn`). In Pohang, OpenStreetMap draws few
sidewalks and almost never says how wide a road is, so `fetch_streets.py` takes the offset from, in this order:

| Source | Offset | Streets |
| --- | --- | --- |
| A sidewalk drawn beside the road, within 25 m and 15° | Its distance to the line of the road | 332 roads |
| A crossing drawn over it | Its distance to the nearer kerb, + 2 m of pavement | 1,294 roads |
| Its lanes | 3 m each, half of them, + 2 m | 302 roads |
| None of these | What the crossings measured on its kind: 8.1 m for a main road, 5.8 m for one line of a road drawn twice, 6.3 m and 5.3 m for a medium one; + 2 m. 3 m for a small street, 2.5 m one way | the rest |
| A path or steps | 0: one walks on its line | |

The 2 m of pavement are measured too: where OpenStreetMap draws both a sidewalk and a crossing over the same road, the
sidewalk is 2.2 m beyond the kerb on main roads and 1.8 m on medium ones (median). Small streets keep a typical width,
as crossings are only drawn over the wider ones. Where the two pavements of two streets meet, the route turns at the
corner of the kerbs.

**A road drawn twice.** Most main roads of Pohang are drawn as two one-way lines, one for each direction, 7 to 17 m
apart. Each line has two sides for the planner, and the side facing the other line is the middle of the road: until 21
December, a route could follow it there. `fetch_streets.py` now finds these lines: a one-way street with another one-way
street of the same class beside it (main and medium roads together, small streets together), within 20° of parallel, 2 to
30 m away, along at least half of its length. A one-way service road beside a main road is not its other line: the
pavement is between them. That gives 2,295 streets. On the side of the other line there is no pavement: the planner does
not walk along it, and a runner beside the road is placed on its pavement, never in its middle. The road is still crossed
at its light, from one line to the other, and drawn through the middle of the road.

## 4. The formulas

| Symbol | Meaning | Value |
| --- | --- | --- |
| $v$ | Pace of the runner | 3 m/s in the simulation |
| $\ell_s$ | Length of street $s$ | from the map |
| $w_{k(s)}$ | Weight of its kind | 1.0 to 2.0 |
| $\alpha$ | How much worse waiting is than running (`WAIT_WEIGHT`) | 2 |
| $C, G, g$ | Of a light: length of the cycle, length of the green, start of a green | from part 2 |
| $m$ | Green that has to be left to start crossing (`MIN_GREEN_LEFT_S`) | 5 s |
| $\lambda$ | Extra price of distance, to shorten the route | 0 to 8 |
| $D$ | Longest detour (`MAX_DETOUR`) | 1.15 |
| $\kappa$ | Cost of crossing a street, light or not (`CROSSING_COST_S`) | 1 s |

### 4.1 The wait at a light

Someone who arrives at time $t$ is at this point of the cycle:

```math
\varphi(t) = (t - g) \bmod C
```

The green lasts while $\varphi < G$. They cross at once if enough of it is left, and otherwise wait for the next one:

```math
W(t) =
\begin{cases}
0 & \text{if } \varphi(t) \le G - m \\
C - \varphi(t) & \text{otherwise}
\end{cases}
```

**Example.** A cycle of 150 s with 20 s of green. Arriving 10 s after the green starts: no wait. Arriving 17 s after: only 3 s are
left, so 133 s of wait. Arriving 100 s after: 50 s.

![The wait falls from 135 s to 0 as the arrival gets closer to the next green, and is 0 during the first 15 s of the green.](figures/wait.svg)

**When the cycle is not known**, or is less than 90% sure, the planner takes the average wait of someone arriving at any moment:

```math
\overline{W} = \frac{(C - G)^2}{2C}
```

With 20 s of green, this is 42 s for a cycle of 120 s, 56 s for 150 s and 71 s for 180 s. `UNKNOWN_WAIT_S` is 55 s. (This
formula leaves out the 5 s of $m$, which would add about 4 s.)

### 4.2 The time of arrival

Each wait shifts everything that follows, so the time is carried along the route. From $t_0$, the departure:

```math
t_{i+1} = t_i +
\begin{cases}
\ell_s / v & \text{along a street } s \\
W_l(t_i) & \text{at a light } l
\end{cases}
```

This is why the same route can be good at 19:00:00 and bad at 19:00:40.

### 4.3 The cost of a route

```math
\text{cost}_\lambda = \sum_{\text{streets } s} \frac{\ell_s}{v}\,\bigl(w_{k(s)} + \lambda\bigr) \;+\; \alpha \sum_{\text{lights } l} W_l(t_l) \;+\; \kappa \times \text{crossings}
```

Everything is in seconds, so a detour and a wait can be compared directly. With $\alpha = 2$, avoiding a wait of 20 s is worth up
to 40 s of running, that is 120 m of path at 3 m/s.

$\kappa$ only breaks ties: it is not counted in the time of arrival. Without it, crossing a street without a light, or at a
light found green, cost nothing, and a route could cross for nothing, which the map now shows. Worse, at a junction where a
road changes kind, two lights lead between the same two corners: planning again after each light crossed back and forth
there, at no cost and with no time passing, forever.

### 4.4 The longest detour

The route must satisfy:

```math
\text{length} \le D \times \text{length of the shortest route}
```

The planner first tries $\lambda = 0$. If the route is too long, it tries $\lambda = 0.5, 1, 2, 4$ then $8$, and keeps the first
one that fits. The larger $\lambda$, the more distance counts next to pleasantness and waits. If none fits, it takes the shortest.

The shortest route itself is found with $\lambda = 50$ and $\alpha = 1$. Distance then decides almost alone: a light with
an unknown cycle weighs as much as 3 m. This is only enough to avoid crossing at a light for nothing.

## 5. The search

The route is found with **A\***, that is Dijkstra's algorithm helped by how far the destination still is. Corners are explored by
increasing value of:

```math
f(n) = \underbrace{\text{cost}_\lambda(n)}_{\text{from the start}} + \underbrace{\frac{d(n, \text{goal})}{v}\,(1 + \lambda)}_{\text{at least this much is left}}
```

where $d$ is the distance in a straight line. No street is shorter than a straight line, none weighs less than 1 and no wait is
negative, so the second term never exceeds what is really left. It makes the search faster without changing its result.

**Why a time-dependent search works here.** For a light, arriving earlier never means leaving later:

```math
t_1 \le t_2 \;\Rightarrow\; t_1 + W(t_1) \le t_2 + W(t_2)
```

Either both cross in the same green, in the order they arrived, or the first one leaves in an earlier green. So it never pays to
arrive late on purpose, and keeping the earliest way to each corner is enough.

**Where it is only an approximation.** This reasoning holds if only time counts. Here, the weights of the streets and $\alpha = 2$
make the cost differ from the time. For each corner the planner keeps the cheapest way, though a dearer but faster one might have
caught a green further on. Keeping several ways per corner would fix it, at the price of a longer search. How much it would
save was not measured.

One route takes about 6 ms on a computer, several values of $\lambda$ included. This was not measured on a phone.

## 6. The classes

```mermaid
classDiagram
    class StreetGraph {
        junctions, streets
        arcsFrom(corner)
        nearestJunction(point)
        parseTsv(lines)$
    }
    class Street {
        kind
        crossingFrom, crossingTo
        line
    }
    class CrossingRule {
        <<interface>>
        Free
        Impossible
        AtLight(lightId)
    }
    class RoutePlanner {
        plan(from, to, departure, speed, waits)
        shortest(...)
    }
    class LightWaits {
        <<interface>>
        secondsAt(lightId, time) seconds or unknown
    }
    class CycleWaits
    class SimulatedWaits
    class LightCycle
    class Route {
        line, metres, seconds
        lights
    }
    class LightStop {
        lightId, metres
        waitSeconds, known
    }
    StreetGraph --> Street
    Street --> CrossingRule
    Street --> StreetKind
    RouteViewModel --> RunPlanner : points, pace, departure
    RouteViewModel --> CycleWaits : gives the cycles of the cloud
    RouteViewModel --> RouteFollower : each position
    RouteFollower --> Route : where on it, and the waits ahead
    RunPlanner --> RoutePlanner : one part after the other
    RoutePlanner --> StreetGraph : explores
    RoutePlanner --> LightWaits : asks for each wait
    RoutePlanner --> Route : returns
    Route --> LightStop
    LightWaits <|.. CycleWaits : in the app
    LightWaits <|.. SimulatedWaits : in the simulation
    CycleWaits --> LightCycle : reads, from part 2
```

| File | What it does |
| --- | --- |
| [`fetch_streets.py`](../data-logger/tools/fetch_streets.py) | Run by hand on a computer. Writes `pohang_streets.tsv`, which is shipped with the app |
| [`StreetGraph.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/StreetGraph.kt) | Reads that file and builds the corners, and the kerbs and pavements a route is drawn on |
| [`RoutingConfig.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/RoutingConfig.kt) | Every value of this page: weights, longest detour, unknown wait |
| [`LightWaits.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/LightWaits.kt) | The only link with part 2: how long is the wait at this light, at this time? |
| [`RoutePlanner.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/RoutePlanner.kt) | The search |
| [`RunPlanner.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/RunPlanner.kt) | A whole run: each part starts where and when the one before ends |
| [`RouteFollower.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/RouteFollower.kt) | During the run: how far along the route, the waits expected from now on, and whether the runner left it |
| [`TrackRecorder.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/TrackRecorder.kt) | Recording a run: the positions kept, its distance and time, without the pauses |
| [`TrackLights.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/TrackLights.kt) | The lights a recorded run went across, to follow it again as a route |
| [`RunTrace.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/RunTrace.kt), [`RunPace.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/routing/RunPace.kt) | Every run in time, and its pace and stops, for the chart of its panel |
| [`RouteViewModel.kt`](../data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/ui/RouteViewModel.kt) | What the user chose on the screen, in `ui/` |
| [`RouteSimulation.kt`](../data-logger/app/src/test/java/com/mobilecomputing/manual_data_logger/routing/RouteSimulation.kt), [`SimulatedLights.kt`](../data-logger/app/src/test/java/com/mobilecomputing/manual_data_logger/routing/SimulatedLights.kt) | Tests, not in the app |

### Habit routes

Runners keep a few training routes, and new ones are a struggle [1]. So a run recorded in the *Parcours* tab can be
kept, then run again with the waits foreseen at its lights. A planned route can be kept too (**Garder**), and both are
listed under **Mes parcours**.

- **Recording.** While a run is recorded, GPS gives a position every second, whatever the distance to the nearest light
  and with the screen off: the slower rates of the session would cut the corners of the path. A position is kept once it
  is 5 m from the last one, so that GPS drifting around a runner waiting at a light adds no distance. One that would mean
  running faster than 7 m/s is a jump of GPS, until three more confirm it. A pause starts a new stretch, and the way in
  between counts neither in the distance nor in the time.
- **Its lights.** A recording follows no street of the map, so its lights are found from the line itself, each time it is
  run again, since crossings are added. Along the axis of a crossing with a light, from kerb to kerb, the run must go from
  beyond one side of the middle of the road to beyond the other side, by at least 3 m or 35% of the length of the
  crossing, while within 12 m of it along the road. Walking past on the pavement stays on one side. The same light met
  again within 60 m is one wait, as in the planner. When in doubt, a light is missed rather than invented.
- **The lights of a planned route** are kept with it, as the planner found them. Found again from its line, they would
  often be wrong: the planner crosses where its street file does, set back from the crossings at the junction, and on
  150 routes through Pohang only 66 got their exact lights back (81 of 309 lights missed, 29 invented). The line kept is
  the one the map showed, along the pavements, and each light is moved to its place on it: a median 0.4 m, at most 13 m,
  from where the planner had it. Run again, the route is a little longer than planned (it crosses from kerb to kerb), so
  up to a minute slower over 3 km; the waits are the same.
- **Running it again.** The recorded line becomes a route with these lights, and `RouteFollower` follows it as any other:
  the same countdown to the best moment to leave, the same waits expected from the real pace. It is never planned again:
  off it, the runner is told so and gets back to it.
- **Its pace.** Every run is kept with every position and its time (`RunRecord`): a recording as it is saved, and a
  route followed, kept or just planned, without asking, from the countdown to its end (if over 100 m). GPS gives a
  position every second while a route is followed too, screen off included. **View pace**, at the end of a run, and the
  **Courses** of *Mes parcours* show the pace over time, faster higher up, with every stop on a floor under it: at a
  light (within 30 m of a crossing with one), waiting to leave as the app advised, or elsewhere. The speed is the one
  GPS measured, a median over 2 s on either side; a stop is under 1 m/s for 3 s or more. This is the chart that should
  show what planning and the moment to leave spare the runner: the same route run with and without the app.

**Why `LightWaits` matters.** The planner does not know where the waits come from. The simulation answers with made-up lights, the app
answers with the estimated cycles, and the planner is the very same code in both. Nothing in `routing/` depends on the
sensors, the cloud, the database or the screens.

## 7. Compared with the papers

### "The Experience of Running" [1]

They interviewed 7 runners, surveyed 387, and gave each street of London this weight, the lower the better:

```math
\text{weight}(j) = \frac{1}{\sum_i \alpha_i \cdot \text{dimension}_i(j)}
```

The dimensions are scores between 0 and 1, and $\alpha_i$ is how much the runners of the survey care about each, for a scenic or
an urban run:

| Dimension | Scenic | Urban | Where their data comes from | Here |
| --- | --- | --- | --- | --- |
| Little traffic | 1.70 | 0.48 | Type of road (OpenStreetMap) | Yes, same idea, other values |
| Safety | 1.70 | 0.58 | Police data | No |
| Ground | 1.60 | 0.74 | Surface (OpenStreetMap) | No |
| Few obstacles | 1.60 | 0.39 | Number of lights and stop signs | **Replaced by the real wait** |
| Scenery | 1.50 | 0.42 | Flickr photos | No |
| Smells | 1.50 | 0.40 | Flickr tags | No |
| Sounds | 1.20 | −0.06 | Flickr tags | No |

**We did not use their formula.** Three reasons:
- **It has no unit.** A wait in seconds cannot be added to a score.
- **It counts the lights, whatever they show.** A light that is green on arrival costs as much as a red one. Our project knows the
  difference, which is its whole point.
- **Most of its data does not exist for us**: Flickr tags and crimes for each street of Pohang.

**What we kept from it:** traffic judged from the type of road, large roads treated as worse, lights seen as a nuisance (5 of their 7
runners complained about obstacles such as lights), and A\* for the search. Their tool also makes loops. Ours does too, through points that the runner chooses: it does not propose a loop by itself.

### "Customized Pleasant Pedestrian Routes" [2]

```math
W_i = w_l\,\hat{l}_i + w_s\,\hat{s}_i + w_g\,\hat{g}_i + w_q\,\hat{q}_i
```

Length, social places, greenery and quiet, each divided by its highest value and multiplied by a weight from 0 to 10 that the user
sets. Their quiet is the length divided by 2 on tertiary and residential streets, and by 1 on secondary, primary and trunk roads and
motorways. So a street is either noisy or not.

**What we kept from it:** the type of street as a stand-in for noise, which they compared with noise measured in Heidelberg, and
the idea that detours must stay small. We use more levels, and a multiplication instead of a sum, so that the result stays a time.

### What ours adds

| | [1] | [2] | Ours |
| --- | --- | --- | --- |
| Unit of the cost | None | None | Seconds |
| Lights | Counted | Ignored | Waits foreseen at the time of arrival |
| Depends on the departure time and the pace | No | No | Yes |
| Pleasantness | Rich: 7 dimensions | 3 factors | **Poor: the type of street** |
| Weights from a survey | Yes | Set by the user | **No, our own guesses** |

In short, ours is better informed about lights, and much less about what makes a street pleasant.

## 8. The simulation

**Setup.** 200 runs through the real streets of Pohang, between places 2 to 4 km apart in a straight line, at 3 m/s. The lights are
made up:
- cycles of 100 to 200 s, as common as in Incheon in the evening
- $G = 12 + 0.6 \times$ length of the crossing in metres, at most half the cycle, as in part 2
- lights within 60 m share a cycle, and those of perpendicular streets are half a cycle apart

The route is planned with what the runner believes, then followed with the true lights.

**When the runner keeps the pace:**

| Route | Wait | Stops | Lights met | Length | Along main roads |
| --- | --- | --- | --- | --- | --- |
| Shortest | 369 s | 5.5 | 6.4 | 3.77 km | 36% |
| Lights avoided, cycles unknown | 110 s | 1.7 | 2.1 | 4.06 km | 11% |
| **Planned with the cycles** | **65 s** | 1.7 | 3.0 | 4.06 km | 12% |
| Same with $\alpha = 1$ | 81 s | 2.0 | 3.2 | 4.03 km | 11% |
| Same with $\alpha = 4$ | 58 s | 1.6 | 2.9 | 4.08 km | 14% |

The second and third rows are the comparison that matters. Knowing the cycles, the runner meets **more** lights (3.0 instead of
2.1) and waits **less** (65 s instead of 110 s): counting lights, as in [1], misses this. $\alpha = 4$ saves 7 s more, for 20 m more and more main roads: 2
is kept until real runs say otherwise.

These figures are from 21 December, with the middle of roads drawn twice no longer walked along, crossings set back at their
junction (the street file had lost them on 20 December), and the 1 s per crossing.

**An example**, among the runs of another draw of made-up lights. The planned route is 150 m longer. It leaves the main road where the
shortest one meets four lights in a row, and waits 176 s instead of 562 s. It was drawn before 19 December, when a street could
still be crossed in the middle of a junction:

![Map of downtown Pohang: the shortest route follows the main road, the planned one goes through the small streets to its west, then joins it.](figures/example-route.svg)

**When things are not perfect**, planning again after each light:

| | Wait |
| --- | --- |
| Everything right | 73 s |
| Pace off by 5% | 85 s (112 s if the first plan is kept) |
| Pace off by 10% | 90 s (128 s if the first plan is kept) |
| Half of the lights known | 105 s |
| A quarter of the lights known | 110 s |
| Cycles shifted by about 3 s | 86 s |
| Cycles shifted by about 10 s | 112 s |
| Cycles shifted by about 30 s | 170 s |

![Average wait: 73 s with the right cycles, 86 s off by about 3 s, 112 s by about 10 s, 170 s by about 30 s, against 110 s without knowing the cycles.](figures/cycle-error.svg)

- **At about 10 s of error, knowing the cycles hardly helps.** At 30 s, it does harm. Part 2 has to be right to a few seconds.
- With everything right, planning again does worse than keeping the first plan (73 s instead of 65 s). The likely reason is
  that the 15% of detour then only apply to what is left of the route, so there is less choice.

To run it, from `data-logger/`:

```
./gradlew testDebugUnitTest --tests '*RouteSimulation*'
```

Every figure is then in `app/build/reports/route-simulation.md`.

## 9. Limits, and what comes next

**The model**
- Crossing a street without a light costs nothing. In reality one slows down and looks, so avoiding lights looks better here than it is.
- The weights of the streets are guesses. Asking a few runners would give better ones.
- Parks and riversides are not favoured, only paths in general.
- The cycles are taken as exact: the planner does not yet count how uncertain the start of a green is.
- Steps and slopes do not slow the runner down in the time of arrival. Neither does setting off again after a red light.
- Crossing a street takes no time in the search, though it is drawn: about 20 m over a main road.
- Roads drawn twice are found from their shape only: where the two lines are further than 30 m apart, or far from
  parallel, the middle of the road still counts as a pavement.
- The offsets are estimates wherever OpenStreetMap draws neither a sidewalk nor a crossing: a route may be drawn a few
  metres off the pavement.

**The results**
- Made-up lights prove nothing about real ones. No countdown has been compared with a real light yet.
- The app only knows the lights that someone logged: 12 so far, of which 6 are sure enough.

**Habit routes**
- The lights of a recorded run are found from GPS: between tall buildings, a crossing used may be missed.
- Off a habit route, the runner is only found again within 150 m of where they left it.
- A recording lives in memory until it is kept: if Android stops the app during the run, it is lost. So does a route
  followed, until its end.
- A stop is only said to be at a light from where it was: waiting at the corner of a junction, by a light of another
  arm, counts as at a light.

**Next**
- **Loops proposed by the app**, for a given distance. Today the runner chooses the points. With a single one, the way back is often the same street.
- **3.2 Adapt:** following the route, planning again after leaving it, using the real pace of the runner, and the delay to
  set off after each stop, and a countdown to the best moment to leave are done. Missing:
  proposing a better route on the way, and suggesting to slow down. The last two need cycles that are right
  to a few seconds, so they wait for the comparison with real lights.
  - **A countdown after each red light**, like the one at the start. It belongs to 3.3, for how it is heard or felt.
- **3.3 Guide:** short sounds or vibrations. The countdown belongs here too, for how it is heard or felt. At a light it says "get
  ready", never "go": it is an estimate, so the runner looks at the light before crossing.

## References

[1] Hänsel, K., Aiello, L. M., Quercia, D., Schifanella, R., Varga, K. Z., Dietz, L. W., & Constantinides, M. (2025). The experience of running: Recommending routes using sensory mapping in urban environments. International Journal of Human-Computer Studies, 201, 103512. Formula 1 and table 4.

[2] Novack, T., Wang, Z., & Zipf, A. (2018). A system for generating customized pleasant pedestrian routes based on OpenStreetMap data. Sensors, 18(11), 3794. Formula 2 and table 3.
