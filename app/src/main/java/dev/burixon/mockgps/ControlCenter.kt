package dev.burixon.mockgps

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dev.burixon.mockgps.core.*

/** All entry points/effects execute on the main looper in this one application process. */
object ControlCenter {
    private var state: PolicySnapshot? = null
    private var sources = SourceAgreement()
    private var shortcutReview: Long? = null
    private var diagnostic = CommandDiagnostic()
    fun commandDiagnostic(): CommandDiagnostic { checkThread(); return diagnostic }
    // Diagnostics are read on demand. Only state changes should refresh the map, tiles and notification.
    fun rejected(code: String) {
        checkThread()
        diagnostic = diagnostic.rejected(code)
        EventHistory.record("COMMAND_REJECTED")
    }
    private val listeners = linkedSetOf<() -> Unit>()
    private var notifying = false
    private var handlingStorageFailure = false
    private var armingRequested = false
    private var durableLastSequence = -1L
    private var lastStopElapsedNanos = -1L
    private var genuineFixObserved = false
    private const val REQUEST_ID = 2001
    private const val NOTIFICATION_ID = 2002
    private const val CHANNEL = "automation_requests"

    private fun checkThread() = check(Looper.myLooper() == Looper.getMainLooper())
    /** On first access in a process, recover saved settings and reconcile provider ownership before serving requests. */
    private fun ensure(context: Context): PolicySnapshot {
        checkThread()
        state?.let { return it }
        val loaded = runCatching { PolicyStore(context).load() }.getOrDefault(PolicySnapshot())
            .copy(unattendedApproval = AutomationSettings.unattendedEnabled(context))
        sources = freshSources(context)
        durableLastSequence = loaded.lastSequence
        val recovered = Policy.reduce(loaded, PolicyEvent.Recover, SystemClock.elapsedRealtime())
        state = recovered
        val migrationSucceeded = runCatching { State.migrate(context) }.isSuccess
        cancelPending(context)
        // Framework test providers can outlive a killed app. Cleanup only this app's journal.
        val clean = MockLocationService.stopNow(context) && !State.legacyProviderStateUnverified(context)
        val reconciled = recovered.copy(service = if (clean && migrationSucceeded) ServiceState.STOPPED else ServiceState.ERROR,
            providers = if (clean) ProviderState.NONE else ProviderState.UNKNOWN,
            injection = if (clean) InjectionState.NONE else InjectionState.UNKNOWN,
            result = if (!migrationSucceeded) "STORAGE_UNAVAILABLE" else if (clean && loaded.result == "TIMER_INTERRUPTED") "TIMER_INTERRUPTED" else if (clean) "RECOVERED_INACTIVE" else "CLEANUP_UNCERTAIN")
        save(context, reconciled)
        return requireNotNull(state)
    }
    fun snapshot(context: Context): PolicySnapshot = ensure(context)
    fun addListener(listener: () -> Unit) { checkThread(); listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { checkThread(); listeners.remove(listener) }
    fun changed(context: Context) {
        ensure(context)
        if (notifying) return
        notifying = true
        try {
            listeners.toList().forEach { it() }
            MockGpsWidgets.requestUpdate(context)
            TileService.requestListeningState(context, ComponentName(context, ModeTileService::class.java))
            TileService.requestListeningState(context, ComponentName(context, OverrideTileService::class.java))
        } finally { notifying = false }
    }
    /** A successful commit makes the new snapshot visible. Listeners can synchronously trigger another transition. */
    private fun save(context: Context, s: PolicySnapshot): Boolean {
        val previous = state
        try {
            PolicyStore(context).save(s)
        } catch (_: RuntimeException) {
            // Safety stops must still work when private storage is full/unavailable.
            // No subsequent start is permitted from an unpersisted transition.
            state = s.copy(desired = false, service = ServiceState.ERROR,
                providers = ProviderState.UNKNOWN, injection = InjectionState.UNKNOWN,
                generation = s.generation + 1, pendingAtElapsed = null, temporary = null, sessionEndsAtElapsed = null, mode = OperatingMode.FORCE_REAL, result = "STORAGE_UNAVAILABLE")
            cancelPending(context)
            SessionDeadline.schedule(context, requireNotNull(state))
            if (!handlingStorageFailure) {
                handlingStorageFailure = true
                try { MockLocationService.stopNow(context) } finally { handlingStorageFailure = false }
            }
            changed(context)
            return false
        }
        state = s
        durableLastSequence = s.lastSequence
        SessionDeadline.schedule(context, s)
        if (previous?.result != s.result) EventHistory.record("STATE_${s.result}")
        runCatching { AutomationAlerts.onTransition(context, previous, s) }
        changed(context)
        return true
    }
    private fun now() = SystemClock.elapsedRealtime()
    private fun stopAndReport(context: Context, next: PolicySnapshot): Boolean {
        shortcutReview = null
        lastStopElapsedNanos = SystemClock.elapsedRealtimeNanos()
        genuineFixObserved = false
        cancelPending(context)
        val invalidated = save(context, next.copy(desired = false, sessionEndsAtElapsed =
            next.sessionEndsAtElapsed.takeIf { next.desired || next.temporary != null })) // invalidate generation before any asynchronous service callback
        val clean = MockLocationService.stopNow(context) && !State.legacyProviderStateUnverified(context)
        val current = ensure(context)
        val persisted = save(context, current.copy(service = if (clean) ServiceState.STOPPED else ServiceState.ERROR,
            providers = if (clean) ProviderState.NONE else ProviderState.UNKNOWN,
            injection = if (clean) InjectionState.NONE else InjectionState.UNKNOWN,
            result = if (clean) next.result else "CLEANUP_UNCERTAIN"))
        if (next.temporary == null && !next.desired) MockLocationService.releaseTemporary()
        return invalidated && clean && persisted
    }
    private fun readinessTransition(context: Context, previous: PolicySnapshot, next: PolicySnapshot) = PendingStart.transition(
        previous, next, persist = { save(context, it) }, persistAndStop = { stopAndReport(context, it) },
        current = { ensure(context) }, schedule = { schedule(context, it) })

    fun forceReal(context: Context) {
        val s = ensure(context)
        stopAndReport(context, s.copy(mode = OperatingMode.FORCE_REAL, desired = false, generation = s.generation + 1,
            pendingAtElapsed = null, temporary = null, sessionEndsAtElapsed = null, result = "STOPPED"))
        MockLocationService.releaseTemporary()
    }
    fun selectAuto(context: Context) {
        val s = ensure(context)
        sources = freshSources(context)
        stopAndReport(context, s.copy(mode = OperatingMode.AUTO, desired = false, generation = s.generation + 1,
            readiness = ReadinessState.UNKNOWN, pendingAtElapsed = null, temporary = null, sessionEndsAtElapsed = null, result = "RECONCILE_REQUIRED"))
    }
    fun setDelay(context: Context, seconds: Long) {
        val current = ensure(context)
        if (current.delaySeconds == seconds) return
        val next = Policy.reduce(current, PolicyEvent.Delay(seconds), now())
        sources = freshSources(context)
        stopAndReport(context, next)
    }

    /** Only a new limit invalidates the current session. Reconfirming it must preserve the original deadline. */
    fun setSessionLimit(context: Context, minutes: Int) {
        checkThread()
        require(minutes in 0..1440)
        if (minutes == AutomationSettings.maxSessionMinutes(context)) return
        forceReal(context)
        AutomationSettings.setMaxSessionMinutes(context, minutes)
    }
    fun setIntegrationEnabled(context: Context, enabled: Boolean): Boolean {
        // A no-op must not reset replay protection for an unchanged credential.
        val s = ensure(context)
        if (AutomationAccess.isEnabled(context) == enabled) return true
        // Stop first: a failed credential write must not keep a previously active simulation running.
        stopAndReport(context, s.copy(desired = false, generation = s.generation + 1, pendingAtElapsed = null,
            readiness = ReadinessState.UNKNOWN, temporary = null, sessionEndsAtElapsed = null, result = "RECONCILE_REQUIRED"))
        try {
            AutomationAccess.setEnabled(context, enabled)
        } catch (_: RuntimeException) {
            save(context, ensure(context).copy(service = ServiceState.ERROR, result = "CREDENTIAL_STORAGE_FAILED"))
            return false
        }
        sources = freshSources(context)
        return save(context, ensure(context).copy(lastSequence = -1, lastEventTime = -1))
    }
    /** This opt-in can be changed only through the local visible settings screen. */
    fun setUnattendedApproval(activity: Activity, enabled: Boolean): Boolean {
        val s = ensure(activity)
        if (s.unattendedApproval == enabled && AutomationSettings.unattendedEnabled(activity) == enabled) return true
        sources = freshSources(activity)
        stopAndReport(activity, s.copy(desired = false, generation = s.generation + 1, pendingAtElapsed = null,
            readiness = ReadinessState.UNKNOWN, temporary = null, sessionEndsAtElapsed = null, result = "RECONCILE_REQUIRED"))
        try {
            AutomationShortcuts.invalidateAuthority(activity)
            AutomationSettings.setUnattendedEnabled(activity, enabled)
        } catch (_: RuntimeException) {
            // Fail closed even if a preference commit changed memory before failing.
            runCatching { AutomationSettings.setUnattendedEnabled(activity, false) }
            save(activity, ensure(activity).copy(unattendedApproval = false, desired = false,
                service = ServiceState.ERROR, result = "APPROVAL_STORAGE_FAILED"))
            MockLocationService.stopNow(activity)
            armingRequested = false
            return false
        }
        val current = ensure(activity)
        val next = Policy.reduce(current, PolicyEvent.UnattendedApproval(enabled), now()).copy(
            // An observation queued before consent changed cannot approve a new start.
            lastEventTime = maxOf(current.lastEventTime, System.currentTimeMillis()))
        if (!save(activity, next)) return false
        if (!enabled) {
            armingRequested = false
            val clean = MockLocationService.stopNow(activity)
            if (!clean) save(activity, ensure(activity).copy(service = ServiceState.ERROR, result = "CLEANUP_UNCERTAIN"))
        }
        AutomationShortcuts.publish(activity)
        if (enabled) armUnattendedIfEnabled(activity)
        return true
    }

    /** Never called by alarms, external broadcasts or application initialization. */
    fun armUnattendedIfEnabled(activity: Activity) {
        val s = ensure(activity)
        if (!s.unattendedApproval || !AutomationSettings.unattendedEnabled(activity) ||
            armingRequested || MockLocationService.isAutomationArmed() || activity.isFinishing ||
            activity.isDestroyed || !activity.hasWindowFocus()) return
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        armingRequested = true
        if (!MockLocationService.arm(activity)) {
            armingRequested = false
            changed(activity)
        }
    }

    fun automationArmingChanged(context: Context) {
        checkThread()
        armingRequested = false
        changed(context)
    }

    fun manualStart(activity: Activity) {
        val old = ensure(activity)
        if (old.temporary != null) return
        val next = Policy.reduce(old, PolicyEvent.ManualStart, now())
        if (next != old && next.desired) begin(activity, next)
    }
    fun confirmPending(activity: Activity, generation: Long) {
        val old = ensure(activity)
        val next = Policy.reduce(old, PolicyEvent.Confirm(generation), now())
        if (next != old && next.desired) begin(activity, next)
    }
    private fun begin(activity: Activity, next: PolicySnapshot) {
        cancelPending(activity)
        // The only caller is an explicit visible Activity button; no broadcast/tile trampoline auto-start.
        if (activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus()) {
            save(activity, next.copy(desired = false, service = ServiceState.ERROR, result = "VISIBLE_CONFIRMATION_REQUIRED")); return
        }
        if (State.getLat(activity) == null || State.getLon(activity) == null) {
            save(activity, next.copy(desired = false, service = ServiceState.ERROR, result = "SELECT_LOCATION")); return
        }
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            save(activity, next.copy(desired = false, service = ServiceState.ERROR, result = "LOCATION_PERMISSION_REQUIRED")); return
        }
        if (!stopAndReport(activity, next)) return
        val committed = ensure(activity)
        if (committed.generation != next.generation || committed.mode != next.mode || committed.service == ServiceState.ERROR) return
        if (!save(activity, committed.copy(desired = true, service = ServiceState.STARTING,
            providers = ProviderState.NONE, injection = InjectionState.NONE))) return
        try {
            // This path already requires a focused visible Activity. Use its ordinary start
            // admission, then promote in onStartCommand before touching any providers.
            // startForegroundService creates a mandatory promotion obligation: Android can
            // crash the process if a safety event cancels it before onStartCommand arrives.
            // An ordinary visible start can be canceled without promoting a stale session.
            activity.startService(Intent(activity, MockLocationService::class.java)
                .putExtra(MockLocationService.EXTRA_GENERATION, next.generation))
        } catch (_: SecurityException) {
            serviceFailed(activity, next.generation, "START_PERMISSION_DENIED", false)
        } catch (_: IllegalStateException) {
            serviceFailed(activity, next.generation, "BACKGROUND_START_REJECTED", false)
        }
    }
    /** The service checks this on intent delivery and before each fix, since Stop can supersede a queued start. */
    fun canRun(context: Context, generation: Long): Boolean {
        val s = ensure(context)
        return s.desired && s.generation == generation && s.mode != OperatingMode.FORCE_REAL &&
            (s.temporary?.kind == OverrideKind.SIMULATE ||
            (s.mode == OperatingMode.MANUAL_MOCK && s.readiness != ReadinessState.BLOCKED ||
                s.mode == OperatingMode.AUTO && s.readiness == ReadinessState.READY))
    }
    fun serviceStarted(context: Context, generation: Long) {
        if (!canRun(context, generation)) return
        save(context, ensure(context).copy(service = ServiceState.STARTING, result = "STARTING"))
    }
    fun serviceInjected(context: Context, generation: Long) {
        if (!canRun(context, generation)) return
        val s = ensure(context)
        if (s.injection == InjectionState.CONFIRMED) return
        State.clearLegacyUncertainty(context) // both named providers now belong to this journaled session
        save(context, s.copy(service = ServiceState.INJECTING, providers = ProviderState.READY,
            injection = InjectionState.CONFIRMED,
            sessionEndsAtElapsed = s.sessionEndsAtElapsed ?: AutomationSettings.maxSessionMinutes(context)
                .takeIf { it > 0 }?.let { now() + it * 60_000L }, result = "INJECTING"))
    }
    fun serviceFailed(context: Context, generation: Long, code: String, cleanupUncertain: Boolean) {
        val s = ensure(context)
        if (generation != s.generation) return
        cancelPending(context)
        val uncertain = cleanupUncertain || State.legacyProviderStateUnverified(context)
        save(context, s.copy(desired = false, service = ServiceState.ERROR,
            providers = if (uncertain) ProviderState.UNKNOWN else ProviderState.NONE,
            injection = if (uncertain) InjectionState.UNKNOWN else InjectionState.NONE,
            pendingAtElapsed = null, temporary = null, sessionEndsAtElapsed = null, result = if (uncertain) "CLEANUP_UNCERTAIN" else code))
    }
    fun serviceStopped(context: Context, generation: Long, cleanupUncertain: Boolean) {
        val s = ensure(context)
        if (generation != s.generation) return
        val uncertain = cleanupUncertain || State.legacyProviderStateUnverified(context)
        save(context, s.copy(desired = false, service = if (uncertain) ServiceState.ERROR else ServiceState.STOPPED,
            mode = if (s.temporary != null) OperatingMode.FORCE_REAL else s.mode,
            temporary = null, sessionEndsAtElapsed = null,
            providers = if (uncertain) ProviderState.UNKNOWN else ProviderState.NONE,
            injection = if (uncertain) InjectionState.UNKNOWN else InjectionState.NONE,
            result = if (uncertain) "CLEANUP_UNCERTAIN" else "STOPPED"))
    }
    // Rebuild the set of voters after configuration changes. Only clients with readiness scope participate.
    private fun freshSources(context: Context) = SourceAgreement(
        AutomationAccess.isEnabled(context), AutomationShortcuts.enabled(context),
        clients = runCatching { IntegrationClients.all(context).filter { ClientScope.READINESS in it.scopes }
            .associate { it.id to ReadinessState.UNKNOWN } }.getOrDefault(mapOf("storage_unavailable" to ReadinessState.BLOCKED)))

