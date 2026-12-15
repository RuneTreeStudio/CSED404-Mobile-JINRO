from estimator.interpretation import observations
from estimator.model import Green, Seen, SetOff

T = 1_797_156_000_000


def tap(seconds, red, device="a", **kw):
    return {"kind": "tap", "deviceId": device, "datetime": T + seconds * 1000, "isRed": red, **kw}


def walk(seconds, waited=0, lasted=10, device="a"):
    return {"kind": "inferred", "deviceId": device, "datetime": T + seconds * 1000,
            "endDatetime": T + (seconds + lasted) * 1000, "waitMs": waited * 1000}


def at(seconds):
    return T + seconds * 1000


def test_a_walk_after_a_wait_shows_when_it_turned_green():
    assert observations([walk(100, waited=40)]) == (SetOff(at(100), at(60)),)
    assert observations([walk(100)]) == (Green(at(100)),)
    assert observations([walk(300, waited=201)]) == (Green(at(300)),)  # longer than any red


def test_taps_overrule_the_walk_of_the_same_person():
    assert observations([tap(105, True), walk(100, waited=40)]) == (Seen(at(105), True),)  # crossed on red
    assert observations([tap(90, False), walk(100, waited=40)]) == (Seen(at(90), False), Green(at(100)))


def test_two_colours_tapped_by_the_same_person_frame_a_change():
    assert [o.changed for o in observations([tap(90, False), tap(0, True)])] == [False, True]
    assert [o.changed for o in observations([tap(0, True), tap(241, False)])] == [False, False]
    assert [o.changed for o in observations([tap(0, True), tap(9, True)])] == [False, False]


def test_each_phone_is_interpreted_on_its_own():
    # b comes by in the middle of the green: they did not see it start.
    seen = observations([tap(0, True, "a"), tap(90, False, "b")])
    assert seen == (Seen(at(0), True), Seen(at(90), False))
    # a set off as it turned green, whatever b tapped meanwhile.
    assert SetOff(at(100), at(60)) in observations([walk(100, waited=40), tap(99, False, "b"), tap(105, True, "b")])
    # Between a's two taps, b's does not hide the change.
    assert observations([tap(0, True), tap(10, False, "b"), tap(30, False)])[-1].changed


def test_the_countdown_is_kept():
    assert observations([tap(0, True, counter=12)]) == (Seen(at(0), True, 12),)
