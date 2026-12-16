"""What is stored, in DynamoDB (and the events in a dictionary, in tests).

- ``events``, keyed by (crossingId, eventId): what the phones sent
- ``crossings``, keyed by crossingId: where each crossing is, loaded by tools/load_crossings.py
- ``cycles``, two items: the last estimation, and the last run of the job. Written by estimate.py, read by the API
"""

from __future__ import annotations

import gzip
import json
from decimal import Decimal
from typing import Iterable, Iterator, Protocol

RUN_LIMIT_MS = 330_000  # a run without an end by then was cut off: the job's Timeout in template.yaml, and some


class Store(Protocol):
    def put_event(self, event: dict) -> bool:
        """False when this event id was already stored (a retried upload)."""


class MemoryStore:
    def __init__(self) -> None:
        self.events: dict[tuple[str, str], dict] = {}

    def put_event(self, event: dict) -> bool:
        key = (event["crossingId"], event["eventId"])
        if key in self.events:
            return False
        self.events[key] = dict(event)
        return True


def _to_dynamo(value):
    if isinstance(value, float):
        return Decimal(repr(value))  # DynamoDB has no float type
    if isinstance(value, dict):
        return {k: _to_dynamo(v) for k, v in value.items()}
    return value


def _from_dynamo(value):
    if isinstance(value, Decimal):
        return int(value) if value == value.to_integral_value() else float(value)
    if isinstance(value, dict):
        return {k: _from_dynamo(v) for k, v in value.items()}
    return value


class DynamoStore:
    def __init__(self, events_table: str, resource=None) -> None:
        import boto3  # imported here so that the tests of the API do not need it

        self._table = (resource or boto3.resource("dynamodb")).Table(events_table)

    def put_event(self, event: dict) -> bool:
        from botocore.exceptions import ClientError

        try:
            self._table.put_item(Item=_to_dynamo(event), ConditionExpression="attribute_not_exists(eventId)")
            return True
        except ClientError as e:
            if e.response["Error"]["Code"] == "ConditionalCheckFailedException":
                return False
            raise

    def events_for(self, crossing_id: str) -> list[dict]:
        from boto3.dynamodb.conditions import Key

        out: list[dict] = []
        kwargs = {"KeyConditionExpression": Key("crossingId").eq(crossing_id)}
        while True:
            page = self._table.query(**kwargs)
            out += [_from_dynamo(i) for i in page["Items"]]
            if "LastEvaluatedKey" not in page:
                return out
            kwargs["ExclusiveStartKey"] = page["LastEvaluatedKey"]

    def scan(self, device_id: str | None = None) -> Iterator[dict]:
        """Every event, or those of one device. A full scan: fine for a student-sized table."""
        from boto3.dynamodb.conditions import Attr

        kwargs = {"FilterExpression": Attr("deviceId").eq(device_id)} if device_id else {}
        while True:
            page = self._table.scan(**kwargs)
            yield from (_from_dynamo(i) for i in page["Items"])
            if "LastEvaluatedKey" not in page:
                return
            kwargs["ExclusiveStartKey"] = page["LastEvaluatedKey"]

    def delete_event(self, event: dict) -> None:
        self._table.delete_item(Key={"crossingId": event["crossingId"], "eventId": event["eventId"]})


class CrossingStore:
    def __init__(self, crossings_table: str, resource) -> None:
        self._table = resource.Table(crossings_table)

    def get_many(self, crossing_ids: Iterable[str]) -> dict[str, dict]:
        """The known ones, by id."""
        items = (self._table.get_item(Key={"crossingId": i}).get("Item") for i in sorted(crossing_ids))
        return {item["crossingId"]: {k: float(v) if isinstance(v, Decimal) else v for k, v in item.items()}
                for item in items if item}

    def put_many(self, crossings: Iterable[dict]) -> None:
        with self._table.batch_writer() as batch:
            for crossing in crossings:
                batch.put_item(Item=_to_dynamo(crossing))


class CycleStore:
    """The estimation is one compressed item, so that phones never see half of an estimation. DynamoDB allows it 400 KB."""

    _KEY = {"id": "latest"}
    _RUN = {"id": "run"}

    def __init__(self, cycles_table: str, resource) -> None:
        self._table = resource.Table(cycles_table)

    def put(self, document: dict, fingerprint: str) -> None:
        body = gzip.compress(json.dumps(document).encode())
        self._table.put_item(Item={**self._KEY, "body": body, "fingerprint": fingerprint})

    def get(self) -> dict | None:
        """None until the first estimation."""
        item = self._table.get_item(Key=self._KEY).get("Item")
        return json.loads(gzip.decompress(bytes(item["body"]))) if item else None

    def fingerprint(self) -> str | None:
        """Of what the last estimation was made from."""
        item = self._table.get_item(Key=self._KEY, ProjectionExpression="fingerprint").get("Item")
        return item["fingerprint"] if item else None

    # --- The last run of the job, so that a phone that asked for one knows when it is over ---

    def start_run(self, now_ms: int) -> bool:
        """False if another run is in progress."""
        from botocore.exceptions import ClientError

        try:
            self._table.put_item(
                Item={**self._RUN, "startedAt": now_ms},
                ConditionExpression="attribute_not_exists(id) OR attribute_exists(finishedAt) OR startedAt < :dead",
                ExpressionAttributeValues={":dead": now_ms - RUN_LIMIT_MS})
            return True
        except ClientError as e:
            if e.response["Error"]["Code"] == "ConditionalCheckFailedException":
                return False
            raise

    def finish_run(self, started_at: int, now_ms: int, result: dict) -> None:
        self._table.put_item(Item={**self._RUN, "startedAt": started_at, "finishedAt": now_ms, **result})

    def last_run(self) -> dict | None:
        """{startedAt, finishedAt, changed, lights}, or {.., failed}. No finishedAt: in progress, or cut off."""
        item = self._table.get_item(Key=self._RUN).get("Item")
        return {k: int(v) if isinstance(v, Decimal) else v for k, v in item.items() if k != "id"} if item else None
