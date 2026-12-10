package dev.burixon.mockgps.core

/** Permissions granted to an individual integration. Stop and preset selection each require their own grant. */
enum class ClientScope { STATUS, READINESS, STOP, SELECT_PRESET;
    fun permits(command: AutomationCommand): Boolean = when (command) {
        AutomationCommand.STATUS -> this == STATUS
        AutomationCommand.PAUSE, AutomationCommand.REQUEST_SIMULATION, AutomationCommand.UNKNOWN -> this == READINESS
        AutomationCommand.STOP -> this == STOP
        AutomationCommand.SELECT_PRESET -> this == SELECT_PRESET
    }
}
