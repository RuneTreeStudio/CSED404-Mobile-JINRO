package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.routing.Ahead
import com.mobilecomputing.manual_data_logger.routing.LightStop
import com.mobilecomputing.manual_data_logger.routing.Route
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteTextTest {
    private fun stop(wait: Double, known: Boolean = true) = LightStop("light", 0, 100.0, wait, known)
    private fun route(vararg lights: LightStop) = Route(emptyList(), emptyList(), 4_180.0, 1_500.0, lights.toList())

    @Test
    fun countdown_untilTheRunnerSetsOff() {
        val waiting = RouteState(running = true, route = route(), departureMs = 20_000)
        assertEquals("Leave in 12 s", waiting.countdownTitle(nowMs = 8_500))
        assertEquals("Time to leave", waiting.countdownTitle(nowMs = 21_000))
        assertEquals("Départ dans 12 s", inFrench { waiting.countdownTitle(nowMs = 8_500) })
        assertEquals("C'est le moment de partir", inFrench { waiting.countdownTitle(nowMs = 21_000) })
        assertEquals(null, waiting.copy(departed = true).countdownTitle(nowMs = 8_500))
        assertEquals("before Start", null, waiting.copy(running = false).countdownTitle(nowMs = 8_500))
    }

    @Test
    fun summary_givesTheDistanceAndTheWait() {
        assertEquals("4.2 km · 25 min, including 1 min 10 s of waiting", route(stop(30.0), stop(40.0)).summary())
        assertEquals("4.2 km · 25 min, no waiting", route(stop(0.0)).summary())
        assertEquals("4,2 km · 25 min, dont 1 min 10 s d'attente", inFrench { route(stop(30.0), stop(40.0)).summary() })
        assertEquals("4,2 km · 25 min, sans attente", inFrench { route(stop(0.0)).summary() })
    }

    @Test
    fun anAverageWait_doesNotLookLikeAForecast() {
        val unknown = stop(55.0, known = false)
        assertEquals("12 s", stop(12.4).markerText())
        assertEquals("?", unknown.markerText())
        assertEquals("2 lights, 1 with an unknown cycle: average wait counted", route(stop(0.0), unknown).lightsDetail())
        assertEquals("1 light with an unknown cycle: average wait counted", route(unknown).lightsDetail())
        assertEquals("1 light with a known cycle", route(stop(5.0)).lightsDetail())
        assertEquals("No lights on the route", route().lightsDetail())
        inFrench {
            assertEquals("2 feux, dont 1 de cycle inconnu : attente moyenne comptée", route(stop(0.0), unknown).lightsDetail())
            assertEquals("1 feu de cycle inconnu : attente moyenne comptée", route(unknown).lightsDetail())
            assertEquals("1 feu de cycle connu", route(stop(5.0)).lightsDetail())
            assertEquals("Aucun feu sur le parcours", route().lightsDetail())
        }
    }

    @Test
    fun progress_isAboutTheNextLight() {
        fun state(vararg ahead: LightStop, off: Boolean = false, arrived: Boolean = false) = RouteState(
            progress = RouteProgress(metres = 40.0, ahead = Ahead(2_300.0, 900.0, ahead.toList()), isOff = off, hasArrived = arrived)
        )
        assertEquals("Light in 60 m · expected wait 20 s", state(stop(20.0)).progressTitle())
        assertEquals("Light in 60 m · no wait expected", state(stop(0.0)).progressTitle())
        assertEquals("Light in 60 m · unknown cycle", state(stop(55.0, known = false)).progressTitle())
        assertEquals("No more lights on the route", state().progressTitle())
        assertEquals("Off the route, replanning…", state(stop(20.0), off = true).progressTitle())
        assertEquals("a saved run is never planned again", "Off your usual route",
            state(stop(20.0), off = true).copy(habit = "Harbour loop").progressTitle())
        assertEquals("Route finished", state(arrived = true).progressTitle())
        assertEquals("2.3 km left, about 15 min", state().progressDetail())
        assertEquals("Route replanned · 2.3 km left, about 15 min", state().copy(replanned = true).progressDetail())
        val measured = state().let { it.copy(progress = RouteProgress(40.0, it.progress!!.ahead, false, false, pace = 1000.0 / 372)) }
        assertEquals("2.3 km left, about 15 min · pace 6:12 /km", measured.progressDetail())
        assertEquals("before leaving", null, RouteState().progressTitle())
        inFrench {
            assertEquals("Feu dans 60 m · attente prévue 20 s", state(stop(20.0)).progressTitle())
            assertEquals("Feu dans 60 m · pas d'attente prévue", state(stop(0.0)).progressTitle())
            assertEquals("Feu dans 60 m · cycle inconnu", state(stop(55.0, known = false)).progressTitle())
            assertEquals("Plus de feu sur le parcours", state().progressTitle())
            assertEquals("Hors du parcours, nouveau calcul…", state(stop(20.0), off = true).progressTitle())
            assertEquals("Hors du parcours habituel", state(stop(20.0), off = true).copy(habit = "Tour du port").progressTitle())
            assertEquals("Parcours terminé", state(arrived = true).progressTitle())
            assertEquals("Parcours recalculé · Reste 2,3 km, environ 15 min", state().copy(replanned = true).progressDetail())
            assertEquals("Reste 2,3 km, environ 15 min · allure 6:12 /km", measured.progressDetail())
        }
    }

    @Test
    fun theBanner_saysWhatComesNext() {
        fun state(vararg ahead: LightStop, off: Boolean = false, arrived: Boolean = false) = RouteState(
            running = true,
            departed = true,
            route = route(*ahead),
            progress = RouteProgress(metres = 40.0, ahead = Ahead(2_300.0, 900.0, ahead.toList()), isOff = off, hasArrived = arrived)
        )
        assertEquals("Light in 60 m", state(stop(20.0)).bannerTitle(0))
        assertEquals("Expected wait 20 s", state(stop(20.0)).bannerDetail(0))
        assertEquals("No wait expected", state(stop(0.0)).bannerDetail(0))
        assertEquals("Unknown cycle", state(stop(55.0, known = false)).bannerDetail(0))
        assertEquals("Route replanned · no wait expected", state(stop(0.0)).copy(replanned = true).bannerDetail(0))
        assertEquals("No more lights on the route", state().bannerTitle(0))
        assertEquals("Off the route, replanning…", state(stop(20.0), off = true).bannerTitle(0))
        assertEquals(null, state(stop(20.0), off = true).bannerDetail(0))
        assertEquals("Route finished", state(arrived = true).bannerTitle(0))
        assertEquals("Paused", state(stop(20.0)).copy(paused = true).bannerTitle(0))
        assertEquals("Resume to time the lights again", state(stop(20.0)).copy(paused = true).bannerDetail(0))
        val leaving = state(stop(20.0)).copy(departed = false, departureMs = 20_000)
        assertEquals("Leave in 12 s", leaving.bannerTitle(8_500))
        assertEquals("Light in 60 m · expected wait 20 s", leaving.bannerDetail(8_500))
        assertEquals("nothing to follow yet", null, RouteState(running = true, departed = true).bannerTitle(0))
        inFrench {
            assertEquals("Feu dans 60 m", state(stop(20.0)).bannerTitle(0))
            assertEquals("Attente prévue 20 s", state(stop(20.0)).bannerDetail(0))
            assertEquals("Pas d'attente prévue", state(stop(0.0)).bannerDetail(0))
            assertEquals("Cycle inconnu", state(stop(55.0, known = false)).bannerDetail(0))
            assertEquals("Parcours recalculé · pas d'attente prévue", state(stop(0.0)).copy(replanned = true).bannerDetail(0))
            assertEquals("En pause", state(stop(20.0)).copy(paused = true).bannerTitle(0))
            assertEquals("Reprenez pour recalculer les attentes aux feux", state(stop(20.0)).copy(paused = true).bannerDetail(0))
            assertEquals("Départ dans 12 s", leaving.bannerTitle(8_500))
        }
    }

    @Test
    fun theCard_givesTheTimeLeftAndTheWaitsAhead() {
        assertEquals("8 min", minutesLeft(470.0))
        assertEquals("1 min", minutesLeft(10.0))
        assertEquals("arrive 18:42", arrivalText("18:42"))
        assertEquals("Expected waits at the lights ahead: 20 s, ?", stripDescription(listOf(stop(20.0), stop(55.0, known = false))))
        assertEquals("No more lights on the route", stripDescription(emptyList()))
        inFrench {
            assertEquals("arrivée 18:42", arrivalText("18:42"))
            assertEquals("Attentes prévues aux prochains feux : 20 s, ?", stripDescription(listOf(stop(20.0), stop(55.0, known = false))))
            assertEquals("Plus de feu sur le parcours", stripDescription(emptyList()))
        }
    }

    @Test
    fun pace_isGivenPerKilometre() = assertEquals("6:05 /km", formatPace(365))
}