    fun clientsChanged(context: Context) {
        resetReadiness(context)
    }

    private fun resetReadiness(context: Context, keepStopped: Boolean = false): Boolean {
        val current = ensure(context)
        sources = freshSources(context)
        return stopAndReport(context, current.copy(
            mode = if (keepStopped) OperatingMode.FORCE_REAL else current.mode,
            desired = false, generation = current.generation + 1, temporary = null, sessionEndsAtElapsed = null,
            pendingAtElapsed = null, readiness = ReadinessState.UNKNOWN, result = "RECONCILE_REQUIRED"
        ))
    }

    fun chooseLocation(context: Context, latitude: Double, longitude: Double): Boolean {
        if (!State.validLat(latitude) || !State.validLon(longitude)) return false
        ensure(context)
        // Picking the route origin still switches playback to a fixed point.
        if (latitude == State.getLat(context) && longitude == State.getLon(context) &&
            !RoutePlayback.enabled(context)) return true
        if (!resetReadiness(context)) return false
        return try {
            RoutePlayback.disable(context)
            State.setLocation(context, latitude, longitude)
            true
        } catch (_: RuntimeException) { forceReal(context); false }
    }

    fun enableRoute(context: Context, speedMetersPerSecond: Double) {
        checkThread()
        require(speedMetersPerSecond in 0.1..100.0)
        // Reload once at confirmation in case another window replaced the route while editing speed.
        val origin = requireNotNull(RoutePlayback.load(context)).points.first().point
        check(resetReadiness(context, keepStopped = true))
        State.setLocation(context, origin.latitude, origin.longitude)
        RoutePlayback.enable(context, speedMetersPerSecond)
        changed(context)
    }

