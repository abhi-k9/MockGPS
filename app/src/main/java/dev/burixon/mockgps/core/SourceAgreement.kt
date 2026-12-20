package dev.burixon.mockgps.core

/** Ephemeral source evidence: deliberately not restored across recovery. */
data class SourceAgreement(
    val externalEnabled: Boolean = false,
    val shortcutsEnabled: Boolean = false,
    val external: ReadinessState = ReadinessState.UNKNOWN,
    val shortcuts: ReadinessState = ReadinessState.UNKNOWN,
    val clients: Map<String, ReadinessState> = emptyMap()
) {
    private fun anySource(state: ReadinessState) =
        (externalEnabled && external == state) || (shortcutsEnabled && shortcuts == state) ||
            clients.containsValue(state)

    val readiness: ReadinessState get() = when {
        anySource(ReadinessState.BLOCKED) -> ReadinessState.BLOCKED
        !externalEnabled && !shortcutsEnabled && clients.isEmpty() -> ReadinessState.UNKNOWN
        anySource(ReadinessState.UNKNOWN) -> ReadinessState.UNKNOWN
        else -> ReadinessState.READY
    }

    // A safety observation invalidates positive evidence from every peer, but
    // must never erase another peer's explicit block.
    private fun ReadinessState.afterPeer(report: ReadinessState) =
        if (report != ReadinessState.READY && this == ReadinessState.READY) ReadinessState.UNKNOWN else this

    private fun peers(report: ReadinessState) =
        if (report == ReadinessState.READY) clients else clients.mapValues { it.value.afterPeer(report) }

    fun external(state: ReadinessState) = copy(
        external = state, shortcuts = shortcuts.afterPeer(state), clients = peers(state),
    )

    fun shortcuts(state: ReadinessState) = copy(
        shortcuts = state, external = external.afterPeer(state), clients = peers(state),
    )

    fun client(id: String, state: ReadinessState): SourceAgreement {
        require(id in clients)
        return copy(
            clients = clients.mapValues { (key, value) -> if (key == id) state else value.afterPeer(state) },
            external = external.afterPeer(state), shortcuts = shortcuts.afterPeer(state),
        )
    }

    // Unattended consent trusts a fresh, one-use shortcut request from the configured host.
    // Manual mode requires local review before this source can report READY.
    fun simulationRequest(unattendedApproval: Boolean = false) = if (unattendedApproval)
        shortcuts(ReadinessState.READY)
    else shortcuts(if (shortcuts == ReadinessState.BLOCKED) ReadinessState.BLOCKED else ReadinessState.UNKNOWN)
}

/** Atomic private storage makes a published shortcut usable after process eviction. */
interface ShortcutAuthorityStore {
    fun read(): Map<String, String>
    fun write(commands: Map<String, String>)
}

private class MemoryShortcutAuthorityStore : ShortcutAuthorityStore {
    private var commands = emptyMap<String, String>()
    override fun read(): Map<String, String> = commands
    override fun write(commands: Map<String, String>) { this.commands = commands.toMap() }
}

/** Strict typed inputs and single-use authority, consumed durably before executing a command. */
class ShortcutAuthority(private val store: ShortcutAuthorityStore = MemoryShortcutAuthorityStore()) {
    fun publish(values: Map<String, String>) { store.write(values.toMap()) }
    fun consume(command: Any?, nonce: Any?): Boolean {
        val commands = store.read()
        if (command !is String || nonce !is String || commands[command] != nonce) return false
        store.write(commands - command)
        return true
    }
}
