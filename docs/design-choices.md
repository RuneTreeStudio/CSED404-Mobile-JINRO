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
| **Sample according to the distance** to the nearest light: GPS every 1 s to 30 s | GPS every second all the time | Saves battery away from crossings. The saving itself was not measured | More states to handle |
| **GPS only** for positions | Android's low-power positioning and geofences | These need internet access, or react too late and within about 100 m, too coarse to tell crossings apart | Less accurate between tall buildings, where the steps take over |
| **Ask when several crossings fit** | Picking the likeliest | A log at the wrong light would corrupt its cycle | Interrupts the user now and then |
| **Date everything with GPS time** | The phone's clock | That clock was 2.7 s fast on two walks, and the logs of several phones need one common time | Without any GPS fix, the phone's clock is used. The cloud refuses logs more than 30 s off |

## 2. Estimating the cycle of a light

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Score every common cycle** (Bayesian), with what is usual in Korean cities as a starting point | Machine learning | Works from two or three crossings per light, when nobody has a large data set. Every number can be explained | Assumes lights with a fixed plan |
| **First length of the green from the width of the road** | Waiting until someone sees it end | Gives an estimate at once. The rule fits 7,737 crossings of 14 cities | An average: 12 s + 0.6 s per metre, until a tap measures the real one |
| **Neighbouring lights help each other** | Each light alone | In simulation, 49% of the lights are settled instead of 43%, with no more errors | A light may lean towards a neighbour's cycle at first |
| **Show "?" below 90% confidence** | Always showing a countdown | A wrong countdown is worse than none near a road | Many lights stay unknown: 6 of 12 in the first test with two phones |

## 3. Planning a running route

Not built yet: these are the choices planned so far.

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

### Planned choices

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Count everything in seconds**: running time × type of street, plus the wait at the lights | Adding up scores without a unit, as in [2] | A wait and a detour can be compared directly | The weight of each type of street is a guess, to be tuned in simulation |
| **Foresee the wait at each light** from its cycle | Avoiding lights by counting them, as in [1] | A route with more lights may wait less, if they are green on arrival | Only as good as the cycles of part 2 |
| **One algorithm to plan and to adapt**, run again from where the runner is | Two separate ones | Less code, and the same rules before and during the run | It must be fast enough on a phone |
| **Slow down first, then a detour**, and only if it clearly saves time | Changing the route as soon as another one is better | Constant changes would spoil the run, and unfamiliar routes are a struggle [1] | Some waits are accepted |
| **Computed on the phone** | In the cloud | The position stays on the phone, and it works offline | The map of the streets has to fit in the app |
| **Short sounds or vibrations, only when needed** | A voice at every turn | Voice and maps disturb the run [3] | They are easier to miss |
| **Test in simulation first**, on the real streets of Pohang with made-up lights | Waiting for enough measured lights | The true waits are known, so the gain can be measured | Does not prove anything about real lights |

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
  349 lights of Pohang that the map only finds probable.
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
- **Opinions of other runners** on a path, to prefer those they like. It needs many runners in the same places, and sending
  which paths someone took, so more than the app sends today.

[1] Hänsel, K., Aiello, L. M., Quercia, D., Schifanella, R., Varga, K. Z., Dietz, L. W., & Constantinides, M. (2025). The experience of running: Recommending routes using sensory mapping in urban environments. International Journal of Human-Computer Studies, 201, 103512.

[2] Novack, T., Wang, Z., & Zipf, A. (2018). A system for generating customized pleasant pedestrian routes based on OpenStreetMap data. Sensors, 18(11), 3794.

[3] Gallo, D., Shreepriya, S., & Willamowski, J. (2020). RunAhead: Exploring head scanning based navigation for runners. Proceedings of the 2020 CHI Conference on Human Factors in Computing Systems. https://doi.org/10.1145/3313831.3376828 (only the abstract was read)
