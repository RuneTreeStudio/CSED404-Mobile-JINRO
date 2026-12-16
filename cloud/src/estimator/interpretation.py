"""From the raw events of every phone to the logs the estimator reads. As LightLog.kt, for several people."""

from collections import defaultdict
from typing import Iterable

from .model import Green, Observation, Seen, SetOff

CHANGE_WITHIN_MS = 240_000  # two colours tapped this close frame a change
MAX_RED_WAIT_MS = 200_000  # longer than any red light: not waiting for the light


def observations(events: Iterable[dict]) -> tuple[Observation, ...]:
    """What the events of one light (as stored, see cloud/README.md) say about it, oldest first.

    The observations of all the phones are put together, but each phone is interpreted on its own: a tap
    that differs from the one before shows a change only if the same person made both. Someone else's may
    come at any moment of the green, which would make it look like it started later than it did.
    """
    by_device = defaultdict(list)
    for event in events:
        by_device[event["deviceId"]].append(event)
    found = [o for own in by_device.values() for o in _of_one_phone(own)]
    return tuple(sorted(found, key=lambda o: o.at_ms))


def _of_one_phone(events: list[dict]) -> Iterable[Observation]:
    taps = sorted((e for e in events if e["kind"] == "tap"), key=lambda e: e["datetime"])
    before = None
    for tap in taps:
        changed = (before is not None and before["isRed"] != tap["isRed"]
                   and tap["datetime"] - before["datetime"] <= CHANGE_WITHIN_MS)
        yield Seen(tap["datetime"], tap["isRed"], tap.get("counter"), changed)
        before = tap

    # What the user tapped is certain, so it overrules what their walk suggests.
    for walk in (e for e in events if e["kind"] == "inferred"):
        start, waited = walk["datetime"], walk["waitMs"]
        if any(t["isRed"] and start < t["datetime"] <= walk["endDatetime"] for t in taps):
            continue  # crossed on red
        saw_green = any(not t["isRed"] and start - waited <= t["datetime"] < start for t in taps)
        if 0 < waited <= MAX_RED_WAIT_MS and not saw_green:
            yield SetOff(start, start - waited)
        else:
            yield Green(start)