    fun external(context: Context, request: ExternalRequest): AuthResult {
        val result = handleExternal(context, request)
        if (result.accepted) {
            diagnostic = diagnostic.accepted(requireNotNull(request.automationCommand).wireName)
            EventHistory.record("COMMAND_ACCEPTED")
        } else {
            rejected(result.code)
        }
        return result
    }

    private fun handleExternal(context: Context, request: ExternalRequest): AuthResult {
        val s = ensure(context)
        val client = try { IntegrationClients.find(context, request.token) } catch (_: RuntimeException) {
            forceReal(context)
            return AuthResult(false, "CREDENTIAL_STORAGE_FAILED")
        }
        val command = request.automationCommand
        val auth = CommandAuth.authorize(client != null || AutomationAccess.isEnabled(context),
            client?.token ?: AutomationAccess.token(context), request, System.currentTimeMillis(),
            client?.lastSequence ?: s.lastSequence, client?.lastEventTime ?: s.lastEventTime,
            if (client != null) sources.clients[client.id] ?: ReadinessState.UNKNOWN else sources.external)
        if (!auth.accepted) return auth
        requireNotNull(command)
        if (client != null && client.scopes.none { it.permits(command) }) return AuthResult(false, "SCOPE_DENIED")
        val preset = if (command == AutomationCommand.SELECT_PRESET) {
            if (client == null && !AutomationSettings.defaultPresetAccess(context)) return AuthResult(false, "SCOPE_DENIED")
            val candidate = runCatching { LocationPresets.all(context).firstOrNull { it.id == request.presetId } }.getOrNull()
            if (candidate?.automationAllowed != true) return AuthResult(false, "PRESET_UNAVAILABLE")
            candidate
        } else null
        if (command == AutomationCommand.STATUS) return auth
        if (client != null) {
            try { IntegrationClients.consume(context, client, request.sequence, request.eventTime) }
            catch (_: RuntimeException) { forceReal(context); return AuthResult(false, "STORAGE_UNAVAILABLE") }
        }
        val consumed = if (client == null) s.copy(lastEventTime = maxOf(s.lastEventTime, request.eventTime), lastSequence = request.sequence) else s
        val persisted = when (command) {
            AutomationCommand.STOP -> {
                val ok = stopAndReport(context, consumed.copy(mode = OperatingMode.FORCE_REAL,
                    generation = s.generation + 1, pendingAtElapsed = null, temporary = null,
                    sessionEndsAtElapsed = null, result = "STOPPED"))
                MockLocationService.releaseTemporary()
                ok
            }
            AutomationCommand.SELECT_PRESET -> {
                sources = freshSources(context)
                val ok = stopAndReport(context, consumed.copy(generation = s.generation + 1, temporary = null,
                    pendingAtElapsed = null, sessionEndsAtElapsed = null, readiness = ReadinessState.UNKNOWN, result = "PRESET_SELECTED"))
                MockLocationService.releaseTemporary()
                if (!ok) false else try {
                    RoutePlayback.disable(context)
                    State.setLocation(context, requireNotNull(preset).point.latitude, preset.point.longitude)
                    true
                } catch (_: RuntimeException) { forceReal(context); false }
            }
            else -> {
                val readiness = requireNotNull(command.readinessState)
                sources = if (client != null) sources.client(client.id, readiness) else sources.external(readiness)
                val next = Policy.reduce(consumed, PolicyEvent.SourceReadiness(sources.readiness), now())
                readinessTransition(context, s, next)
            }
        }
        // Cleanup can fail after a command consumes its counter. A retry would then be a replay.
        // Selecting a preset also requires the new coordinates to have been saved.
        val acceptedDurably = persisted || (command != AutomationCommand.SELECT_PRESET &&
            ((client == null && durableLastSequence >= request.sequence) ||
                (client != null && ensure(context).result == "CLEANUP_UNCERTAIN")))
        return if (acceptedDurably) auth else AuthResult(false, "STORAGE_UNAVAILABLE")
    }
    fun setShortcutsEnabled(context: Context, enabled: Boolean) {
        ensure(context)
        if (AutomationShortcuts.enabled(context) == enabled) return
        sources = freshSources(context).copy(shortcutsEnabled = enabled)
        stopAndReport(context, Policy.reduce(ensure(context), PolicyEvent.SourceReadiness(ReadinessState.UNKNOWN), now())
            .copy(desired = false, temporary = null, sessionEndsAtElapsed = null, generation = ensure(context).generation + 1))
        val app = context.applicationContext
        try {
            AutomationShortcuts.setEnabled(app, enabled)
            AutomationShortcuts.publish(app) { success ->
                if (!success && enabled && AutomationShortcuts.enabled(app)) {
                    setShortcutsEnabled(app, false)
                    rejected("SHORTCUT_STORAGE_FAILED")
                    changed(app)
                }
            }
        } catch (_: RuntimeException) {
            sources = freshSources(context)
            rejected("SHORTCUT_STORAGE_FAILED")
            changed(context)
        }
    }
    fun shortcutCommand(context: Context, command: String) {
        val action = AutomationCommand.fromShortcut(command) ?: return
        val s = ensure(context)
        if (!AutomationShortcuts.enabled(context)) return
        if (action == AutomationCommand.STATUS) return
        if (action == AutomationCommand.STOP) { forceReal(context); return }
        // Shortcut requests have no observation timestamp; local review is the default unless explicitly waived.
        sources = if (action == AutomationCommand.REQUEST_SIMULATION) sources.simulationRequest(s.unattendedApproval)
            else sources.shortcuts(requireNotNull(action.readinessState))
        val next = Policy.reduce(s, PolicyEvent.SourceReadiness(sources.readiness), now())
        val persisted = readinessTransition(context, s, next)
        if (action == AutomationCommand.REQUEST_SIMULATION && !s.unattendedApproval && persisted &&
            ensure(context).generation == next.generation && ensure(context).mode == OperatingMode.AUTO) {
            shortcutReview = ensure(context).generation
            changed(context)
        }
    }
    fun shortcutReviewPending(context: Context): Boolean = shortcutReview == ensure(context).generation
    fun reviewShortcutRequest(activity: Activity, generation: Long) {
        val s = ensure(activity)
        if (!activity.hasWindowFocus() || generation != shortcutReview || generation != s.generation ||
            !AutomationShortcuts.enabled(activity) || s.mode != OperatingMode.AUTO) return
        shortcutReview = null
        sources = sources.shortcuts(ReadinessState.READY)
        val next = Policy.reduce(s, PolicyEvent.SourceReadiness(sources.readiness), now())
        readinessTransition(activity, s, next)
    }
    private fun alarmIntent(context: Context, generation: Long = 0) = PendingIntent.getBroadcast(context, REQUEST_ID,
        Intent(context, DelayReceiver::class.java).putExtra("generation", generation),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun cancelPending(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarmIntent(context))
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
    private fun schedule(context: Context, s: PolicySnapshot) {
        try {
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                s.pendingAtElapsed!!, alarmIntent(context, s.generation))
        } catch (_: RuntimeException) {
            save(context, ensure(context).copy(pendingAtElapsed = null, service = ServiceState.ERROR, result = "SCHEDULING_FAILED"))
        }
    }
    fun deadline(context: Context, generation: Long) {
        val s = ensure(context)
        val next = Policy.reduce(s, PolicyEvent.Deadline(generation), now())
        if (next == s) return
        if (next.desired && next.unattendedApproval) {
            beginUnattended(context, next)
            return
        }
        if (!save(context, next)) return
        showConfirmation(context, next)
    }

