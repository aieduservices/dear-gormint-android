package com.app.deargovernment.ui

import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.RoutePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapViewTest {
    private fun ride(points: List<Pair<Double, Double>>) = RideSummary(
        id = "r", startedAt = 0, endedAt = 0, duration = 0.0, distanceMeters = 0.0, events = emptyList(),
        route = points.mapIndexed { i, p -> RoutePoint(i.toDouble(), p.first, p.second) },
        motionSamples = 0, locationSamples = 0, motionCsv = "", locationCsv = "", detectorVersion = "",
    )

    @Test
    fun mercatorBasics() {
        assertEquals(0.5, MapView.mx(0.0), 1e-12)
        assertEquals(0.5, MapView.my(0.0), 1e-12)
        assertTrue(MapView.my(60.0) < 0.5)
        val v = MapView(10, 256f, MapView.mx(77.6), MapView.my(12.97), 1000f, 800f)
        assertEquals(12.97, v.lat(400f), 1e-9)
        // Tile containing Bengaluru at z10 is x=732, y=474.
        assertTrue(v.tiles().contains(732 to 474))
    }

    @Test
    fun fitKeepsRouteInsideAndRespectsTileCap() {
        val r = ride(listOf(12.9352 to 77.6245, 12.9472 to 77.6302, 12.9600 to 77.6400))
        val v = MapView.fit(r, 1180f, 1050f, 448f, 126f, maxTiles = 16)!!
        assertTrue(v.tiles().size <= 16)
        r.route.forEach { p ->
            assertTrue(v.x(p.lon) in 0f..1180f)
            assertTrue(v.y(p.lat) in 0f..1050f)
        }
        val bigger = MapView.fit(r, 1180f, 2400f, 448f, 126f, maxTiles = 30, zoomCap = v.zoom + 1)!!
        assertTrue(bigger.zoom <= v.zoom + 1)
        assertNull(MapView.fit(ride(emptyList()), 100f, 100f, 256f, 10f, 16))
        val single = MapView.fit(ride(listOf(12.9 to 77.6)), 1000f, 800f, 256f, 50f, 16)!!
        assertTrue(single.zoom <= MapView.MAX_ZOOM)
    }
}
