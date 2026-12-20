package dev.burixon.mockgps

import android.content.Context
import dev.burixon.mockgps.core.ClientScope
import dev.burixon.mockgps.core.CommandAuth
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

internal data class IntegrationClient(val id: String, val name: String, val token: String,
    val scopes: Set<ClientScope>, val lastSequence: Long = -1, val lastEventTime: Long = -1)

/** Independent capabilities and replay counters. A failed commit closes access until process restart. */
internal object IntegrationClients {
    const val CAPACITY = 16

    private var storageFailed = false
    private fun prefs(context: Context) = context.getSharedPreferences("integration_clients", Context.MODE_PRIVATE)
    fun all(context: Context): List<IntegrationClient> = readStoredJson {
        check(!storageFailed)
        val array = JSONArray(prefs(context).getString("values", "[]"))
        require(array.length() <= CAPACITY)
        val ids = mutableSetOf<String>()
        val tokens = mutableSetOf<String>()
        (0 until array.length()).map { index ->
            val value = array.getJSONObject(index)
            val scopes = value.getJSONArray("scopes")
            require(scopes.length() in 1..ClientScope.entries.size)
            val id = value.getString("id")
            val name = value.getString("name")
            val token = value.getString("token")
            require(CommandAuth.validId(id) && ids.add(id) && name.isNotBlank() && name.length <= 80)
            require(CommandAuth.validTokenFormat(token) && tokens.add(token))
            // JSON coercion of a fractional or string counter could reopen an old sequence.
            IntegrationClient(id, name, token,
                (0 until scopes.length()).map { ClientScope.valueOf(scopes.getString(it)) }.toSet(),
                value.counter("seq"), value.counter("time"))
        }
    }
    private fun JSONObject.counter(key: String): Long {
        val raw = get(key)
        require(raw is Int || raw is Long)
        return (raw as Number).toLong().also { require(it >= -1) }
    }

    fun find(context: Context, token: String?): IntegrationClient? {
        if (token == null || !CommandAuth.validTokenFormat(token)) return null
        val supplied = token.toByteArray(Charsets.US_ASCII)
        return all(context).firstOrNull { MessageDigest.isEqual(it.token.toByteArray(Charsets.US_ASCII), supplied) }
    }
    fun add(context: Context, name: String, scopes: Set<ClientScope>): IntegrationClient {
        require(name.isNotBlank() && name.length <= 80 && scopes.isNotEmpty())
        val existing = all(context)
        require(existing.size < CAPACITY)
        val client = IntegrationClient(UUID.randomUUID().toString(), name.trim(), CommandAuth.newToken(), scopes)
        write(context, existing + client)
        return client
    }
    fun remove(context: Context, id: String) = write(context, all(context).filterNot { it.id == id })
    /** Advance only the issuing client’s counter. A delayed safety event may consume a sequence without advancing time. */
    fun consume(context: Context, client: IntegrationClient, sequence: Long, time: Long) =
        write(context, all(context).map { if (it.id == client.id) it.copy(lastSequence = sequence, lastEventTime = maxOf(time, it.lastEventTime)) else it })

    private fun write(context: Context, clients: List<IntegrationClient>) {
        val array = JSONArray()
        clients.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("token", it.token)
            .put("scopes", JSONArray(it.scopes.map { scope -> scope.name })).put("seq", it.lastSequence).put("time", it.lastEventTime)) }
        try { prefs(context).commitChanges { putString("values", array.toString()) } }
        catch (failure: RuntimeException) { storageFailed = true; throw failure }
    }
}
