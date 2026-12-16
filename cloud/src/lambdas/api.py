"""The only door the phones use: a Lambda function URL.

    POST /events   {deviceId, sentAt, events: [...]}  -> {accepted, duplicates, rejected: [...]}
    GET  /cycles                                      -> {version, computedAt, cycles: [...]}  (see estimate.py)
    GET  /cycles/latest                               -> {computedAt, lights, run}     (is there anything newer?)
    POST /estimate                                    -> {started, since}              (run the job now)
    GET  /health                                      -> {ok: true, serverTime}   (to check a deployment)

The phones carry a shared key (header ``x-api-key``). It stops casual abuse of a student project,
not a determined attacker: anyone can pull it out of the APK. The table holds nothing but
pseudonymous crossing events (a random device id, no coordinates), and nothing here reads a location.
"""

from __future__ import annotations

import hmac
import json
import os
import re
import time
from typing import Callable

from .store import RUN_LIMIT_MS, CycleStore, Store

MAX_BATCH = 100
MAX_SKEW_MS = 30_000  # a phone clock further off than this would shift every onset it reports
KEEP_DAYS = 60
MIN_REST_MS = 60_000  # between two estimations asked by phones
MIN_DATETIME_MS = 1_577_836_800_000  # 2020-01-01
CROSSING_ID = re.compile(r"^(osm:(way|node)/\d+|local:[0-9a-fA-F-]{36})$")
DIRECTIONS = {"A_TO_B", "B_TO_A"}


def _int(v, lo, hi):
    if isinstance(v, bool) or not isinstance(v, int) or not lo <= v <= hi:
        raise ValueError
    return v


def _number(v, lo, hi):
    if isinstance(v, bool) or not isinstance(v, (int, float)) or not lo <= v <= hi:
        raise ValueError
    return float(v)


