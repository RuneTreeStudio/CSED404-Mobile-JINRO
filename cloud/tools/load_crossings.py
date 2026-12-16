"""Fill the crossings table from the file of the app. Run it again after the file changes.

    python tools/load_crossings.py --table NAME [--region ap-northeast-2] [--file crossings.tsv]

Uses your own AWS credentials (``aws login``). Crossings already there are replaced, none is removed.
Takes a few minutes: the table is sized to stay free, so DynamoDB slows the writes down.
"""

import argparse
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path[:0] = [str(ROOT / "src")]

from lambdas.store import CrossingStore  # noqa: E402

APP_FILE = ROOT.parent / "data-logger/app/src/main/assets/pohang_crossings.tsv"


def read(file: pathlib.Path) -> list[dict]:
    """The columns are described in data-logger/tools/fetch_crossings.py."""
    crossings = []
    for line in file.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        id_, lat_a, lon_a, lat_b, lon_b, signal, geometry = line.split("\t")
        crossings.append({"crossingId": id_, "latA": float(lat_a), "lonA": float(lon_a), "latB": float(lat_b),
                          "lonB": float(lon_b), "signal": signal, "geometry": geometry})
    return crossings


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--table", required=True)
    ap.add_argument("--region", default="ap-northeast-2")
    ap.add_argument("--file", type=pathlib.Path, default=APP_FILE)
    args = ap.parse_args()
    import boto3
    from botocore.config import Config

    patient = Config(retries={"mode": "adaptive", "max_attempts": 20})
    crossings = read(args.file)
    CrossingStore(args.table, boto3.resource("dynamodb", region_name=args.region, config=patient)).put_many(crossings)
    print(f"{len(crossings)} crossings loaded")


if __name__ == "__main__":
    main()
