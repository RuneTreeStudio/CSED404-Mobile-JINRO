"""The job and GET /cycles, against a simulated DynamoDB."""

import json
import re

import boto3
import pytest
import yaml
from moto import mock_aws

from lambdas import estimate
from lambdas.api import Api
from lambdas.store import RUN_LIMIT_MS, CrossingStore, CycleStore, DynamoStore
from load_crossings import APP_FILE, read
from conftest import ROOT
from test_estimator import SimulatedLight, at
from estimator.model import SetOff

NOW = at(7, 4)
LOCAL = "local:123e4567-e89b-12d3-a456-426614174000"


def template():
    class Loader(yaml.SafeLoader):
        pass
    Loader.add_multi_constructor("!", lambda loader, suffix, node: f"{suffix} {node.value}")
    return yaml.load((ROOT / "template.yaml").read_text(encoding="utf-8"), Loader)


@pytest.fixture
def stores():
    """The three tables, with the keys of template.yaml."""
    with mock_aws():
        ddb = boto3.resource("dynamodb", region_name="ap-northeast-2")
        for name in ("Events", "Crossings", "Cycles"):
            table = template()["Resources"][f"{name}Table"]["Properties"]
            ddb.create_table(TableName=name, KeySchema=table["KeySchema"],
                             AttributeDefinitions=table["AttributeDefinitions"], BillingMode="PAY_PER_REQUEST")
        yield DynamoStore("Events", ddb), CrossingStore("Crossings", ddb), CycleStore("Cycles", ddb)


def crossing(id_, north=0.0, signal="TAGGED"):
    """18 m long, [north] metres from the others."""
    lat = 36.0145 + north / 111_320
    return {"crossingId": id_, "latA": lat, "lonA": 129.3255, "latB": lat + 18 / 111_320, "lonB": 129.3255,
            "signal": signal, "geometry": "MAPPED"}


def stored(observation, crossing_id, device):
    """As the API stores the crossing of someone."""
    waited = observation.at_ms - observation.since_ms if isinstance(observation, SetOff) else 0
    return {"eventId": f"{device}:inferred:{observation.at_ms}", "kind": "inferred", "crossingId": crossing_id,
            "deviceId": device, "receivedAt": NOW, "datetime": observation.at_ms,
            "endDatetime": observation.at_ms + 9_000, "waitMs": waited, "confidence": 0.8}


def send(events, crossing_id, light, devices="abc"):
    for i, observation in enumerate(light.visit(6, 19)):
        events.put_event(stored(observation, crossing_id, devices[i % len(devices)]))


def get_cycles(cycles, key="k"):
    reply = Api(None, "k", cycles=cycles).handle(
        {"requestContext": {"http": {"method": "GET"}}, "rawPath": "/cycles", "headers": {"x-api-key": key}})
    return reply["statusCode"], json.loads(reply["body"])


def test_the_logs_of_several_phones_give_the_cycle_the_app_downloads(stores):
    events, crossings, cycles = stores
    assert get_cycles(cycles) == (200, {"version": 1, "computedAt": None, "cycles": []})
    assert get_cycles(cycles, key="nope")[0] == 401

    crossings.put_many([crossing("osm:way/1")])
    send(events, "osm:way/1", SimulatedLight(120, 14, 28, seed=1))
    assert estimate.run(events, crossings, cycles, NOW) == {"changed": True, "lights": 1}

    code, body = get_cycles(cycles)
    assert (code, body["version"], body["computedAt"]) == (200, 1, NOW)
    (light,) = body["cycles"]
    assert light["lightId"] == "osm:way/1"
    (pattern,) = light["patterns"]
    # Every field of CyclePattern in CycleModel.kt, under the same name.
    kotlin = (ROOT.parent / "data-logger/app/src/main/java/com/mobilecomputing/manual_data_logger/cycle/CycleModel.kt"
              ).read_text(encoding="utf-8")
    fields = re.search(r"data class CyclePattern\((.*?)\n\)", kotlin, re.S)[1]
    assert set(pattern) == set(re.findall(r"val (\w+):", fields))
    assert pattern["cycleSeconds"] == 120 and pattern["confidence"] > 0.9 and pattern["logs"] == 6
    assert abs(pattern["greenStart"]["seconds"] - 14) <= 4
    assert set(pattern["greenStart"]) == {"seconds", "margin", "below", "above"}
    assert pattern["startSeen"] and pattern["nextGreen"] is None  # no other light
    assert pattern["windows"][0]["day"] == "SUNDAY" and set(pattern["windows"][0]) == {"day", "from", "to"}
    assert not re.search(r'"[abc]:|lat|lon', json.dumps(body))  # neither who nor where


def test_nothing_is_computed_again_without_new_events(stores):
    events, crossings, cycles = stores
    send(events, LOCAL, SimulatedLight(120, 14, 28, seed=1))
    estimate.run(events, crossings, cycles, NOW)
    assert estimate.run(events, crossings, cycles, NOW + 1) == {"changed": False, "lights": 1}
    assert cycles.get()["computedAt"] == NOW
    events.put_event(stored(SimulatedLight(120, 14, 28).cross(at(6, 19, 50.0)), LOCAL, "d"))
    assert estimate.run(events, crossings, cycles, NOW + 2)["changed"]
    assert cycles.get()["computedAt"] == NOW + 2


def test_an_event_moved_to_another_crossing_counts_only_there():
    first = {"eventId": "e", "crossingId": "osm:way/1", "receivedAt": 1}
    moved = {"eventId": "e", "crossingId": "osm:way/2", "receivedAt": 2}
    assert estimate.latest_assignments([moved, first]) == {"osm:way/2": [moved]}