    private fun beginUnattended(context: Context, next: PolicySnapshot) {
        if (!AutomationSettings.unattendedEnabled(context)) {
            save(context, next.copy(unattendedApproval = false, desired = false, service = ServiceState.ERROR,
                result = "APPROVAL_STORAGE_FAILED"))
            return
        }
        if (State.getLat(context) == null || State.getLon(context) == null) {
            save(context, next.copy(desired = false, service = ServiceState.ERROR, result = "SELECT_LOCATION"))
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            save(context, next.copy(desired = false, service = ServiceState.ERROR, result = "LOCATION_PERMISSION_REQUIRED"))
            return
        }
        if (!save(context, next)) return
        // No component is launched from the alarm. Only an already-armed FGS may inject.
        if (!MockLocationService.startApprovedAutomation(context, next.generation)) {
            val fallback = Policy.reduce(ensure(context), PolicyEvent.AutomationUnavailable(next.generation), now())
            if (save(context, fallback)) AutomationAlerts.unavailable(context)
        }
    }

    private fun showConfirmation(context: Context, next: PolicySnapshot) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Automation requests", NotificationManager.IMPORTANCE_DEFAULT))
        if (!manager.areNotificationsEnabled()) {
            save(context, next.copy(result = "CONFIRMATION_REQUIRED_NOTIFICATIONS_BLOCKED")); return
        }
        val open = PendingIntent.getActivity(context, REQUEST_ID, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            manager.notify(NOTIFICATION_ID, Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mock_location).setContentTitle("Simulation requested")
                .setContentText("Open MockGPS to review readiness state and confirm.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())
        } catch (_: SecurityException) {
            save(context, next.copy(result = "CONFIRMATION_REQUIRED_NOTIFICATIONS_BLOCKED"))
        }
    }
    fun startOverride(activity: Activity, kind: OverrideKind, minutes: Int): Boolean {
        if (activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus()) return false
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false
        val old = ensure(activity)
        if (kind == OverrideKind.SIMULATE && (State.getLat(activity) == null || State.getLon(activity) == null)) return false
        val next = OverridePolicy.start(old, kind, minutes * 60_000L, now())
        if (next == old) return false
        if (!stopAndReport(activity, next)) return false
        val committed = ensure(activity)
        if (committed.generation != next.generation || committed.temporary?.id != next.temporary?.id || committed.service == ServiceState.ERROR) return false
        if (!save(activity, committed.copy(desired = kind == OverrideKind.SIMULATE,
                service = if (kind == OverrideKind.SIMULATE) ServiceState.STARTING else ServiceState.STOPPED,
                providers = ProviderState.NONE, injection = InjectionState.NONE))) return false
        if (!MockLocationService.armTemporary(activity)) {
            forceReal(activity)
            return false
        }
        EventHistory.record("OVERRIDE_STARTED")
        return true
    }

