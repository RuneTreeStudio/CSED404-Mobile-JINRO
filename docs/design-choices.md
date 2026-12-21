# Design choices

The main decisions behind the app and its cloud, for the report: what was chosen, instead of what, and what it costs.
How each part works is in the [README](../README.md), the [cloud README](../cloud/README.md) and
[Cycle estimation](cycle-estimation.md).

The project has three parts: [detecting a crossing](#1-detecting-a-crossing),
[estimating the cycle of a light](#2-estimating-the-cycle-of-a-light) and
[planning a running route](#3-planning-a-running-route). Each one only knows what the previous one gives it. The choices
that link them, on [the cloud](#between-the-phone-and-the-cloud) and [privacy](#privacy), come after.

## 1. Detecting a crossing

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Infer the light from the walk**: who waits, then crosses, saw it turn green | Only asking the user to tap, or filming the light | Logs come without any effort or camera | The end of the green is never seen, and some people cross on red |
| **Infer nothing in a vehicle**: above 7 m/s, or above 2.5 m/s without steps, around the wait | Android's activity recognition | A bus stopping at a red light then setting off looks like someone who waited. Speed and steps are already measured, so it costs nothing | A runner whose phone in a bag does not feel the steps loses their greens. Inferred greens come 20 s late |
| **Sample according to the distance** to the nearest light: GPS every 1 s to 30 s | GPS every second all the time | Saves battery away from crossings. The saving itself was not measured | More states to handle |
| **GPS only** for positions | Android's low-power positioning and geofences | These need internet access, or react too late and within about 100 m, too coarse to tell crossings apart | Less accurate between tall buildings, where the steps take over |
| **Keep the crossing while it is walked**, until 3 m past the far kerb | Matching from the kerb only | Halfway across a 31 m road the kerb is too far to match, and the app showed the next crossing while the user was still on this one | Someone who turns back mid-crossing keeps it until they leave its line |
| **Ask when several crossings fit** | Picking the likeliest | A log at the wrong light would corrupt its cycle | Interrupts the user now and then |
| **One screen: the map, with a panel for each tab** of the bottom bar | Separate tabs for tracking, the list and the map | Every light, state and route is about a place, so it is shown on the map with its details under it | The list has half the screen unless pulled up |
| **Panels float over the map**, 12 dp from the edges and the bottom bar: wide corners where the user acts, narrower ones for a status strip over it. The map's buttons and credits rise above them | Panels on the edge of the screen, over the map's buttons | The map shows around them, and its buttons are never covered, even under the panel the *Parcours* tab always shows | 24 dp less width for the text |
| **A probable light counts for a quarter** of a sure one when matching | Treating it like a sure one | Around a junction the small crossings often have no light, yet a signal stands within 35 m. Alone, a probable crossing is still matched | A probable one that does have a light loses to a sure one as close. The user can still tap it |
| **Show where a tap went, blinking, and let the user change it** after the tap | Making them choose before Red or Green | The moment of the colour change matters more: it is kept, and only its crossing changes | A wrong crossing stays if the user does not look within 10 s. The log can still fix it |
| **Let the user draw a missing crossing** from their position and heading, then drag its ends | Only the 14 m straight ahead guessed so far | The compass can be 20° off and crossings vary in length | One more screen to learn |
| **Add the crossings OpenStreetMap lacks**, traced once from Esri satellite imagery (`tools/trace_crossings.py`): 260 read by eye at the 124 places with traffic lights but no crossing, and 409 found by a stripe detector along every car road, each checked by eye | Waiting for someone to map them, or the government's lists | Half of the places with traffic lights had no crossing, so no light could be matched there and routes could not cross the main road. The government's positions are those of land parcels | 669 crossings, about 1 m off what the imagery shows. Imagery shows no pedestrian light: the 220 within 35 m of a traffic light are only probable, the others are taken to have none. The detector finds about half of the zebras it passes, and 27 of the 124 places, most in the north, have imagery too blurry or none at all. OSM wins wherever it gets a crossing within 12 m |
| **Date everything with GPS time** | The phone's clock | That clock was 2.7 s fast on two walks, and the logs of several phones need one common time | Without any GPS fix, the phone's clock is used. The cloud refuses logs more than 30 s off |

## 2. Estimating the cycle of a light

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Score every common cycle** (Bayesian), with what is usual in Korean cities as a starting point | Machine learning | Works from two or three crossings per light, when nobody has a large data set. Every number can be explained | Assumes lights with a fixed plan |
| **First length of the green from the width of the road** | Waiting until someone sees it end | Gives an estimate at once. The rule fits 7,737 crossings of 14 cities | An average: 12 s + 0.6 s per metre, until a tap measures the real one |
| **Neighbouring lights help each other** | Each light alone | In simulation, 49% of the lights are settled instead of 43%, with no more errors | A light may lean towards a neighbour's cycle at first |
| **Show "?" below 90% confidence** | Always showing a countdown | A wrong countdown is worse than none near a road | Many lights stay unknown: 6 of 12 in the first test with two phones |

## 3. Planning a running route

3.1 is built, and the start of 3.2: following the route, planning again when the runner leaves it, using their real pace and delay to set off, and a countdown to the best moment to leave. They are in the app, but the
gains were only measured in simulation. The rest is planned. [Route planning](route-planning.md) explains it in
detail, with the formulas.

### What it has to do

| Need | Where it belongs |
| --- | --- |
| Know when the next light will be green | **Part 2** gives the state of a light at any time. Part 3 only asks for the time of arrival |
| Find the route that waits the least, for a pace and a departure time | **3.1 Plan** |
| Prefer paths that suit runners | **3.1 Plan**, in the cost of each street |
| Suggest slowing down, or a detour | **3.2 Adapt** |
| Guide the runner by sound | **3.3 Guide** |
| Opinions of other runners on a path | Later, see [Considered, not done](#considered-not-done) |

### What the papers say

[1] identified 5 themes influencing the running experience :
- environmental experience, greenery & natural spaces improve well-being and positive health, distance from traffic
- focus, sometimes with music or audiotraining (check Nike Running app)
- abilities/struggles, compared as a roller coaster ride, **struggles with new/unfamiliar routes**, uses social support for motivation
- post-running experience, source of motivation : feeling of freedom & clear mind, feel of being more chatty and socially connected, achievement feeling
- path choice strategies, preference for spontaneous path choices to explore new trails in city, away from metrics, focus on experience, some routes are targeted as training routes, use recommendation from other runners (Strava), crowded routes, running surface, air quality, population density, try to achieve goals by calculating mentally what paths, or doing it reversly to change

[2] builds walking routes from OpenStreetMap alone:
- the cost of a street adds up its length, greenery, social places and quiet, each weighted by the user
- quiet comes from the type of street: motorway, trunk, primary and secondary are noisy; tertiary and residential are less noisy
- for 12 of the 15 settings tested, the routes were less than 4% longer than the shortest ones on average
- of 156 people, more than 85% say that greenery and quiet streets always or often influence their route
- almost 50% would like the routes to be safe too, which the system did not handle

[3] compared ways to guide runners: voice and maps both disturb the run. Vibrations and music, given when the runner looks
towards a path, were preferred to a voice, with as many errors.

### Choices

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Count everything in seconds**: running time × type of street, plus the wait at the lights | Adding up scores without a unit, as in [2] | A wait and a detour can be compared directly | The weight of each type of street is a guess, to be tuned in simulation |
| **Foresee the wait at each light** from its cycle | Avoiding lights by counting them, as in [1] | A route with more lights may wait less, if they are green on arrival | Only as good as the cycles of part 2 |
| **One algorithm to plan and to adapt**, run again from where the runner is | Two separate ones | Less code, and the same rules before and during the run | It must be fast enough on a phone |
| **Slow down first, then a detour**, and only if it clearly saves time | Changing the route as soon as another one is better | Constant changes would spoil the run, and unfamiliar routes are a struggle [1] | Some waits are accepted |
| **Computed on the phone** | In the cloud | The position stays on the phone, and it works offline | The map of the streets has to fit in the app |
| **Short sounds or vibrations, only when needed** | A voice at every turn | Voice and maps disturb the run [3] | They are easier to miss |
| **Cross where the crossing is drawn**: when it is set back at a junction of its own, not in the middle of the main one | Crossing at the main junction, with the light of the nearest crossing | The route went diagonally across a junction, without the detour to the crossings | A street with a set-back crossing cannot be crossed at the corner, even when it would be safe. A quiet street without a light still can |
| **One side of the street at a time**: changing side means crossing | Following the middle of the streets | Otherwise a route could go straight over a large road without meeting its light | Three times more places to look at, still 6 ms a route on a computer |
| **Test in simulation first**, on the real streets of Pohang with made-up lights | Waiting for enough measured lights | The true waits are known, so the gain can be measured | Does not prove anything about real lights |

The screen, in the *Parcours* tab:

| Choice | Instead of | Why | Limit |
| --- | --- | --- | --- |
| **Tap the map** to place the arrival and the points to go through | Searching places by name | Works offline, sends nothing, and suits loops | One has to find the place on the map |
| **A tab of its own, *Parcours*, with the same map** | In the tracking tab | Taps place points there and nothing else, and running gets the room of a sports tracker. The map and the position are the same | Recording a light during a run means going back to *Suivi*. The next light of the route stays shown there |
| **Recording a run first**, like a sports tracker: the path, distance, time and pace, with a pause | Only planning routes | Runners keep a few training routes, and new ones are a struggle [1]. A run recorded once can be run again with its waits | One more mode for GPS |
| **GPS every second while recording**, screen off too | The rates of the session, which slow down to 10 s or 30 s far from lights | The path would cut corners, and its distance and lights would be wrong | More battery during a run. Paused, the session's rates come back |
| **Keep a position only 5 m from the last one**, and drop jumps faster than 7 m/s until three more confirm them | Every position | GPS drifts around a runner waiting at a light, and jumps between buildings: both would add distance | A turn sharper than 5 m is rounded off |
| **Find the lights of a habit route from its line**, each time it is run: from beyond one side of the middle of the road to beyond the other, close to the crossing | Matching the line to the streets of the planner, or keeping the crossings the session detected | The runner's own way is kept, and a light added later is found. Walking past on the pavement does not count | GPS off by 10 m or more between buildings can miss a crossing |
| **Keep the lights of a planned route with it**, as the planner found them | Finding them from its line, as for a recorded run | Found from the line, 81 of 309 lights were missed and 29 invented on 150 routes: the planner's crossings are set back at the junction | A light added later is not on it; the database had to change (version 5) |
| **Follow a habit route as it was run**, never planned again | Planning the same points again | It is the runner's own route: only the waits change with the time and pace | Off it, the runner is only told so |
| **Keep the runs on the phone** | Sending them with the logs | They are location traces | Lost with the phone, and with a change of the database |
| **Plan again when leaving** | Keeping the route that was shown | The waits hold for one departure time only | The route can change when one leaves |
| **Show "?"** at a light whose cycle is not known | The average wait that is counted | An average must not look like a forecast | |
| **Plan a loop one part after the other** | The best loop as a whole | Simple and fast | A part does not know what comes next |

Following the route:

| Choice | Instead of | Why | Limit |
| --- | --- | --- | --- |
| **Look for the runner near their last place on the route** | The closest point of the whole route | A loop can use the same street twice | A shortcut to much later on the route is seen as leaving it |
| **Plan again after 8 s at more than 35 m**, plus the accuracy of GPS | At the first position away from the route | Streets are drawn by their middle, and GPS jumps between buildings | A wrong turn is noticed 8 s late or more |
| **Start from the street where the runner is, and avoid turning them round** for less than 20 s | The nearest junction, maybe behind them | Nobody likes to turn back for a few seconds | These values are guesses, to be tuned on real runs |
| **Measure the real pace from GPS speeds while moving**: the median over 2 min, without the stops | The chosen pace, or the distance over the time | The waits depend on when each light is reached. Stops at lights would make the pace look slow, and the planner counts them apart | Needs 8 fixes on the move first, so the chosen pace is used for the first minute or so |
| **Count about 2 s to set off after each stop**, then the runner's own delay: the median of their departures after a green the cycle foresaw | No delay | Nobody leaves at the very second of the green, and the next lights are then reached later than planned. Part 2 uses the same 2 s for people who walk | A cycle a few seconds off makes a departure look early or late: those over 8 s are left out. The delay is forgotten when the app is closed |
| **Count down to the best moment to leave in the next minute**, tried every 5 s. Waiting at the start counts as plain time, waiting at a light double, as in the planner. A later departure must save 5 s | Leaving at once | The waits hold for one departure time, and standing at the start is easier than stopping on the way | Leaving more than 5 s early or late, the route is planned again from then |
| **Plan again when the pace is more than 10% off** the one planned with, at most once a minute | Never, or at each change | 5% off already costs 31 s of waiting in the simulation, but a route must not change all the time | A runner who keeps changing speed gets a new route each minute |
| **Update the waits, but keep the route**, while the runner follows it | A new route at each position | A route that keeps changing cannot be followed | A better one that appears on the way is not proposed yet |

The screen while a route is followed, after a mock-up by the user of a navigation app:

| Choice | Instead of | Why | Limit |
| --- | --- | --- | --- |
| **The map leans back by 45°**, as seen from behind the runner, with them low on the screen, and turns where the route goes 40 m ahead | The flat map, turned by the compass | Familiar from navigation apps, and more of the way ahead is in view. The route's own direction does not wander like the compass while waiting at a light | osmdroid only has flat images, drawn here in perspective (2.5D): no buildings, and far street names are small, upside down at times. The far ground needs three to four times more tiles: offline, those never seen stay grey, under a fade |
| **Moving the map keeps it tilted**; the arrow button puts it flat, north up, and back | Flat as soon as it is touched | The map would change under the finger during the drag | |
| **The lights ahead stand as pins showing what they do now**, with the seconds left; the other lights shrink to dots | The waits written on the map, as before | One colour means one thing on every map: what the light shows. Pins of a signal head with a red standing and a green walking figure, as on Korean lights, are recognised at once | The wait on arrival is only in the banner and the card |
| **Pins as big as the zoom and the distance allow**: a dot zoomed out, a figure, then the full head with its countdown; a far pin counts as one zoom level out when seen half as big. One covering another stays a dot | The same pin at every zoom | Zoomed out, pins would hide the streets | Two lights of one junction may only show one pin until zoomed in |
| **A banner at the top for the next light**, in place of the session's pill | The status strip over the panel | Where navigation apps give the next instruction. Navy, since red and green belong to the lights | The session's state is only in the *Suivi* tab during a run |
| **A strip of the whole route in the card**, the runner on it and the wait expected at each light, with the minutes left, the time of arrival and the distance | The elevation profile of the mock-up | There are no heights in the app, and the lights are what it is about | Close lights share a label: the next one keeps its own |
| **The waits shown are taken again every 5 s**, or at once when a light is passed or the route changes; at the light the runner is reaching, every second | At each position | A few metres of GPS moved them by seconds, and a wait can flip between nothing and a whole red when the arrival falls near the end of a green | What is shown can be 5 s old |
| **Pause and Resume, then Stop**; Resume times the rest of the route again, with a countdown to the best moment to leave | Record and Change on the card | A stop for a drink makes every wait foreseen wrong. Recording and changing the route were not needed during a run | Leaving during the countdown plans again, as at the start |

The pace of each run, to show what the app spares the runner:

| Choice | Instead of | Why | Limit |
| --- | --- | --- | --- |
| **Keep every run with its positions in time**, a route followed without asking | Asking to save it, as a recording | Nothing changes in how one runs; the comparison needs every run | Runs under 100 m are dropped. The database had to change (version 6) |
| **GPS every second while a route is followed**, screen off too, as while recording | The rates of the session | At 10 s or 30 s far from lights, a stop of half a minute could be missed | More battery while following |
| **The pace over time, faster higher up, every stop on a floor under it** | The speed, which falls to 0 by itself | Runners read paces; at a stop the pace has no value, so it drops to the floor and shows as a drop | Paces beyond the usual 90 % are drawn at the edge of the scale |
| **The countdown to leave in a band of its own**, counted apart from the stops at lights | Starting the chart at the departure | The app's bet is to wait at the start rather than at the lights: both must show, and the whole time | |
| **A stop at a light is one within 30 m of a crossing with a light**, found again each time the run is shown | Stops the follower saw at the lights of the route | Works for a recorded run too, and for lights added later | A stop at the corner of a junction counts as at a light |

The map of the *Suivi* tab can also turn, so that what is ahead is at the top:

| Choice | Instead of | Why | Limit |
| --- | --- | --- | --- |
| **GPS while moving, the compass when stopped** | Only one of them | GPS does not know where someone standing still is facing; a compass can be wrong near metal or cars | While walking, the map follows the walk, not where the phone points |
| **The compass of the screen**, read 30 times a second | The one that detects crossings, read once a second and only near lights | The direction is there before setting off, wherever the user is, and the detection does not change | Used for the map only |
| **One button for the position and the compass**, as in Google Maps: a dot to centre the map, then a compass to turn it, north up at first | A button for each, and always turning | Fewer buttons on the map. Names are part of the images of the map, so they turn with it | Names can be upside down |
| **Turning with two fingers past 15°**, and a small needle to put the north back up | Turning at once | Two fingers twist a little while zooming | A small turn needs a wider twist first |
| **Momentum after a turn or a pinch**, half a second | Stopping as the fingers lift | Feels like other maps | Hard to stop exactly on a zoom level |
| **A + over the map to record by hand**, opening on two labelled choices: a light seen red or green, a light the map is missing | A banner always under the map | The map keeps the room. Each choice says what it does | |
| **What the session is about in a pill at the top of the map** | A banner | The map in full | Of fixed width, so that it stays still: an icon and the state, then its detail in the same run of text, wrapping rather than taking turns, which confused the user. Only a wait at a red light is timed, and away from crossings there is no detail. Under them always GPS (waiting, accuracy, or lost) and the heading, rounded to 5° |
| **Settings on their own screen; the lights list fully open, one light half open with a back arrow** | One sheet of two heights for all | The list needs room, a light needs the map beside it | |
| **Deleting the list at its bottom, in red outline, and again in the settings** | A bin by the title | Away from what is tapped often, still asked again | |
| **Only one thing asked at a time**: the + hides while a light is being placed or added | Several cards at once | Two half-finished entries would be confusing | |

### What the simulation shows

200 runs of about 4 km at 3 m/s, through the real streets of Pohang, with made-up lights: cycles as common as in Incheon, the
green length of part 2, and lights within 60 m sharing a cycle. `RouteSimulation.kt` writes every figure to
`data-logger/app/build/reports/route-simulation.md`.

| Route | Wait | Length |
| --- | --- | --- |
| Shortest | 369 s | 3.77 km |
| Lights avoided, without knowing their cycles | 110 s | 4.06 km |
| Planned with the cycles | 65 s | 4.06 km |

- **Most of the gain comes from avoiding lights.** Knowing the cycles saves a further 41% of the wait, for the same length.
- **Cycles have to be right to a few seconds.** With starts of green shifted by about 3 s, the wait is 86 s. At about 10 s,
  knowing them no longer helps (112 s). At about 30 s, it is worse than not knowing them (170 s).
- **The pace matters, and planning again helps.** With a pace 5% off, the wait is 112 s if the plan is kept, 85 s if it is
  made again after each light. At 10% off, 128 s and 90 s.
- **Counting the delay to set off helps.** A runner who takes 2 s to leave after each stop waits 87 s on routes planned
  without it, 71 s with it: without it, the next lights are reached 2 s later than planned.
- **Waiting for the best moment to leave saves little time, but stops.** Counting the wait at the start, 60 s are lost
  instead of 65 s, but the runner stops 1.3 times on the way instead of 1.7.
- **Every known light helps:** 110 s with a quarter of them, 105 s with half, 73 s with all, planning again each time.

The gain is probably optimistic. Crossing a street takes no time here, real lights may follow other plans, and runners may
already avoid lights rather than take the shortest route. These figures are from 21 December 2026.

## Between the phone and the cloud

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **The phone collects and displays, the cloud estimates** | Each phone estimating from its own logs, as at first | Everyone's logs count, and there is a single version of the algorithm, in Python | A new log only counts after it was sent, used and downloaded back |
| **The countdown stays on the phone** | Asking the server for the state of a light | It changes every second and works offline | The phone needs the time to the second |
| **One exchange a day**: upload, estimation at 3:00, download from 4:00 | Real time | We assume that a city rarely reprograms its lights. Saves battery, data and computing | Up to a day late, unless started by hand in the settings |
| **Download every cycle at once** | Only those around the user | The server does not learn where the user is | Would need a split by city if the app grew |
| **Serverless** (AWS Lambda and DynamoDB) | A server, or a SQL database | Free at this size, and nothing to maintain | Free-form queries are harder, and a run is limited in time |
| **An API between the app and the database** | The app writing to the database | No AWS key in the app, and every log is checked | The key of the API is in the app: it stops casual abuse only |

## Privacy

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Never send a position**, only the id of the crossing | Sending GPS coordinates | The server does not get the route between crossings | A crossing added by hand stays on the phone that added it. The id still tells which crossing the user was at |
| **A random code per phone** | A name or an account, or nothing at all | Logs of two people must not be mixed: red seen by one and green by another do not show a change. It also allows erasing one's data | It links the crossings of one phone, so whoever runs the cloud could follow it |
| **Erase logs after 60 days** | Keeping everything | Limits what can be learnt about a person, and forgets old plans | Lights need to be logged again |

## Considered, not done

- **A code that changes every day**, computed from a secret kept on the phone. The cloud could no longer follow a phone
  from one day to the next. Small to add, and worth it before giving the app to the public.
- **Sharing "there is a light" and "there is none"** between users, believed once two people agree. It would settle the
  lights of Pohang that the map only finds probable.
- **The government's lists of crosswalks and traffic lights** (data.go.kr, 전국횡단보도표준데이터 and
  전국신호등표준데이터), to confirm the probable lights. Pohang is in both, but their positions are those of land parcels:
  34 crosswalks on six different roads share one point, and none of the 12 lights walked in December has one of their
  lights within 140 m. Their green and red times are empty for Pohang, or the same placeholder for every light.
- **A routing service** (Google, Kakao, Naver, TMAP) instead of our own planner. None of them can count the wait at a light
  at the time of arrival, which is the point of part 3; all need internet during the run, and would receive the
  runner's position. Google did not offer walking directions in Korea.
- **Sharing crossings added by hand.** It means sending their position, and merging those added twice.
- **Showing other people's logs** on the chart of a light. With few users, their dates would tell who crossed and when.
- **Starting in a city without any data.** Today, the cycles that are common in Incheon are the starting point. Without
  them, every length from 40 to 240 s would be given the same chance. The method stays the same: fold the departures
  onto each length (a modulo), and keep the one where they all fall at the same moment. In a simulation of 60 regular
  lights per row, each crossed several times in one evening, this share was settled, all of them rightly:

  | Departures after a wait | Multiples of 10 s only | Any second |
  | --- | --- | --- |
  | 2 | 10% | 0% |
  | 3 | 62% | 20% |
  | 4 | 85% | 75% |
  | 6 | 100% | 100% |

  Real lights would need more. The estimation would hardly change. The work is in the map: adding the crossings of the
  city, from OpenStreetMap, to the app and to the cloud. Lights that adapt to traffic would never settle.
- **A real 3D map**, with buildings and street names that stay upright when the map turns. The map is drawn in
  perspective while a route is followed, but osmdroid only has flat images. It takes another library, such as MapLibre with
  vector tiles, and both maps of the app would have to be rewritten. The test phone has no internet outdoors, so the
  tiles of Pohang would also have to be downloaded beforehand.
- **Counting slopes in the routes**, to avoid climbs, or to look for some when training. They also change the time of arrival at the
  lights: a climb that slows the runner down by 10% makes them 11 s late at a light 300 m away. Free elevation models (SRTM or
  Copernicus) would give one height per junction, prepared beforehand on a computer, under 0.1 MB in the app. Each street would
  then cost more uphill than downhill: by a common rule (ACSM), running up a slope of 1% takes about 4.5% more effort. The difficulty is
  precision. These models have a point about every 30 m, are often a few metres off and may measure roofs: on a street
  of 50 m, 3 m of error make a false slope of 6%. Heights would have to be smoothed, and small slopes ignored. Mostly
  useful in the hills around Pohang.
- **Opinions of other runners** on a path, to prefer those they like. It needs many runners in the same places, and sending
  which paths someone took, so more than the app sends today.

[1] Hänsel, K., Aiello, L. M., Quercia, D., Schifanella, R., Varga, K. Z., Dietz, L. W., & Constantinides, M. (2025). The experience of running: Recommending routes using sensory mapping in urban environments. International Journal of Human-Computer Studies, 201, 103512.

[2] Novack, T., Wang, Z., & Zipf, A. (2018). A system for generating customized pleasant pedestrian routes based on OpenStreetMap data. Sensors, 18(11), 3794.

[3] Gallo, D., Shreepriya, S., & Willamowski, J. (2020). RunAhead: Exploring head scanning based navigation for runners. Proceedings of the 2020 CHI Conference on Human Factors in Computing Systems. https://doi.org/10.1145/3313831.3376828 (only the abstract was read)
