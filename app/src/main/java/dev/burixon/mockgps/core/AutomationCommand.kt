package dev.burixon.mockgps.core

/** The transport-independent command surface. Requests always pass through local approval settings and mode policy. */
enum class AutomationCommand(
    val wireName: String,
    val readinessState: ReadinessState? = null,
) {
    PAUSE("pause", ReadinessState.BLOCKED),
    REQUEST_SIMULATION("request_simulation", ReadinessState.READY),
    UNKNOWN("unknown", ReadinessState.UNKNOWN),
    STOP("stop"),
    STATUS("status"),
    SELECT_PRESET("select_preset");

    val mutates: Boolean get() = this != STATUS

    companion object {
        const val API_VERSION = 3

        fun fromWire(value: String?): AutomationCommand? = entries.firstOrNull { it.wireName == value }
        // Preset selection needs a preset ID and credential scope supplied by the broadcast interface.
        fun fromShortcut(value: String?): AutomationCommand? = fromWire(value)?.takeUnless { it == SELECT_PRESET }
    }
}
