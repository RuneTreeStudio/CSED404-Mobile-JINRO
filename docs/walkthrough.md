# Walkthrough: one walk and one run at a POSTECH crossroads

This follows the app screen by screen: a walk up to a crossroads, the lights logged there, then a run recorded,
kept as a habit route and run again, and a route planned. How each part works and why is in the [README](../README.md)
and in [Design choices](design-choices.md). The screenshots were taken with the app in French (it is in English unless French is chosen in the settings); its labels are quoted in *italics* as they appear there.

**How these screens were made.** The app ran in the Android emulator, on the night of 20 to 21 December 2026, from
00:06 to 00:37. The walk and the run were simulated: a script gave the phone one position a second, at 1.8 m/s for the
walk and 2.6 m/s for the run, and waited at the kerbs as a pedestrian would. The cycles are real: those the cloud had
estimated from everyone's logs, downloaded on 20 December. The build had no cloud, so nothing simulated was sent.
The emulator has no steps to feel, so motion came from GPS speed alone. Detecting a crossing from the steps, in a
pocket or between tall buildings, is not shown here.

**The place.** 낙원교차로, where 지곡로 meets 청암로 at the edge of POSTECH. Its four crossings have a light, and their
cycle is settled: 120 s, the greens taking turns. The cycle was measured on Sunday evenings and weekday evenings; the app
assumes a light keeps one plan at all hours until its logs say otherwise. The other lights along 지곡로 have no settled
cycle yet. Lights get their number in the order they are first logged on the phone: here,
*Feu n° 1* crosses 청암로 on the west side (30 m), and *Feu n° 2* crosses 지곡로 on the north side (18 m).

## 1. Start a session

<img src="screenshots/start.png" width="270" alt="The Suivi tab before a session: a map of Pohang with coloured light markers, a panel about battery restrictions and a Démarrer le suivi button">

*Suivi* shows the lights whose cycle is known, over the whole city. Each marker is red or green with the seconds left,
and its ring empties as they run out. Grey markers with "?" are lights whose cycle is not sure enough to count down.

*Démarrer le suivi* starts a session in a foreground service, so it goes on with the screen off. Samsung phones still
freeze the app about 2 minutes after the screen goes off, so the panel above asks to lift the battery restriction.

## 2. Walk up to the crossroads

<img src="screenshots/approach.png" width="270" alt="Walking north on 지곡로: the pill reads À 106 m, dans 59 s, Vers NO, 28 m à droite; the crossing ahead is orange on the map">

The pill at the top says what the session is about, alternating with its detail every 4 seconds. Its second line always
shows GPS and the heading. Here, 106 m from the crossroads: the crossing ahead is the one going north-west, 28 m to the
right of the walk, reached in 59 s at the current pace. It is drawn in orange. The cone around the position is the
heading, here from the GPS course (340°).

## 3. Two crossings start at the same corner

<img src="screenshots/ambiguous.png" width="270" alt="At the south-west corner: Lequel ? Touchez-le ici ou sur la carte, with two crossings in purple and a panel À quel passage êtes-vous ? offering 1 · Vers NO, en face and 2 · Vers E, 2 m à gauche">

The south-west corner is the kerb of two crossings: one across 청암로 to the north-west, one across 지곡로 to the east.
Neither scores clearly above the other, so the app asks instead of guessing: a log at the wrong light would spoil its
cycle. The user taps a button or the crossing on the map. The choice holds until they walk away. Here the answer is
*1 · Vers NO, en face*.

## 4. Log a light by hand

| The + over the map | After a tap | A countdown typed |
| --- | --- | --- |
| <img src="screenshots/entry-menu.png" width="250" alt="The + opened on two labelled choices: Ajouter un feu manquant and Noter un feu rouge ou vert; the pill reads Au passage piéton : notez le feu"> | <img src="screenshots/entry-check.png" width="250" alt="Rouge enregistré · Feu n° 1, with Changer and C'est le bon; the crossing blinks in blue on the map"> | <img src="screenshots/keypad.png" width="250" alt="The keypad with 19 typed, above the FEU VERT and FEU ROUGE buttons"> |

The + opens on two choices, each saying what it does: note a red or green light, or add a light the map lacks.

At the corner the light was red: *FEU ROUGE*, without a number. The log becomes *Feu n° 1*. Its crossing blinks in blue for
10 seconds. *Changer* moves the log to another crossing within 60 m. The time of the log does not change, as it matters
more than the crossing.

At the next crossing, the user saw the green start and typed the countdown shown by the light, then *FEU VERT*. The log
is dated to the first digit typed, not to the button.

## 5. A green worked out from the walk

The user waited 86 s at the corner, then crossed 2 s after the green the cycle foresaw. Nobody tapped anything for
that: the app saw the wait at the kerb, then the walk to the other side, and logged a red turning green at the moment
they set off.

| The light in the list | Its cycle on the map |
| --- | --- |
| <img src="screenshots/light-card.png" width="270" alt="Feu n° 1 in the list: the pattern seen on Sundays 19:02–19:35 and weekdays, 6 logs, a 120 s cycle with 31 s ± 14 of green; under it, a Rouge → Vert marked Déduit, attente 86 s, and a Rouge marked Saisi"> | <img src="screenshots/cycle-panel.png" width="270" alt="The cycle panel of Feu n° 1: a chart with the red of about 89 s and the green of about 31 s, hatched margins, a cursor for now, the two logs of this phone on one row, and the start of n° 2"> |

*Réglages* › *Liste des feux* keeps every state of every light. The tapped red is marked *Saisi*. The inferred one is
marked *Déduit*, with the wait and the time the user was still crossing on green. Above them is the cycle the cloud
estimated from everyone's logs: when it was seen, from how many logs (6), and its length.