def validate_event(raw: dict, device_id: str, now_ms: int) -> dict:
    """The event as it will be stored. Raises ValueError for anything off-contract."""
    if not isinstance(raw, dict):
        raise ValueError
    kind = raw.get("kind")
    if kind not in ("tap", "inferred"):
        raise ValueError("kind")
    event_id = raw.get("eventId")
    if not isinstance(event_id, str) or not 1 <= len(event_id) <= 120:
        raise ValueError("eventId")
    crossing = raw.get("crossingId")
    if not isinstance(crossing, str) or not CROSSING_ID.match(crossing):
        raise ValueError("crossingId")
    when = _int(raw.get("datetime"), MIN_DATETIME_MS, now_ms + 86_400_000)
    out = {"eventId": event_id, "kind": kind, "crossingId": crossing, "datetime": when,
           "deviceId": device_id, "receivedAt": now_ms, "expiresAt": when // 1000 + KEEP_DAYS * 86400}
    direction = raw.get("direction")
    if direction is not None:
        if direction not in DIRECTIONS:
            raise ValueError("direction")
        out["direction"] = direction
    if kind == "tap":
        if not isinstance(raw.get("isRed"), bool):
            raise ValueError("isRed")
        out["isRed"] = raw["isRed"]
        if raw.get("counter") is not None:
            out["counter"] = _int(raw["counter"], 0, 999)
        for key in ("matchConfidence",):
            if raw.get(key) is not None:
                out[key] = _number(raw[key], 0, 1)
        if raw.get("accuracyM") is not None:
            out["accuracyM"] = _number(raw["accuracyM"], 0, 100_000)
    else:
        out["waitMs"] = _int(raw.get("waitMs"), 0, 3_600_000)
        out["endDatetime"] = _int(raw.get("endDatetime"), when, when + 3_600_000)
        out["confidence"] = _number(raw.get("confidence"), 0, 1)
    return out


class Api:
    def __init__(self, store: Store, api_key: str, now_ms: Callable[[], int] | None = None,
                 cycles: CycleStore | None = None, start_job: Callable[[], None] | None = None) -> None:
        self.store = store
        self.cycles = cycles
        self.start_job = start_job
        self.api_key = api_key
        self.now_ms = now_ms or (lambda: int(time.time() * 1000))

    def handle(self, event: dict) -> dict:
        http = event.get("requestContext", {}).get("http", {})
        method, path = http.get("method", ""), event.get("rawPath", "")
        headers = {k.lower(): v for k, v in (event.get("headers") or {}).items()}
        if not hmac.compare_digest(headers.get("x-api-key", ""), self.api_key):
            return _reply(401, {"error": "unauthorized"})
        if method == "POST" and path == "/events":
            return self._post_events(event)
        if method == "GET" and path == "/cycles" and self.cycles:
            # Every light at once: which ones a phone is interested in would say where it is.
            return _reply(200, self.cycles.get() or {"version": 1, "computedAt": None, "cycles": []})
        if method == "GET" and path == "/cycles/latest" and self.cycles:
            latest = self.cycles.get() or {"computedAt": None, "cycles": []}
            return _reply(200, {"computedAt": latest["computedAt"], "lights": len(latest["cycles"]),
                                "run": self.cycles.last_run()})
        if method == "POST" and path == "/estimate" and self.cycles and self.start_job:
            return self._start_estimation()
        if method == "GET" and path == "/health":
            return _reply(200, {"ok": True, "serverTime": self.now_ms()})
        return _reply(404, {"error": "not_found"})

    def _start_estimation(self) -> dict:
        """Does not wait: a run can outlast this call. It is over once ``run.finishedAt`` reaches ``since``."""
        now = self.now_ms()
        run = self.cycles.last_run()
        if run:
            end = run.get("finishedAt", run["startedAt"] + RUN_LIMIT_MS)
            if "finishedAt" not in run and now < end:
                return _reply(202, {"started": False, "since": now})  # the one in progress will do
            # Anyone with the app can call this. Resting ten times as long as the last run bounds the bill.
            wait = end + max(MIN_REST_MS, 10 * (end - run["startedAt"])) - now
            if wait > 0:
                return _reply(429, {"error": "too_soon", "retryAfterMs": wait})
        self.start_job()
        return _reply(202, {"started": True, "since": now})

    def _post_events(self, event: dict) -> dict:
        try:
            body = json.loads(event.get("body") or "")
            device_id = body["deviceId"]
            sent_at = _int(body["sentAt"], 0, 10**14)
            raw_events = body["events"]
            if not isinstance(device_id, str) or not 1 <= len(device_id) <= 64:
                raise ValueError
            if not isinstance(raw_events, list):
                raise ValueError
        except (ValueError, KeyError, TypeError):
            return _reply(400, {"error": "bad_request"})
        if len(raw_events) > MAX_BATCH:
            return _reply(413, {"error": "batch_too_large", "max": MAX_BATCH})

        now = self.now_ms()
        skew = now - sent_at
        if abs(skew) > MAX_SKEW_MS:
            return _reply(422, {"error": "clock_skew", "skewMs": skew})

        accepted, duplicates, rejected = 0, 0, []
        for raw in raw_events:
            try:
                item = validate_event(raw, device_id, now)
            except ValueError as e:
                rejected.append({"eventId": raw.get("eventId") if isinstance(raw, dict) else None,
                                 "reason": str(e) or "invalid"})
                continue
            if self.store.put_event(item):
                accepted += 1
            else:
                duplicates += 1
        return _reply(200, {"accepted": accepted, "duplicates": duplicates, "rejected": rejected})


def _reply(status: int, body: dict) -> dict:
    return {"statusCode": status, "headers": {"content-type": "application/json"}, "body": json.dumps(body)}


_api: Api | None = None


def handler(event, context):
    global _api
    if _api is None:
        import boto3

        from .store import DynamoStore

        resource = boto3.resource("dynamodb")
        _api = Api(DynamoStore(os.environ["EVENTS_TABLE"], resource), os.environ["API_KEY"],
                   cycles=CycleStore(os.environ["CYCLES_TABLE"], resource),
                   start_job=lambda: boto3.client("lambda").invoke(
                       FunctionName=os.environ["ESTIMATE_FUNCTION"], InvocationType="Event"))
    return _api.handle(event)