    fun temporarySessionReady(context: Context) {
        val s = ensure(context)
        if (s.temporary?.kind == OverrideKind.SIMULATE && s.desired) {
            if (!MockLocationService.startAdmitted(context, s.generation)) forceReal(context)
        }
        changed(context)
    }

    fun adjustOverride(context: Context, id: Long, deltaMillis: Long) {
        val s = ensure(context)
        val next = OverridePolicy.adjust(s, id, deltaMillis, now())
        if (next != s && save(context, next)) {
            EventHistory.record("OVERRIDE_ADJUSTED")
            expireSessions(context)
        }
    }

    fun finishOverride(context: Context, id: Long) {
        val s = ensure(context)
        if (s.temporary?.id != id) return
        val elapsed = now()
        // The user can tap End after sleep but before Android delivers the session alarm.
        if (SessionExpiry.at(s, elapsed) == SessionExpiry.CEILING) {
            stopAtSessionLimit(context)
            return
        }
        val next = OverridePolicy.finish(s, id, elapsed)
        EventHistory.record("OVERRIDE_ENDED")
        if (!stopAndReport(context, next)) { MockLocationService.releaseTemporary(); return }
        val committed = ensure(context)
        if (committed.generation != next.generation || committed.temporary != null || committed.service == ServiceState.ERROR) {
            MockLocationService.releaseTemporary()
            return
        }
        // Expiry may run in the background. Restoration can reuse only a session already admitted by Android.
        if (next.desired) {
            if (save(context, committed.copy(desired = true, service = ServiceState.STARTING)) &&
                ensure(context).generation == next.generation && !MockLocationService.startAdmitted(context, next.generation)) {
                save(context, ensure(context).copy(desired = false, service = ServiceState.STOPPED,
                    result = "CONFIRMATION_REQUIRED_UNATTENDED_UNAVAILABLE"))
                AutomationAlerts.unavailable(context)
            }
        } else if (next.pendingAtElapsed != null) schedule(context, ensure(context))
        else if (next.needsConfirmation) showConfirmation(context, ensure(context))
        MockLocationService.releaseTemporary()
    }