def test_a_crossing_of_unknown_geometry_is_estimated_on_its_own():
    evening = SimulatedLight(120, 14, 28, seed=1)
    known = [stored(o, "osm:way/1", "a") for o in evening.visit(6, 19)]
    once = SimulatedLight(120, 70, 28, seed=6).cross(at(6, 19, 12.0))

    def confidence(crossings):
        found = estimate.estimate({"osm:way/1": known, "osm:way/2": [stored(once, "osm:way/2", "a")]}, crossings)
        return found["osm:way/2"].patterns[0].confidence
    here = {"osm:way/1": crossing("osm:way/1")}
    assert confidence(here) < 0.9  # one log settles nothing
    assert confidence({**here, "osm:way/2": crossing("osm:way/2", north=30)}) > 0.9  # its neighbour's cycle


def test_where_the_map_shows_no_signal_only_a_tap_proves_one():
    none = {"osm:way/1": crossing("osm:way/1", signal="NONE")}
    walked = stored(SimulatedLight(120, 14, 28).cross(at(6, 19)), "osm:way/1", "a")
    tapped = {"eventId": "a:tap:1", "kind": "tap", "crossingId": "osm:way/1", "deviceId": "a", "receivedAt": NOW,
              "datetime": at(6, 19, 1.0), "isRed": True}
    assert estimate.estimate({"osm:way/1": [walked]}, none) == {}
    assert set(estimate.estimate({"osm:way/1": [walked, tapped]}, none)) == {"osm:way/1"}


def test_the_crossings_of_the_app_can_be_loaded(stores):
    _, crossings, _ = stores
    all_ = read(APP_FILE)
    assert len(all_) > 1_000 and len({c["crossingId"] for c in all_}) == len(all_)
    crossings.put_many(all_)
    wanted = all_[7]
    assert crossings.get_many([wanted["crossingId"], LOCAL]) == {wanted["crossingId"]: wanted}


def test_the_tables_stay_inside_the_free_capacity():
    tables = [r["Properties"]["ProvisionedThroughput"] for r in template()["Resources"].values()
              if r["Type"] == "AWS::DynamoDB::Table"]
    assert sum(t["ReadCapacityUnits"] for t in tables) <= 25 and sum(t["WriteCapacityUnits"] for t in tables) <= 25


def ask(api, method, path):
    reply = api.handle({"requestContext": {"http": {"method": method}}, "rawPath": path, "headers": {"x-api-key": "k"}})
    return reply["statusCode"], json.loads(reply["body"])


class Clock:
    now = NOW

    def __call__(self):
        return self.now


def test_a_phone_runs_the_job_and_learns_when_it_is_over(stores):
    events, crossings, cycles = stores
    clock, started = Clock(), []
    api = Api(None, "k", clock, cycles, lambda: started.append(clock.now))
    assert ask(api, "GET", "/cycles/latest") == (200, {"computedAt": None, "lights": 0, "run": None})

    send(events, LOCAL, SimulatedLight(120, 14, 28, seed=1))
    assert ask(api, "POST", "/estimate") == (202, {"started": True, "since": NOW})
    assert started == [NOW]
    assert estimate.run_once(events, crossings, cycles, clock)["changed"]
    latest = {"computedAt": NOW, "lights": 1,
              "run": {"startedAt": NOW, "finishedAt": NOW, "changed": True, "lights": 1}}
    assert ask(api, "GET", "/cycles/latest") == (200, latest)

    clock.now += 20_000
    assert ask(api, "POST", "/estimate") == (429, {"error": "too_soon", "retryAfterMs": 40_000})
    clock.now += 40_000
    assert ask(api, "POST", "/estimate")[0] == 202
    estimate.run_once(events, crossings, cycles, clock)
    _, body = ask(api, "GET", "/cycles/latest")
    assert body["computedAt"] == NOW and body["run"]["finishedAt"] == clock.now and not body["run"]["changed"]
    assert len(started) == 2


def test_only_one_run_at_a_time_and_a_dead_one_does_not_block_forever(stores):
    events, crossings, cycles = stores
    clock, started = Clock(), []
    api = Api(None, "k", clock, cycles, lambda: started.append(clock.now))
    assert cycles.start_run(NOW)  # and then nothing: cut off
    clock.now += 60_000
    assert ask(api, "POST", "/estimate") == (202, {"started": False, "since": clock.now})
    assert estimate.run_once(events, crossings, cycles, clock) == {"alreadyRunning": True}
    clock.now = NOW + 331_000
    assert ask(api, "POST", "/estimate")[0] == 429  # it took long: rest
    assert estimate.run_once(events, crossings, cycles, clock) == {"changed": True, "lights": 0}  # the scheduled one
    assert started == []


def test_a_failed_run_is_reported(stores):
    events, crossings, cycles = stores
    events.put_event({"crossingId": LOCAL, "eventId": "e", "receivedAt": NOW, "deviceId": "a", "kind": "tap"})  # no date
    with pytest.raises(KeyError):
        estimate.run_once(events, crossings, cycles, Clock())
    assert cycles.last_run() == {"startedAt": NOW, "finishedAt": NOW, "failed": True}


def test_a_run_is_only_given_up_after_the_timeout_of_the_job():
    timeout = template()["Resources"]["EstimateFunction"]["Properties"]["Timeout"]
    assert RUN_LIMIT_MS > timeout * 1000