Touching the marker of a light shows its cycle. The chart folds this phone's logs onto one cycle, one row per visit: the
red tapped during the wait, then the departure at the start of the green. The triangle is now. The hatching is where a
change is uncertain. Nobody has seen this green end yet, so its end comes from the width of the road and from *n° 2*,
the next light of the crossroads, whose green starts after. While a light is open, the message at the top of the map
says that these are estimates, and that the user must look at the light.

## 6. Add a light the map lacks

<img src="screenshots/add-light.png" width="270" alt="Placez le passage: a new crossing drawn from the user's position, with a handle at each end, and Valider / Annuler">

*Ajouter un feu manquant* first asks to tap the crossing on the map. If it is not there, *Créer un passage ici* draws one
from the user's position and heading. They drag its two ends, one on each kerb, then *Valider*. (Cancelled here: the
crossing exists.)

## 7. Record a run

| *Parcours* | During the run | At the end |
| --- | --- | --- |
| <img src="screenshots/runs-home.png" width="250" alt="The Parcours tab: a panel Parcours habituels with Boucle POSTECH, 1,2 km, and the buttons Enregistrer un parcours and Planifier un parcours on the map"> | <img src="screenshots/run-recording.png" width="250" alt="Recording: the path in orange on the map, and a panel with 0,67 km, 4:23, 6:35 /km, Pause and Terminer; a red dot on the Parcours tab"> | <img src="screenshots/run-save.png" width="250" alt="Course terminée, 1,2 km · 7:57 · 6:38 /km, a name field with Boucle POSTECH, and Enregistrer comme parcours habituel"> |

*Parcours* starts with recording, as a sports tracker does. During the run the path is drawn in orange, with the
distance, the time and the average pace, and a red dot on the tab. GPS stays at one position a second, screen off
too. The run can be paused.

The loop here goes 1.2 km around the crossroads, crossing the west and east lights, both settled, and three lights
without a settled cycle. Once finished, it is kept under a name as a habit route.

## 8. Run the habit route again

| The route kept | Ready to leave | On the way |
| --- | --- | --- |
| <img src="screenshots/habit-route.png" width="250" alt="Boucle POSTECH shown whole on the map: 1,2 km · 5 feux · 21 déc., with Courir ce parcours, Renommer and Supprimer"> | <img src="screenshots/habit-follow.png" width="250" alt="Départ dans 14 s, reste 1,2 km, environ 11 min; on the map, 0 s · 54 s at the crossroads and ? at the other lights"> | <img src="screenshots/habit-running.png" width="250" alt="Feu dans 135 m · attente prévue 1 min 10 s; reste 789 m, environ 8 min · allure 6:24 /km; the part already run is grey"> |

The route is shown whole, with the lights found along it: five, from where the line goes from one side of a road to
the other at a crossing with a light. *Courir ce parcours* follows the line as it was run. It is never planned again.

Before leaving, a banner over the map counts down to the best moment to leave within the next minute, with the first
light and the wait expected there for that departure. The map then leans back, as seen from behind the runner, and turns
where the route goes. The lights ahead stand as pins showing what they do now, red or green with the seconds left;
the other lights shrink to dots. During the run, the banner gives the next light, its distance and the wait expected
when the runner gets there. The card at the bottom gives the minutes left, the time of arrival and the distance, over a
strip of the whole route with the wait expected at each light, "?" where the cycle is unknown. After a minute or so the
waits use the runner's own pace instead of the chosen one; they are taken again every 5 s, so that they do not jump with
GPS. *Pause* stops following, for a drink say, and *Reprendre* times the rest of the route again, with a new countdown.
The arrow button puts the map flat, north up, and back. The part already run turns grey.

(The screenshots of this section still show the previous screen, with the waits written on the map.)

## 9. Plan a route

| One way | There and back | *Partir* |
| --- | --- | --- |
| <img src="screenshots/plan-route.png" width="250" alt="A route north on 지곡로 to the point 1: 810 m · 6 min, dont 1 min 35 s d'attente; 2 feux, dont 1 de cycle inconnu; 40 s at the crossroads and ? further north"> | <img src="screenshots/plan-loop.png" width="250" alt="Revenir au départ on: 1,5 km · 11 min, dont 2 min 16 s d'attente; 4 feux, dont 2 de cycle inconnu; 26 s · 0 s at the crossroads"> | <img src="screenshots/plan-depart.png" width="250" alt="Départ dans 5 s, reste 1,5 km, environ 11 min; the route close up with 0 s at the two lights of the crossroads"> |

*Planifier un parcours* asks where to run. The user taps the map to place the arrival, and again for points to go
through. The route is the one that waits the least for the chosen pace and the departure time, without a long detour.
It shows the wait expected at each light, and "?" where the cycle is unknown. For those, an average wait is counted,
and the panel says so. *Revenir au départ* turns it into a loop.

*Partir* plans it again for leaving now, and counts down to the best moment to leave. Here, leaving in 5 s reaches both
lights of the crossroads on green. The run is then followed as in section 8. It is planned again if the
runner leaves it, leaves more than 5 s early or late, or runs at a pace more than 10% off.

## Not shown here

- Detecting a crossing from the steps, in a pocket or where GPS is poor (README, part 1.4).
- Nothing inferred in a vehicle, and *En véhicule* above 7 m/s.
- The exchanges with the cloud in *Réglages*: this build had none (see [cloud/README.md](../cloud/README.md)).
- Turning the map to where the user faces, with the compass button.
