"""Where events live: DynamoDB in the cloud, a dictionary in tests.

One table, ``events``, keyed by (crossingId, eventId). Nothing else is stored in this phase: the
estimation that will read these events is developed separately.
"""

from __future__ import annotations

from decimal import Decimal
from typing import Iterator, Protocol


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
