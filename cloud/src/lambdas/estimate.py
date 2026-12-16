"""The job, run every night and by ``POST /estimate``: reads everyone's events, estimates the cycles, and stores them for ``GET /cycles``.

It starts over from all the events each time, so a change to the estimation applies to past events too.
"""

from __future__ import annotations

import hashlib
import json
import math
import os
import time
from typing import Callable, Iterable

from estimator import pattern_finder
from estimator.interpretation import observations
from estimator.model import METRES_PER_DEGREE, CyclePattern, Estimate, LightCycle, LightLogs

from .store import CrossingStore, CycleStore, DynamoStore

CONTRACT_VERSION = 1  # of the answer of GET /cycles. Raise it if a field changes its meaning or goes away.
ESTIMATOR_VERSION = 2  # raise it when the estimation changes, so that the next run does not skip
USUAL_LENGTH_M = 14.0  # for a crossing of unknown geometry. As USER_CROSSING_LENGTH_M in the app


def latest_assignments(events: Iterable[dict]) -> dict[str, list[dict]]:
    """Events by crossing. One the user moved to another crossing was stored twice: the last one counts."""
    latest: dict[str, dict] = {}
    for event in events:
        known = latest.get(event["eventId"])
        if known is None or event["receivedAt"] > known["receivedAt"]:
            latest[event["eventId"]] = event
    by_crossing: dict[str, list[dict]] = {}
    for event in latest.values():
        by_crossing.setdefault(event["crossingId"], []).append(event)
    return by_crossing


def estimate(by_crossing: dict[str, list[dict]], crossings: dict[str, dict]) -> dict[str, LightCycle]:
    """[crossings]: the known geometries, by crossing id. Lights without one are estimated each on its own."""
    located, found = [], {}
    for crossing_id, events in sorted(by_crossing.items()):
        crossing = crossings.get(crossing_id)
        if crossing is None:
            alone = LightLogs(crossing_id, 0.0, 0.0, USUAL_LENGTH_M, observations(events))
            found.update(pattern_finder.find([alone]))
        elif crossing["signal"] != "NONE" or any(e["kind"] == "tap" for e in events):
            # Where the map shows no signal, walking across proves nothing, but a tap does.
            located.append(_light(crossing_id, crossing, events))
    found.update(pattern_finder.find(located))
    return found


def _light(crossing_id: str, c: dict, events: list[dict]) -> LightLogs:
    latitude, longitude = (c["latA"] + c["latB"]) / 2, (c["lonA"] + c["lonB"]) / 2
    x = (c["lonB"] - c["lonA"]) * METRES_PER_DEGREE * math.cos(math.radians(latitude))
    y = (c["latB"] - c["latA"]) * METRES_PER_DEGREE
    return LightLogs(crossing_id, latitude, longitude, math.hypot(x, y), observations(events))


# --- The contract: the same names as LightCycle and CyclePattern in the app's CycleModel.kt ---

def to_json(cycle: LightCycle) -> dict:
    return {"lightId": cycle.light_id, "patterns": [_pattern(p) for p in cycle.patterns]}


def _pattern(p: CyclePattern) -> dict:
    def seconds(e: Estimate) -> dict:
        # margin: for the apps from before below and above
        return {"seconds": e.seconds, "margin": e.margin, "below": e.below, "above": e.above}

    return {
        "windows": [{"day": w.day.value, "from": w.start, "to": w.end} for w in p.windows],
        "cycleSeconds": p.cycle_seconds,
        "confidence": round(p.confidence, 6),
        "options": [{"seconds": o.seconds, "probability": round(o.probability, 6)} for o in p.options],
        "greenStart": seconds(p.green_start),
        "greenLength": seconds(p.green_length),
        "startSeen": p.start_seen,
        "greenMeasured": p.green_measured,
        "sameStartEveryDay": round(p.same_start_every_day, 6),
        "logs": p.logs,
        "days": p.days,
        "lastDay": p.last_day,
        "lastLogMs": p.last_log_ms,
        "nextGreen": p.next_green and {"lightIds": list(p.next_green.light_ids), "after": seconds(p.next_green.after)},
    }


def _fingerprint(by_crossing: dict[str, list[dict]], crossings: dict[str, dict]) -> str:
    """Changes whenever the result could."""
    ids = sorted((c, e["eventId"]) for c, events in by_crossing.items() for e in events)
    content = json.dumps([CONTRACT_VERSION, ESTIMATOR_VERSION, ids, crossings], sort_keys=True)
    return hashlib.sha256(content.encode()).hexdigest()


def run(events: DynamoStore, crossings: CrossingStore, cycles: CycleStore, now_ms: int) -> dict:
    by_crossing = latest_assignments(events.scan())
    known = crossings.get_many(by_crossing)
    fingerprint = _fingerprint(by_crossing, known)
    if fingerprint == cycles.fingerprint():
        return {"changed": False, "lights": len(by_crossing)}
    found = estimate(by_crossing, known)
    cycles.put({"version": CONTRACT_VERSION, "computedAt": now_ms, "cycles": [to_json(c) for c in found.values()]},
               fingerprint)
    return {"changed": True, "lights": len(found)}


def run_once(events: DynamoStore, crossings: CrossingStore, cycles: CycleStore, now_ms: Callable[[], int]) -> dict:
    """[run], unless the schedule and a phone, or two phones, ask for it at the same time."""
    started = now_ms()
    if not cycles.start_run(started):
        return {"alreadyRunning": True}
    try:
        result = run(events, crossings, cycles, started)
    except Exception:
        cycles.finish_run(started, now_ms(), {"failed": True})
        raise  # for the alarm
    cycles.finish_run(started, now_ms(), result)
    return result


def handler(event, context):
    import boto3

    resource = boto3.resource("dynamodb")
    result = run_once(DynamoStore(os.environ["EVENTS_TABLE"], resource),
                      CrossingStore(os.environ["CROSSINGS_TABLE"], resource),
                      CycleStore(os.environ["CYCLES_TABLE"], resource), lambda: int(time.time() * 1000))
    print(json.dumps(result))  # to CloudWatch
    return result
