package dev.burixon.mockgps.core

import dev.burixon.mockgps.engine.Coordinates
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import kotlin.math.*

data class RoutePoint(val point: Coordinates, val altitude: Double = 0.0)
data class RouteFrame(val point: Coordinates, val altitude: Double, val speed: Float, val bearing: Float, val finished: Boolean)

/** Constant-speed great-circle playback with monotonic progress and no looping or teleport on completion. */
class RoutePlan(points: List<RoutePoint>, val speedMetersPerSecond: Double) {
    companion object { const val MAX_POINTS = 2_000 }
    val points: List<RoutePoint> = points.toList()
    private val cumulative = DoubleArray(this.points.size)
    val distanceMeters: Double get() = cumulative.last()
    init {
        require(points.size in 2..MAX_POINTS && speedMetersPerSecond.isFinite() && speedMetersPerSecond in 0.1..100.0)
        require(points.all { it.point.valid && it.altitude.isFinite() && it.altitude in -12_000.0..100_000.0 })
        for (index in 1 until points.size) cumulative[index] = cumulative[index - 1] + distance(points[index - 1].point, points[index].point)
        require(distanceMeters in 1.0..20_000_000.0)
    }
    fun at(elapsedMillis: Long): RouteFrame {
        val travelled = (elapsedMillis.coerceAtLeast(0) / 1000.0 * speedMetersPerSecond).coerceAtMost(distanceMeters)
        if (travelled >= distanceMeters) {
            val last = points.last()
            return RouteFrame(last.point, last.altitude, 0f, 0f, finished = true)
        }
        val end = nextWaypoint(travelled)
        val start = end - 1
        val length = cumulative[end] - cumulative[start]
        val fraction = if (length < 0.001) 1.0 else ((travelled - cumulative[start]) / length).coerceIn(0.0, 1.0)
        val a = points[start]; val b = points[end]
        val lat1 = Math.toRadians(a.point.latitude); val lon1 = Math.toRadians(a.point.longitude)
        val lat2 = Math.toRadians(b.point.latitude); val lon2 = Math.toRadians(b.point.longitude)
        val angular = length / 6_371_000.0
        val divisor = sin(angular)
        // Interpolate unit vectors on the sphere so a leg crossing ±180° follows the short arc.
        val point = if (abs(divisor) < 1e-10) b.point else {
            val first = sin((1 - fraction) * angular) / divisor
            val second = sin(fraction * angular) / divisor
            val x = first * cos(lat1) * cos(lon1) + second * cos(lat2) * cos(lon2)
            val y = first * cos(lat1) * sin(lon1) + second * cos(lat2) * sin(lon2)
            val z = first * sin(lat1) + second * sin(lat2)
            Coordinates(Math.toDegrees(atan2(z, sqrt(x*x + y*y))), Math.toDegrees(atan2(y, x)))
        }
        // The course of a great-circle leg changes with latitude. Aim from this fix to its endpoint.
        val latitude = Math.toRadians(point.latitude)
        val remainingLongitude = lon2 - Math.toRadians(point.longitude)
        val heading = atan2(sin(remainingLongitude) * cos(lat2),
            cos(latitude) * sin(lat2) - sin(latitude) * cos(lat2) * cos(remainingLongitude))
        val bearing = ((Math.toDegrees(heading) + 360.0) % 360.0).toFloat() % 360f
        return RouteFrame(point, a.altitude + (b.altitude - a.altitude) * fraction,
            speedMetersPerSecond.toFloat(), bearing, finished = false)
    }

    /** First waypoint strictly ahead of the fix. Equal distances occur at repeated GPX points. */
    private fun nextWaypoint(travelled: Double): Int {
        var low = 1
        var high = cumulative.lastIndex
        while (low < high) {
            val mid = (low + high) / 2
            if (cumulative[mid] <= travelled) low = mid + 1 else high = mid
        }
        return low
    }

