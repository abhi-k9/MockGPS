package dev.burixon.mockgps.core

import java.security.MessageDigest
import java.security.SecureRandom

/** A capability authenticates possession, not a caller-supplied package identity. */
data class ExternalRequest(val api: Int, val token: String?, val command: String?, val eventTime: Long, val sequence: Long = eventTime, val presetId: String? = null) {
    val automationCommand: AutomationCommand? get() = AutomationCommand.fromWire(command)
}
data class AuthResult(val accepted: Boolean, val code: String)
object CommandAuth {
    private val random = SecureRandom()

    internal fun newToken(): String = ByteArray(32).also(random::nextBytes).toHexString()

    private val idPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    private val fields = setOf("api", "token", "command", "event_time", "seq")
    private val presetFields = fields + "preset_id"

    internal fun validId(id: String) = idPattern.matches(id)

    internal fun validTokenFormat(token: String): Boolean =
        token.length == 64 && token.all { it in '0'..'9' || it in 'a'..'f' }

    /** Read raw Bundle values without coercion or Android type-warning logs containing supplied values. */
    fun parse(extras: Map<String, Any?>): ExternalRequest? {
        val command = extras["command"] as? String ?: return null
        val expected = if (command == AutomationCommand.SELECT_PRESET.wireName) presetFields else fields
        if (extras.keys != expected) return null
        val preset = if ("preset_id" in extras) (extras["preset_id"] as? String)?.takeIf {
            validId(it)
        } ?: return null else null
        return ExternalRequest(extras["api"] as? Int ?: return null,
            extras["token"] as? String ?: return null, command,
            extras["event_time"] as? Long ?: return null, extras["seq"] as? Long ?: return null, preset)
    }

    /** Checks freshness and ordering against the caller’s stored counters. ControlCenter commits accepted mutations. */
    fun authorize(enabled: Boolean, expectedToken: String?, request: ExternalRequest, nowWall: Long, lastSequence: Long,
        lastEventTime: Long = -1, lastReadiness: ReadinessState = ReadinessState.UNKNOWN,
        approvalChangedAt: Long = -1): AuthResult {
        fun reject(code: String) = AuthResult(false, code)
        if (!enabled) return reject("DISABLED")
        if (request.api != AutomationCommand.API_VERSION) return reject("UNSUPPORTED_API")
        val supplied = request.token
        if (supplied == null || !validTokenFormat(supplied) || expectedToken == null || !validTokenFormat(expectedToken) ||
            !MessageDigest.isEqual(expectedToken.toByteArray(Charsets.US_ASCII), supplied.toByteArray(Charsets.US_ASCII))) {
            return reject("UNAUTHORIZED")
        }
        val command = request.automationCommand ?: return reject("UNSUPPORTED_COMMAND")
        // Compare before subtraction so malicious Long.MIN_VALUE cannot overflow into freshness.
        if (request.eventTime < 0 || request.eventTime > nowWall || nowWall - request.eventTime > 60_000) return reject("EXPIRED_EVENT")
        if (request.sequence < 0 || request.sequence == Long.MAX_VALUE) return reject("INVALID_SEQUENCE")
        if (command.mutates && request.sequence <= lastSequence) return reject("REPLAYED_EVENT")
        // A late sender must not turn an older observation into permission to resume by
        // allocating a newer counter. Safety wins timestamp ties; retry a fresh query.
        // Consent changes invalidate queued requests from every credential, including scoped clients.
        if (command == AutomationCommand.REQUEST_SIMULATION && (request.eventTime <= approvalChangedAt ||
            request.eventTime < lastEventTime ||
            (request.eventTime == lastEventTime && lastReadiness != ReadinessState.READY))) {
            return reject("STALE_OBSERVATION")
        }
        return AuthResult(true, "ACCEPTED")
    }
}