    fun expireSessions(context: Context) {
        val s = ensure(context)
        when (SessionExpiry.at(s, now())) {
            SessionExpiry.CEILING -> stopAtSessionLimit(context)
            SessionExpiry.OVERRIDE -> s.temporary?.let { finishOverride(context, it.id) }
            SessionExpiry.NONE -> Unit
        }
    }

    private fun stopAtSessionLimit(context: Context) {
        forceReal(context)
        EventHistory.record("SESSION_LIMIT_REACHED")
    }

    fun observeGenuineFix(context: Context, elapsedNanos: Long) {
        if (lastStopElapsedNanos >= 0 && elapsedNanos >= lastStopElapsedNanos && !genuineFixObserved) {
            genuineFixObserved = true
            EventHistory.record("GENUINE_FIX_OBSERVED")
            changed(context)
        }
    }
    fun recoveryStatus(): String = if (genuineFixObserved) "Fresh non-mock fix observed in this app." else "Fresh non-mock fix not yet observed in this app."
    fun sourceStatus(context: Context): String {
        ensure(context)
        return listOfNotNull(if (sources.externalEnabled) "Default integration: ${sources.external}" else null,
            if (sources.shortcutsEnabled) "App shortcuts: ${sources.shortcuts}" else null).plus(
                runCatching { IntegrationClients.all(context).filter { ClientScope.READINESS in it.scopes }
                    .map { "${it.name}: ${sources.clients[it.id] ?: ReadinessState.UNKNOWN}" } }.getOrDefault(emptyList())).joinToString("\n")
            .ifEmpty { "No automation sources enabled." }
    }

    fun reboot(context: Context) {
        val s = ensure(context)
        sources = freshSources(context)
        State.clearLegacyUncertainty(context) // framework test providers do not survive a device reboot
        stopAndReport(context, Policy.reduce(s, PolicyEvent.Recover, now()).copy(result = "REBOOT_INACTIVE"))
    }
}
