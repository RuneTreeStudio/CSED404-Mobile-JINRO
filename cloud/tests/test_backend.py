import json

import pytest

from lambdas.api import MAX_BATCH, Api
from lambdas.store import MemoryStore

NOW = 1_800_000_000_000  # an arbitrary "now", in ms
KEY = "secret"


def api_for(store, now=NOW):
    return Api(store, KEY, now_ms=lambda: now)


def call(api, method, path, body=None, key=KEY):
    event = {"requestContext": {"http": {"method": method}}, "rawPath": path, "headers": {"X-Api-Key": key},
             "body": json.dumps(body) if body is not None else None}
    reply = api.handle(event)
    return reply["statusCode"], json.loads(reply["body"])


def tap(t_ms=NOW - 1000, **kw):
    return {"kind": "tap", "eventId": f"p:tap:{t_ms}", "crossingId": "osm:way/1",
            "datetime": t_ms, "isRed": True, "counter": 12, **kw}


def walk(t_ms=NOW - 5000, **kw):
    return {"kind": "inferred", "eventId": f"p:inferred:{t_ms}", "crossingId": "osm:node/2", "direction": "A_TO_B",
            "datetime": t_ms, "endDatetime": t_ms + 9000, "waitMs": 14000, "confidence": 0.8, **kw}


def post(api, events, sent_at=NOW, device="p"):
    return call(api, "POST", "/events", {"deviceId": device, "sentAt": sent_at, "events": events})


def test_wrong_key_unknown_route_and_health():
    api = api_for(MemoryStore())
    assert call(api, "GET", "/health", key="nope")[0] == 401
    assert call(api, "GET", "/nothing")[0] == 404
    assert call(api, "GET", "/health") == (200, {"ok": True, "serverTime": NOW})


def test_both_kinds_are_stored_with_server_fields_and_without_extras():
    store = MemoryStore()
    code, body = post(api_for(store), [tap(), walk(), {**tap(NOW - 2000), "latitude": 36.0, "orientation": 12}])
    assert (code, body["accepted"], body["duplicates"], body["rejected"]) == (200, 3, 0, [])
    stored = store.events[("osm:way/1", f"p:tap:{NOW - 2000}")]
    assert "latitude" not in stored and "orientation" not in stored  # unknown fields are never kept
    assert stored["deviceId"] == "p" and stored["receivedAt"] == NOW and stored["expiresAt"] > NOW // 1000
    assert store.events[("osm:node/2", f"p:inferred:{NOW - 5000}")]["waitMs"] == 14000


def test_resending_is_harmless():
    store = MemoryStore()
    api = api_for(store)
    post(api, [tap()])
    code, body = post(api, [tap()])
    assert (code, body["accepted"], body["duplicates"]) == (200, 0, 1)
    assert len(store.events) == 1


@pytest.mark.parametrize("bad", [
    {"kind": "tap", "eventId": "x", "crossingId": "nope", "datetime": NOW - 1, "isRed": True},
    {"kind": "tap", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW - 1, "isRed": "yes"},
    {"kind": "tap", "eventId": "x", "crossingId": "osm:way/1", "datetime": 5, "isRed": True},
    {"kind": "tap", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW + 10**9, "isRed": True},
    {"kind": "tap", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW - 1, "isRed": True, "counter": -3},
    {"kind": "tap", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW - 1, "isRed": True, "direction": "UP"},
    {"kind": "inferred", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW - 1, "waitMs": 5000},
    {"kind": "inferred", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW - 1, "endDatetime": NOW - 5,
     "waitMs": 5, "confidence": 0.5},
    {"kind": "other", "eventId": "x", "crossingId": "osm:way/1", "datetime": NOW - 1},
    "not even an object",
])
def test_off_contract_events_are_rejected_one_by_one(bad):
    store = MemoryStore()
    code, body = post(api_for(store), [bad, tap()])
    assert code == 200 and body["accepted"] == 1 and len(body["rejected"]) == 1
    assert len(store.events) == 1


def test_a_user_added_crossing_is_accepted():
    cid = "local:123e4567-e89b-12d3-a456-426614174000"
    assert post(api_for(MemoryStore()), [tap(crossingId=cid)])[1]["accepted"] == 1


def test_clock_skew_batch_size_and_malformed_bodies():
    api = api_for(MemoryStore())
    code, body = post(api, [tap()], sent_at=NOW - 60_000)
    assert code == 422 and body["error"] == "clock_skew" and body["skewMs"] == 60_000
    assert post(api, [tap(NOW - i) for i in range(MAX_BATCH + 1)])[0] == 413
    assert post(api, [tap(NOW - i) for i in range(MAX_BATCH)])[0] == 200
    bad_body = {"requestContext": {"http": {"method": "POST"}}, "rawPath": "/events",
                "headers": {"x-api-key": KEY}, "body": "not json"}
    assert api.handle(bad_body)["statusCode"] == 400
    assert call(api, "POST", "/events", {"deviceId": "", "sentAt": NOW, "events": []})[0] == 400
