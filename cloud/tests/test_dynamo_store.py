"""The DynamoDB store against a simulated DynamoDB, with the table of template.yaml."""

import boto3
import pytest
from moto import mock_aws

from delete_device import erase
from lambdas.api import Api
from lambdas.store import DynamoStore


@pytest.fixture
def store():
    with mock_aws():
        ddb = boto3.resource("dynamodb", region_name="ap-northeast-2")
        ddb.create_table(
            TableName="events",
            AttributeDefinitions=[{"AttributeName": "crossingId", "AttributeType": "S"},
                                  {"AttributeName": "eventId", "AttributeType": "S"}],
            KeySchema=[{"AttributeName": "crossingId", "KeyType": "HASH"},
                       {"AttributeName": "eventId", "KeyType": "RANGE"}],
            BillingMode="PAY_PER_REQUEST")
        yield DynamoStore("events", resource=ddb)


def event(i, crossing="osm:way/1", device="d1"):
    return {"crossingId": crossing, "eventId": f"e{i}", "kind": "tap", "datetime": 1_800_000_000_000 + i,
            "isRed": True, "counter": 10, "matchConfidence": 0.75, "deviceId": device}


def test_events_are_idempotent_and_read_back_per_crossing(store):
    assert store.put_event(event(1)) is True
    assert store.put_event(event(1)) is False
    store.put_event(event(2))
    store.put_event(event(3, crossing="osm:way/2"))
    got = store.events_for("osm:way/1")
    assert sorted(e["eventId"] for e in got) == ["e1", "e2"]
    assert got[0]["counter"] == 10 and got[0]["matchConfidence"] == 0.75 and isinstance(got[0]["datetime"], int)


def test_many_events_are_read_across_pages(store):
    for i in range(300):
        store.put_event({**event(i), "payload": "x" * 5000})  # ~1.5 MB: more than one page
    assert len(store.events_for("osm:way/1")) == 300
    assert len(list(store.scan())) == 300


def test_the_api_works_on_top_of_dynamodb(store):
    now = 1_800_000_000_000
    api = Api(store, "k", now_ms=lambda: now)
    body = {"deviceId": "d9", "sentAt": now, "events": [
        {"kind": "tap", "eventId": "d9:tap:1", "crossingId": "osm:way/7", "datetime": now - 5, "isRed": False,
         "counter": 7, "matchConfidence": 0.9, "accuracyM": 12.5}]}
    import json
    reply = api.handle({"requestContext": {"http": {"method": "POST"}}, "rawPath": "/events",
                        "headers": {"x-api-key": "k"}, "body": json.dumps(body)})
    assert json.loads(reply["body"])["accepted"] == 1
    (stored,) = store.events_for("osm:way/7")
    assert stored["accuracyM"] == 12.5 and stored["isRed"] is False and stored["expiresAt"] > now // 1000


def test_erasing_a_device_dry_run_then_for_real(store):
    for i in range(5):
        store.put_event(event(i, device="mine"))
    for i in range(5, 8):
        store.put_event(event(i, device="other"))
    assert erase(store, "mine", really=False) == 5
    assert len(list(store.scan())) == 8  # a dry run deletes nothing
    assert erase(store, "mine", really=True) == 5
    left = list(store.scan())
    assert len(left) == 3 and {e["deviceId"] for e in left} == {"other"}
