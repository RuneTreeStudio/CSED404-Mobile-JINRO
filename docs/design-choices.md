# Design choices

The main decisions behind the app and its cloud, for the report: what was chosen, instead of what, and what it costs.
How each part works is in the [README](../README.md), the [cloud README](../cloud/README.md) and
[Cycle estimation](cycle-estimation.md).

## Sensing, on the phone

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Infer the light from the walk**: who waits, then crosses, saw it turn green | Only asking the user to tap, or filming the light | Logs come without any effort or camera | The end of the green is never seen, and some people cross on red |
| **Sample according to the distance** to the nearest light: GPS every 1 s to 30 s | GPS every second all the time | Saves battery away from crossings. The saving itself was not measured | More states to handle |
| **GPS only** for positions | Android's low-power positioning and geofences | These need internet access, or react too late and within about 100 m, too coarse to tell crossings apart | Less accurate between tall buildings, where the steps take over |
| **Ask when several crossings fit** | Picking the likeliest | A log at the wrong light would corrupt its cycle | Interrupts the user now and then |
| **Date everything with GPS time** | The phone's clock | That clock was 2.7 s fast on two walks, and the logs of several phones need one common time | Without any GPS fix, the phone's clock is used. The cloud refuses logs more than 30 s off |

## Estimating the cycles

| Choice | Instead of | Why | What it costs |
| --- | --- | --- | --- |
| **Score every common cycle** (Bayesian), with what is usual in Korean cities as a starting point | Machine learning | Works from two or three crossings per light, when nobody has a large data set. Every number can be explained | Assumes lights with a fixed plan |
| **First length of the green from the width of the road** | Waiting until someone sees it end | Gives an estimate at once. The rule fits 7,737 crossings of 14 cities | An average: 12 s + 0.6 s per metre, until a tap measures the real one |
| **Neighbouring lights help each other** | Each light alone | In simulation, 49% of the lights are settled instead of 43%, with no more errors | A light may lean towards a neighbour's cycle at first |
| **Show "?" below 90% confidence** | Always showing a countdown | A wrong countdown is worse than none near a road | Many lights stay unknown: 6 of 12 in the first test with two phones |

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
