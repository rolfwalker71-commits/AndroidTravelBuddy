package ch.rolfwalker.travelbuddy.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Lenient JSON (like the iOS decoders): a missing optional field must never prevent a screen. */
val TBJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = true
}

/** Encoder that keeps explicit nulls (PATCH bodies: `null` clears a field). */
val TBJsonNulls = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = true
}

// JSONValue helpers (iOS `JSONValue`): event `details` and `fieldsMeta` depend on the catalog and stay untyped.

val JsonElement?.isNullValue: Boolean get() = this == null || this is JsonNull

/** Text view: numbers and booleans as text, null/containers → null. */
val JsonElement?.str: String?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return p.content
        p.longOrNull?.let { return it.toString() }
        p.doubleOrNull?.let { d -> return if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString() }
        p.booleanOrNull?.let { return if (it) "true" else "false" }
        return p.contentOrNull
    }

val JsonElement?.int: Int?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return p.content.trim().toIntOrNull()
        p.longOrNull?.let { return it.toInt() }
        p.doubleOrNull?.let { d -> return if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toInt() else null }
        return null
    }

val JsonElement?.bool: Boolean?
    get() {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) {
            val s = p.content.lowercase()
            return when (s) { "true", "1", "ja" -> true; "false", "0", "nein" -> false; else -> null }
        }
        p.booleanOrNull?.let { return it }
        p.longOrNull?.let { return it != 0L }
        return null
    }

val JsonElement?.arr: List<JsonElement>? get() = this as? JsonArray
val JsonElement?.obj: Map<String, JsonElement>? get() = this as? JsonObject

/** Blank in the form sense: null, blank text, empty list/object. */
val JsonElement?.isBlankValue: Boolean
    get() = when (this) {
        null, is JsonNull -> true
        is JsonPrimitive -> isString && content.isBlank()
        is JsonArray -> isEmpty()
        is JsonObject -> isEmpty()
    }

fun jsonOf(s: String?): JsonElement = if (s == null) JsonNull else JsonPrimitive(s)
fun jsonOf(i: Int?): JsonElement = if (i == null) JsonNull else JsonPrimitive(i)
fun jsonOf(d: Double?): JsonElement = if (d == null) JsonNull else JsonPrimitive(d)
fun jsonOf(b: Boolean): JsonElement = JsonPrimitive(b)
