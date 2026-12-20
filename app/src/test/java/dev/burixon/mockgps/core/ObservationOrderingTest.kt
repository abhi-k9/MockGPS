package dev.burixon.mockgps.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises the same observation through authorization and policy, including timestamp ties and delayed safety reports. */
class ObservationOrderingTest {
    private val token = "a".repeat(64)

    @Test fun queuedRequestsCannotCrossConsentEvenForAnotherCredential() {
        fun authorize(command: String, time: Long, lastSequence: Long) = CommandAuth.authorize(
            true, token, ExternalRequest(3, token, command, time, lastSequence + 1),
            nowWall = 101, lastSequence = lastSequence, lastEventTime = 50,
            lastReadiness = ReadinessState.READY, approvalChangedAt = 100,
        )
        for (sequence in listOf(-1L, 44L)) {
            for (time in listOf(99L, 100L)) {
                assertEquals("STALE_OBSERVATION", authorize("request_simulation", time, sequence).code)
                for (safe in listOf("pause", "unknown", "stop", "status")) {
                    assertTrue(authorize(safe, time, sequence).accepted)
                }
            }
            assertTrue(authorize("request_simulation", 101, sequence).accepted)
        }
    }

    @Test fun higherCounterCannotMakeAnOldRequestOverrideSafety() {
        val paused =
            observe(PolicySnapshot(mode = OperatingMode.AUTO), ReadinessState.BLOCKED, 100, 1, at = 0)
        for (time in listOf(99L, 100L)) {
            val request = ExternalRequest(AutomationCommand.API_VERSION, token, "request_simulation", time, 2)
            assertEquals(
                AuthResult(false, "STALE_OBSERVATION"),
                CommandAuth.authorize(true, token, request, 101, 1, 100, ReadinessState.BLOCKED),
            )
            assertEquals(paused, observe(paused, ReadinessState.READY, time, 2, at = 1))
        }
        val fresh = observe(paused, ReadinessState.READY, 101, 2, at = 1)
        assertNotNull(fresh.pendingAtElapsed)
        assertFalse(fresh.desired)
    }

    @Test fun lateSafetyStopsAndCannotRegressTheTimestampWatermark() {
        var s = PolicySnapshot(mode = OperatingMode.AUTO)
        s = observe(s, ReadinessState.READY, 100, 1, at = 0)
        val generation = s.generation
        s = observe(s, ReadinessState.UNKNOWN, 99, 2, at = 1)
        assertEquals(100L, s.lastEventTime)
        assertNull(s.pendingAtElapsed)
        assertTrue(s.generation > generation)
        assertEquals(s, observe(s, ReadinessState.READY, 100, 3, at = 2))
        assertEquals(s, Policy.reduce(s, PolicyEvent.Deadline(generation), 999999))
    }

    @Test fun duplicatesAndReadOnlyStatusKeepTheirExistingSemantics() {
        val s =
            observe(PolicySnapshot(mode = OperatingMode.AUTO), ReadinessState.READY, 100, 1, at = 0)
        val duplicate = observe(s, ReadinessState.READY, 100, 2, at = 1)
        assertEquals(s.generation, duplicate.generation)
        assertEquals(s.pendingAtElapsed, duplicate.pendingAtElapsed)
        assertTrue(
            CommandAuth
                .authorize(
                    true,
                    token,
                    ExternalRequest(AutomationCommand.API_VERSION, token, "status", 99, 0),
                    101,
                    2,
                    100,
                    ReadinessState.UNKNOWN,
                ).accepted,
        )
        assertEquals(
            OperatingMode.FORCE_REAL,
            observe(s.copy(mode = OperatingMode.FORCE_REAL), ReadinessState.READY, 101, 3, at = 2).mode,
        )
    }
}

/** Exercise the same authorization, watermark update and source event as a single default integration. */
internal fun observe(
    state: PolicySnapshot,
    readiness: ReadinessState,
    time: Long,
    sequence: Long = time,
    at: Long,
): PolicySnapshot {
    val token = "a".repeat(64)
    val command = AutomationCommand.entries.single { it.readinessState == readiness }
    val request = ExternalRequest(AutomationCommand.API_VERSION, token, command.wireName, time, sequence)
    val result = CommandAuth.authorize(true, token, request, time, state.lastSequence,
        state.lastEventTime, state.readiness)
    if (!result.accepted) return state
    return Policy.reduce(state.consumeDefault(request), PolicyEvent.SourceReadiness(readiness), at)
}
