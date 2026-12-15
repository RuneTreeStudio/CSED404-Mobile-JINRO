"""Erase every event sent by one device (a user's request to delete their data).

    python tools/delete_device.py <deviceId> [--table NAME] [--region ap-northeast-2] [--yes]

Uses your own AWS credentials (``aws configure``). Without --yes it only lists what it would delete.
"""

import argparse
import pathlib
import sys

sys.path[:0] = [str(pathlib.Path(__file__).resolve().parent.parent / "src")]

from lambdas.store import DynamoStore  # noqa: E402


def erase(store: DynamoStore, device_id: str, really: bool) -> int:
    events = list(store.scan(device_id))
    if really:
        for event in events:
            store.delete_event(event)
    return len(events)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("device_id")
    ap.add_argument("--table", default="events")
    ap.add_argument("--region", default="ap-northeast-2")
    ap.add_argument("--yes", action="store_true", help="really delete (default: dry run)")
    args = ap.parse_args()
    import boto3

    store = DynamoStore(args.table, resource=boto3.resource("dynamodb", region_name=args.region))
    n = erase(store, args.device_id, args.yes)
    print(f"{n} event(s) {'deleted' if args.yes else 'found (dry run, nothing deleted; add --yes)'}")


if __name__ == "__main__":
    main()
