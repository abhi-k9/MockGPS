package dev.burixon.mockgps

import org.json.JSONException

/** Android's JSON decoder throws a checked exception. Surface it as a storage failure to
 * the same callers that handle preference type mismatches and invalid stored values. */
internal inline fun <T> readStoredJson(decode: () -> T): T = try {
    decode()
} catch (failure: JSONException) {
    throw IllegalStateException("Invalid stored JSON", failure)
}
