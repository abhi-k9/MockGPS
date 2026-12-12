package dev.burixon.mockgps.core

enum class WidgetStatus { ACTIVE, STARTING, ERROR, UNVERIFIED, CONFIRMATION, WAITING, TEMPORARY_STOP, KEEP_STOPPED, STOPPED }
enum class WidgetDeadline { OVERRIDE, SESSION, REQUEST }

/** A last-reported snapshot, never a claim that a cached launcher view is live telemetry. */
data class WidgetPresentation(val status: WidgetStatus, val deadline: Long?, val deadlineKind: WidgetDeadline?) {
    companion object {
        fun from(s: PolicySnapshot): WidgetPresentation {
            val status = when {
                s.service == ServiceState.ERROR -> WidgetStatus.ERROR
                s.service == ServiceState.UNKNOWN -> WidgetStatus.UNVERIFIED
                s.mode != OperatingMode.FORCE_REAL && s.desired && s.service == ServiceState.INJECTING && s.providers == ProviderState.READY &&
                    s.injection == InjectionState.CONFIRMED -> WidgetStatus.ACTIVE
                s.desired && s.mode != OperatingMode.FORCE_REAL -> WidgetStatus.STARTING
                s.mode == OperatingMode.FORCE_REAL -> WidgetStatus.KEEP_STOPPED
                s.temporary?.kind == OverrideKind.STOP -> WidgetStatus.TEMPORARY_STOP
                s.needsConfirmation -> WidgetStatus.CONFIRMATION
                s.pendingAtElapsed != null -> WidgetStatus.WAITING
                else -> WidgetStatus.STOPPED
            }
            val deadline = s.nextSessionDeadline
            val request = s.pendingAtElapsed
            if (request != null && (deadline == null || request < deadline)) {
                return WidgetPresentation(status, request, WidgetDeadline.REQUEST)
            }
            val kind = when {
                deadline == null -> null
                s.sessionLimitFirst -> WidgetDeadline.SESSION
                else -> WidgetDeadline.OVERRIDE
            }
            return WidgetPresentation(status, deadline, kind)
        }
    }
}
