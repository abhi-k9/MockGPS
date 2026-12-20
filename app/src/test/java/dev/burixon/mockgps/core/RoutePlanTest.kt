package dev.burixon.mockgps.core

import dev.burixon.mockgps.engine.Coordinates
import org.junit.Assert.*
import org.junit.Test

/** Samples routes at explicit elapsed times, including turns and crossings of the date line. */
class RoutePlanTest {
    @Test fun playbackMovesAndStopsWithoutLooping() {
        val route = RoutePlan(listOf(RoutePoint(Coordinates(0.0, 0.0), 10.0), RoutePoint(Coordinates(0.0, 0.001), 20.0)), 10.0)
        val frame = route.at(5000)
        assertTrue(frame.point.longitude in 0.0004..0.0005)
        assertTrue(frame.altitude in 14.0..15.0)
        assertEquals(90f, frame.bearing, 0.01f)
        assertFalse(frame.finished)
        val done = route.at(1_000_000)
        assertTrue(done.finished); assertEquals(0f, done.speed, 0f)
        assertEquals(0.001, done.point.longitude, 0.000001)
    }
    @Test fun repeatedWaypointsPreserveTheOutgoingLegAndExactEndpoint() {
        val start = Coordinates(1.0, 2.0)
        val end = Coordinates(1.0, 2.01)
        val points = listOf(RoutePoint(start, 10.0), RoutePoint(start, 20.0),
            RoutePoint(end, 30.0), RoutePoint(end, 40.0))
        val route = RoutePlan(points, 5.0)

        assertEquals(20.0, route.at(0).altitude, 0.0)
        assertEquals(90f, route.at(1000).bearing, 0.01f)
        assertEquals(RouteFrame(end, 40.0, 0f, 0f, finished = true), route.at(Long.MAX_VALUE))
    }

    @Test fun courseChangesAcrossALongGreatCircleLeg() {
        val route = RoutePlan(listOf(RoutePoint(Coordinates(60.0, -45.0)),
            RoutePoint(Coordinates(60.0, 45.0))), 100.0)
        val halfwayMillis = (route.distanceMeters * 500 / route.speedMetersPerSecond).toLong()

        assertTrue(route.at(0).bearing < 60f)
        assertEquals(90f, route.at(halfwayMillis).bearing, 0.01f)
        assertTrue(route.at(halfwayMillis * 3 / 2).bearing > 90f)
    }

    @Test fun dateLineCrossingUsesShortPath() {
        val route = RoutePlan(listOf(RoutePoint(Coordinates(0.0, 179.999)), RoutePoint(Coordinates(0.0, -179.999))), 10.0)
        assertTrue(route.distanceMeters in 220.0..225.0)
        assertTrue(kotlin.math.abs(route.at(11_000).point.longitude) > 179.999)
    }
    @Test fun validGpxIgnoresPrivateMetadataAndReadsAltitude() {
        val points = GpxRoute.parse("""<gpx xmlns="http://www.topografix.com/GPX/1/1"><metadata><name>private</name></metadata><trk><trkseg><trkpt lat="0" lon="0"><ele>10</ele></trkpt><trkpt lat="0" lon="0.01"/></trkseg></trk></gpx>""")
        assertEquals(2, points.size); assertEquals(10.0, points.first().altitude, 0.0)
    }
    @Test fun extensionElementsCannotSupplyWaypointsOrOverwriteElevation() {
        val points = GpxRoute.parse("""
            <gpx xmlns="http://www.topografix.com/GPX/1/1" xmlns:ext="urn:example">
              <rte>
                <rtept lat="1" lon="2"><ele>12</ele><extensions><ele>999</ele></extensions></rtept>
                <ext:rtept lat="3" lon="4"/>
                <rtept lat="1" lon="2.001"><ext:ele>88</ext:ele></rtept>
              </rte>
              <extensions><rte><rtept lat="5" lon="6"/></rte></extensions>
            </gpx>
        """.trimIndent())
        assertEquals(listOf(RoutePoint(Coordinates(1.0, 2.0), 12.0),
            RoutePoint(Coordinates(1.0, 2.001))), points)
    }

    @Test fun byteLimitAppliesBeforeDecodingAndMalformedUtf8IsRejected() {
        val route = "<gpx><rte><rtept lat='1' lon='2'/><rtept lat='1' lon='3'/></rte></gpx>"
        val withBom = "\uFEFF$route"
        assertEquals(GpxRoute.parse(route), GpxRoute.read(withBom.byteInputStream()))
        val exact = route.padEnd(GpxRoute.MAX_BYTES)
        assertEquals(2, GpxRoute.read(exact.byteInputStream()).size)
        assertThrows(IllegalArgumentException::class.java) { GpxRoute.read((exact + " ").byteInputStream()) }
        val broken = "<!--".toByteArray() + 0xFF.toByte() + "-->$route".toByteArray()
        assertThrows(java.nio.charset.CharacterCodingException::class.java) { GpxRoute.read(broken.inputStream()) }
    }

    @Test fun rejectLanguageSpecificNumbersAndMixedElevationContent() {
        fun route(lat: String, elevation: String = "3") =
            "<gpx><rte><rtept lat='$lat' lon='0'><ele>$elevation</ele></rtept><rtept lat='0' lon='1'/></rte></gpx>"
        assertEquals(0.001, GpxRoute.parse(route("1e-3")).first().point.latitude, 0.0)
        for (value in listOf("0x1p0", "3f", "1D", "7".repeat(401))) {
            assertThrows(IllegalArgumentException::class.java) { GpxRoute.parse(route(value)) }
        }
        assertThrows(IllegalArgumentException::class.java) { GpxRoute.parse(route("1", "1<x/>2")) }
    }

    @Test fun aBrokenDocumentStreamCannotSpinWithoutProgress() {
        val stream = object : java.io.InputStream() {
            override fun read() = -1
            override fun read(buffer: ByteArray, offset: Int, length: Int) = 0
        }
        assertThrows(IllegalArgumentException::class.java) { GpxRoute.read(stream) }
    }

    @Test fun malformedUnboundedAndEntityInputIsRejected() {
        val invalid = listOf(
            "<!DOCTYPE gpx SYSTEM 'https://example.invalid/file'><gpx/>",
            "<!DOCTYPE gpx [<!ENTITY x 'expansion'>]><gpx>&x;</gpx>",
            "<gpx><rte><rtept lat='NaN' lon='0'/><rtept lat='0' lon='1'/></rte></gpx>",
            "<gpx><trk><trkseg/><trkseg/></trk></gpx>",
            "<gpx>" + "<x>".repeat(40) + "</x>".repeat(40) + "</gpx>",
            "<gpx><rtept lat='0' lon='0'/><rtept lat='0' lon='1'/></gpx>",
            " ".repeat(GpxRoute.MAX_BYTES + 1), "<gpx/>")
        invalid.forEach { text -> assertTrue(runCatching { GpxRoute.parse(text) }.isFailure) }
    }
}
