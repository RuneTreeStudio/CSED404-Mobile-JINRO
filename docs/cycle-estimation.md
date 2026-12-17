# Cycle estimation: where it comes from and how well it works

The [README](../README.md#part-2-estimate-the-cycle-of-a-light) explains what the estimation does. This page keeps the
reasons: what comes from the SignalGuru paper, where each number comes from, what was measured, and what was tried
and left out.

## What comes from SignalGuru

[SignalGuru](https://dspace.mit.edu/handle/1721.1/72478) (Koukoumidis, Peh and Martonosi, MobiSys 2011) films traffic
lights with phones behind windscreens, and foresees their next changes. Only its part on fixed-time lights applies
here: as of July 2026, Pohang [had no real-time signal control](https://kbmaeil.com/article/20260707500606).

| In the paper | In this app |
| --- | --- |
| Clocks are synchronised first (§4.4.1) | Times come from GPS (`GpsClock`). The test phone has no SIM, and its own clock was 2.7 s fast on two walks. On that phone, GPS and network time agree to 0.1 s |
| Drivers wait at red, so phones see lights turn green, not yellow: 37 times against 2 (§4) | Pedestrians too. Departures show when green starts, and nothing in a walk shows when it ends |
| So the start of the next phase tells when this one ended (§4.4.2) | Greens of one intersection take turns (`cycle_estimator.timings`) |
| What every phone saw is merged, then used to predict (§4.3) | Intersections within 600 m pool their evidence (`pattern_finder.py`) |
| Once the settings are known, one change is enough to predict the next ones (§4.4.1) | Once the cycle is settled, one departure gives the following greens |
| Judged by the mean error of the predicted changes (§6.4) | See [Measuring again](#measuring-again-after-a-walk) |

## Where the numbers come from

They are in `cloud/src/estimator/config.py`.

| What | Value | Source |
| --- | --- | --- |
| How common each cycle is | tables by period | [Incheon's signal plans](https://www.data.go.kr/data/15095520/fileData.do) |
| `P_FOLLOWS`: an intersection runs the cycle shared around it | 0.6 | Incheon, see below |
| Usual green | 12 s + 0.6 s per metre | 14 other cities, see below |
| `TOGETHER_S`, `CLEARANCE_S`, `P_OVERLAP`: how greens take turns | 6 s, 3 s, 5% | Guesses |
| `DELAY_MEAN_S`, `DELAY_SD_S`: people set off after the light changes | 2 ± 2.5 s | Guesses |
| `P_UNCHANGED`: a light runs one plan at all hours | 0.97 | A choice, so that few logs are useful. In Incheon, only a third of the lights have the same cycle in the morning, by day and in the evening |

### Green lengths

Pohang publishes no signal timings, but the [national crosswalk dataset](https://www.data.go.kr/data/15028201/standard.do)
gives the length and green time of crossings in other cities. The line was fitted in December 2026 on the 14 cities
with at least 100 usable crossings (6-60 m, green of 7-150 s): 7,737 in all, each city counting the same. The official
rule, 7 s plus 1 s per metre, or up to 1.4 s per metre in protected zones, was used before. It made greens too long:

| Crossing | Real greens (5%, middle, 95%) | With the official rule | With the line |
| --- | --- | --- | --- |
| 12 m | 15, **20**, 35 s | 12, **22**, 34 s | 14, **21**, 35 s |
| 20 m | 20, **25**, 38 s | 19, **31**, 44 s | 18, **26**, 40 s |
| 32 m | 22, **33**, 44 s | 32, **46**, 60 s | 26, **33**, 47 s |

Fitted on 13 cities and tried on the one left out, the line described 12 of the 14 better than the rule.

### Neighbours

In Incheon, 56% of controllers numbered one after the other have the same evening cycle, 46% of those two apart and
40% of those three apart. The file has no positions, so the numbers stand for being neighbours. Pooling was tried on
579 groups of four consecutive controllers, with their real cycles and simulated departures, one to four per light:

| | Lights settled | Wrong among them |
| --- | --- | --- |
| Each light alone | 42.6% | 0.7% |
| Only settled neighbours help (before) | 48.4% | 0.8% |
| All neighbours pool their evidence | 49.4% | 0.7% |

It helps most when there are few logs: with exactly two departures per light, 35% are settled instead of 26%, and 1.9%
of them wrong instead of 2.9% (measured with 0.65). Between 0.45 and 0.7, 0.6 foresaw the real cycles best.

## How well it works

**On real logs** (22 crossings, two walks), before these changes and now:

| | Before | Now |
| --- | --- | --- |
| Two lights crossed twice each | 84% and 44% sure of 180 s, shown as "?" | 98% and 94%, shown |
| Greens of the four lights of a crossroads | 43, 28, 29, 34 s; the last ran into the first two | 32, 24, 23, 22 s; in turn |
| Next departure, as the app would have shown it | 2.4 s off, over 5 | 2.0 s off, over the same 5 |
| Next departure, once the cycle is known | 1.2 s off, over 5 | **1.0 s off, over 7** |

SignalGuru was 0.66 s off at fixed-time lights. The last row is the fair comparison, but it shows how regular departures
are more than how good the model is: nothing changed for the same five. With so few of them, and greens dated to a
whole second, these errors are only good to about 0.2 s.

**In simulation**, at 260 junctions with four phases, after walking round three times:

| | Shows green while red | Shows red while green | End of green |
| --- | --- | --- | --- |
| Before | 4.6 s per cycle | 1.9 s | 6.0 s off |
| Real green lengths | 1.9 s | 3.3 s | 4.4 s off |
| and greens in turn | **1.6 s** | 3.5 s | 4.3 s off |

Showing red for too long is the safe mistake, so this trade was made on purpose. If two greens do overlap, which breaks
the assumption, green is still shown while red for 1.4 s instead of 4.5 s. The simulated greens come from the cities the
line was fitted on, which flatters it: the cities left out, above, are the fair test. The scripts were not kept.

## Tried and left out

- **Narrower reaction delays.** Repeated departures at one light spread over about 1 s, not the 2.5 s assumed. Narrowing
  it hardly changed the cycles found or the errors above.
- **The paper's learning method for adaptive lights.** It needs a week of every phase of the intersection.
- **Cameras.** Steps already time departures about as well.
- **Advice on arrival** ("green when you get there"), the paper's main use. It waits until forecasts are checked.

## Measuring again after a walk

The estimation was measured while it was in the app, in Kotlin. It has moved to `cloud/src/estimator/`, with the same
results, but this measure has not been ported. To run it, check out commit `7cbe287`, the last one that has it. From
`data-logger/`, with a copy of the app's database. Both files are location data: keep them out of the repo.

```
python3 tools/estimate_cycles.py copy.sqlite --export /full/path/logs.txt
JINRO_CYCLE_LOGS=/full/path/logs.txt ./gradlew testDebugUnitTest --tests '*CycleEstimatorTest' --rerun
```

The test report, in `app/build/reports/tests/`, then lists the patterns (`CYCLE`), and how far each departure was from
what earlier logs announced (`CYCLE error`): `live` with the cycle known at the time, `known` with the one found in the
end. Compare before and after any change to the model, on the same logs.

## Still to check

- **No forecast has been compared with a real light.** `CYCLE error` compares departures with each other. If people take
  longer than 2 s to set off, every green starts earlier than shown, and these errors cannot tell.
- **No end of green has been seen.** Tapping red as it ends measures it, and overrules the estimate.
- **Lights that answer to pedestrians or traffic** do not follow a fixed plan. Pohang has about 20 of the latter.
- **Neighbours may also start together.** Two pairs of lights 100 to 150 m apart seem to turn green within 1 s of each
  other. If more walks confirm it, one would tell the timing of the other.
