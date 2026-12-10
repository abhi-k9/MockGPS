package dev.burixon.mockgps.core

/** The transport-independent command surface. Requests always pass through local approval settings and mode policy. */
enum class AutomationCommand(
    val wireName: String,
    val shortcutName: String,
    val readinessState: ReadinessState? = null,
) {
    PAUSE("pause", "pause", ReadinessState.BLOCKED),
    REQUEST_SIMULATION("request_simulation", "request_simulation", ReadinessState.READY),
    UNKNOWN("unknown", "unknown", ReadinessState.UNKNOWN),
    STOP("stop", "stop"),
    STATUS("status", "status"),
    SELECT_PRESET("select_preset", "select_preset");

    val mutates: Boolean get() = this != STATUS

    companion object {
        const val API_VERSION = 3

        fun fromWire(value: String?): AutomationCommand? = entries.firstOrNull { it.wireName == value }
        // Preset selection needs a preset ID and credential scope supplied by the broadcast interface.
        fun fromShortcut(value: String?): AutomationCommand? = entries.firstOrNull { it != SELECT_PRESET && it.shortcutName == value }
    }
}