    private fun distance(a: Coordinates, b: Coordinates): Double {
        val dLat = Math.toRadians(b.latitude-a.latitude); val dLon = Math.toRadians(b.longitude-a.longitude)
        val h = sin(dLat/2).pow(2) + cos(Math.toRadians(a.latitude))*cos(Math.toRadians(b.latitude))*sin(dLon/2).pow(2)
        return 6_371_000 * 2 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}

object GpxRoute {
    const val MAX_BYTES = 1_048_576
    // Only ordinary numbers from GPX are accepted. JVM numeric conversions also
    // accept language-specific literals such as 0x1p0 and 3f.
    private val decimal = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?""")

    private fun number(value: String?): Double {
        require(value != null && value.length <= 400)
        val text = value.trim()
        require(decimal.matches(text))
        return text.toDouble().also { require(it.isFinite()) }
    }
    /** Bound the original bytes even for document providers that do not declare a length. */
    fun read(stream: InputStream): List<RoutePoint> {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            check(!Thread.currentThread().isInterrupted)
            val count = stream.read(buffer)
            if (count < 0) break
            require(count > 0 && output.size() + count <= MAX_BYTES)
            output.write(buffer, 0, count)
        }
        // A fresh decoder rejects malformed UTF-8 instead of replacing bytes with a placeholder.
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(output.toByteArray()))
        return parse(text.toString().removePrefix("\uFEFF"))
    }

    /** Call with bounded UTF-8 text. DTDs/entities are rejected before XML parsing. No URI resolution. */
    fun parse(text: String): List<RoutePoint> {
        require(text.length <= MAX_BYTES && '\u0000' !in text)
        require(!Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(text))
        val points = mutableListOf<RoutePoint>()
        // Each entry is a recognized GPX element or an ignored subtree. Extensions may use
        // names such as "ele" or "rte" for data that has no bearing on playback.
        val stack = ArrayDeque<String>()
        var gpxNamespace = ""
        var paths = 0
        var elements = 0
        var current: Coordinates? = null
        var altitude = 0.0
        val elevation = StringBuilder()
        val handler = object : DefaultHandler() {
            override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External entities forbidden")
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: org.xml.sax.Attributes) {
                check(!Thread.currentThread().isInterrupted)
                val tag = localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()
                require(++elements <= 12_000 && stack.size < 32)
                val parent = stack.lastOrNull()
                require(parent != "ele") // An elevation must contain a single numeric text value.
                val element = when {
                    parent == null -> {
                        require(tag == "gpx")
                        gpxNamespace = uri.orEmpty()
                        tag
                    }
                    uri.orEmpty() != gpxNamespace -> ""
                    parent == "gpx" && (tag == "trk" || tag == "rte") -> tag
                    parent == "trk" && tag == "trkseg" -> tag
                    parent == "trkseg" && tag == "trkpt" -> tag
                    parent == "rte" && tag == "rtept" -> tag
                    (parent == "trkpt" || parent == "rtept") && tag == "ele" -> tag
                    else -> ""
                }
                if (element == "trkseg" || element == "rte") require(++paths == 1)
                if (element == "trkpt" || element == "rtept") {
                    require(points.size < RoutePlan.MAX_POINTS && current == null)
                    current = Coordinates(number(attributes.getValue("lat")), number(attributes.getValue("lon"))).also { require(it.valid) }
                    altitude = 0.0
                }
                if (element == "ele") elevation.clear()
                stack.addLast(element)
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (stack.lastOrNull() == "ele" && current != null) { require(elevation.length + length <= 80); elevation.append(ch, start, length) }
            }
            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (stack.removeLast()) {
                    "ele" -> if (current != null) altitude = number(elevation.toString()).also { require(it in -12_000.0..100_000.0) }
                    "trkpt", "rtept" -> { points.add(RoutePoint(requireNotNull(current), altitude)); current = null }
                }
            }
            override fun error(e: org.xml.sax.SAXParseException) { throw e }
            override fun fatalError(e: org.xml.sax.SAXParseException) { throw e }
        }
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true; isValidating = false }
        val reader = factory.newSAXParser().xmlReader
        // Implementations differ on Android; the lexical ban and rejecting resolver also apply.
        listOf("http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities",
            "http://apache.org/xml/features/nonvalidating/load-external-dtd").forEach { feature ->
            try { reader.setFeature(feature, false) }
            catch (_: SAXException) { /* Optional on Android. The resolver below still refuses every external entity. */ }
        }
        reader.entityResolver = handler; reader.contentHandler = handler; reader.errorHandler = handler
        reader.parse(InputSource(StringReader(text)))
        RoutePlan(points, 1.0) // Validate the whole route before it can enter storage.
        return points.toList()
    }
}
