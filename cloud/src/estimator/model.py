"""What goes in and out of the estimation. Plain values only."""

import enum
import math
from dataclasses import dataclass

METRES_PER_DEGREE = 111_320.0
ZONE_MS = 9 * 3_600_000  # Korea: no daylight saving
DAY_MS = 86_400_000


class DayKind(enum.Enum):
    WEEKDAY = "WEEKDAY"
    SATURDAY = "SATURDAY"
    SUNDAY = "SUNDAY"


class Period(enum.Enum):
    """Parts of the day that tend to have their own signal plan."""

    MORNING = "MORNING"
    DAY = "DAY"
    EVENING = "EVENING"
    NIGHT = "NIGHT"

    @staticmethod
    def of(second_of_day: float) -> "Period":
        hour = int(second_of_day / 3600)
        if 7 <= hour <= 9:
            return Period.MORNING
        if 10 <= hour <= 16:
            return Period.DAY
        if 17 <= hour <= 20:
            return Period.EVENING
        return Period.NIGHT


# The date and time on the light's clock.

def day_of(epoch_ms: int) -> int:
    """Days since 1970."""
    return (epoch_ms + ZONE_MS) // DAY_MS


def second_of_day(epoch_ms: int) -> float:
    return (epoch_ms + ZONE_MS) % DAY_MS / 1000


def day_kind(epoch_ms: int) -> DayKind:
    """Public holidays are not known here, so they count as ordinary days."""
    weekday = (day_of(epoch_ms) + 3) % 7  # 1 January 1970 was a Thursday; 0 is Monday
    return {5: DayKind.SATURDAY, 6: DayKind.SUNDAY}.get(weekday, DayKind.WEEKDAY)


@dataclass(frozen=True)
class SetOff:
    """Set off after waiting since [since_ms]: the light had just turned green."""

    at_ms: int
    since_ms: int


@dataclass(frozen=True)
class Green:
    """Green, since the user walked straight across."""

    at_ms: int


@dataclass(frozen=True)
class Seen:
    """The user saw the light and tapped its colour.

    countdown: the seconds left, if they entered them
    changed: they had tapped the other colour a moment before, so it had probably just changed
    """

    at_ms: int
    is_red: bool
    countdown: int | None = None
    changed: bool = False


Observation = SetOff | Green | Seen


@dataclass(frozen=True)
class LightLogs:
    """The logs of one light, as the estimator reads them."""

    light_id: str
    latitude: float
    longitude: float
    crossing_length: float  # metres
    observations: tuple[Observation, ...]


@dataclass(frozen=True)
class Estimate:
    """Nine times out of ten between [seconds] - [below] and [seconds] + [above]."""

    seconds: float
    below: float
    above: float

    @property
    def margin(self) -> float:
        """The wider side, where one number has to do."""
        return max(self.below, self.above)


@dataclass(frozen=True)
class NextGreen:
    """The lights of an intersection that turn green next, together, [after] seconds after this one's green starts."""

    light_ids: tuple[str, ...]
    after: Estimate


@dataclass(frozen=True)
class CycleOption:
    seconds: int
    probability: float


@dataclass(frozen=True)
class TimeWindow:
    """Part of a kind of day, in seconds after midnight. `from` and `to` in the app."""

    day: DayKind
    start: int
    end: int


@dataclass(frozen=True)
class CyclePattern:
    """A repeating green and red. CyclePattern in CycleModel.kt explains every field."""

    windows: tuple[TimeWindow, ...]
    cycle_seconds: int
    confidence: float
    options: tuple[CycleOption, ...]
    green_start: Estimate  # seconds after midnight on last_day
    green_length: Estimate
    start_seen: bool
    green_measured: bool
    same_start_every_day: float
    logs: int
    days: int
    last_day: int  # days since 1970
    last_log_ms: int
    next_green: NextGreen | None


@dataclass(frozen=True)
class LightCycle:
    """A light and the patterns it follows, the latest first."""

    light_id: str
    patterns: tuple[CyclePattern, ...]


def metres_between(a: LightLogs, b: LightLogs) -> float:
    x = (b.longitude - a.longitude) * METRES_PER_DEGREE * math.cos(math.radians((a.latitude + b.latitude) / 2))
    y = (b.latitude - a.latitude) * METRES_PER_DEGREE
    return math.hypot(x, y)
