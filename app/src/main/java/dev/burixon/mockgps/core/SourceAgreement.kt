package dev.burixon.mockgps.core

/** Ephemeral source evidence: deliberately not restored across recovery. */
data class SourceAgreement(
    val externalEnabled: Boolean = false,
    val shortcutsEnabled: Boolean = false,
    val external: ReadinessState = ReadinessState.UNKNOWN,
    val shortcuts: ReadinessState = ReadinessState.UNKNOWN,
    val clients: Map<String, ReadinessState> = emptyMap()
) {
    val readiness: ReadinessState get() {
        val sources = listOfNotNull(external.takeIf { externalEnabled }, shortcuts.takeIf { shortcutsEnabled }) + clients.values
        return when {
            ReadinessState.BLOCKED in sources -> ReadinessState.BLOCKED
            sources.isEmpty() || ReadinessState.UNKNOWN in sources -> ReadinessState.UNKNOWN
            else -> ReadinessState.READY
        }
    }
    // When any source reports blocked or unknown, every previously ready peer must report again.
    fun external(state: ReadinessState) = copy(external = state,
        shortcuts = if (state != ReadinessState.READY && shortcuts == ReadinessState.READY) ReadinessState.UNKNOWN else shortcuts,
        clients = if (state != ReadinessState.READY) clients.mapValues { if (it.value == ReadinessState.READY) ReadinessState.UNKNOWN else it.value } else clients)
    fun shortcuts(state: ReadinessState) = copy(shortcuts = state,
        external = if (state != ReadinessState.READY && external == ReadinessState.READY) ReadinessState.UNKNOWN else external,
        clients = if (state != ReadinessState.READY) clients.mapValues { if (it.value == ReadinessState.READY) ReadinessState.UNKNOWN else it.value } else clients)
    fun client(id: String, state: ReadinessState): SourceAgreement {
        require(id in clients)
        val safety = state != ReadinessState.READY
        return copy(clients = clients.mapValues { (key, value) -> if (key == id) state
            else if (safety && value == ReadinessState.READY) ReadinessState.UNKNOWN else value },
            external = if (safety && external == ReadinessState.READY) ReadinessState.UNKNOWN else external,
            shortcuts = if (safety && shortcuts == ReadinessState.READY) ReadinessState.UNKNOWN else shortcuts)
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
