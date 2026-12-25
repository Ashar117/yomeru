package app.yomeru.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** What is null is left out, because every word costs the AI something. */
internal fun json(vararg fields: Pair<String, Any?>) =
    JsonObject(fields.mapNotNull { (key, value) -> value?.let { key to element(it) } }.toMap())

private fun element(value: Any): JsonElement = when (value) {
    is JsonElement -> value
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Iterable<*> -> JsonArray(value.filterNotNull().map(::element))
    else -> JsonPrimitive(value.toString())
}

// The parameters of a tool as a JSON schema

internal fun schema(vararg properties: Pair<String, JsonObject>, required: List<String> = emptyList()) = json(
    "type" to "object",
    "properties" to JsonObject(properties.toMap()).takeIf { it.isNotEmpty() },
    "required" to required.takeIf { it.isNotEmpty() },
    "additionalProperties" to false,
)

internal fun string(description: String) = json("type" to "string", "description" to description)

internal fun boolean(description: String) = json("type" to "boolean", "description" to description)

internal fun id(of: String) = json("type" to "integer", "description" to "$of id")

internal fun integer(description: String, minimum: Int, maximum: Int?, default: Int) = json(
    "type" to "integer",
    "description" to description,
    "minimum" to minimum,
    "maximum" to maximum,
    "default" to default,
)

/** The first of the [options] is the default. */
internal fun choice(description: String, vararg options: String) = json(
    "type" to "string",
    "description" to description,
    "enum" to options.toList(),
    "default" to options.first(),
)

internal fun list(description: String, items: JsonObject) =
    json("type" to "array", "description" to description, "items" to items)

internal fun paging(default: Int, maximum: Int) = arrayOf(
    "offset" to integer("How many to skip", 0, null, 0),
    "limit" to integer("How many to return", 1, maximum, default),
)

// The arguments an AI sends. The small ones like to put numbers in quotes and to leave out the brackets of a list.

internal fun JsonObject.number(key: String): Long? = text(key)?.toWholeNumber(key)

internal fun JsonObject.id(key: String): Long = number(key) ?: throw ToolError("$key is missing")

internal fun String.toWholeNumber(key: String): Long =
    toLongOrNull() ?: toDoubleOrNull()?.takeIf { it % 1 == 0.0 }?.toLong()
        ?: throw ToolError("$key must be a whole number, not $this")

internal fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.choice(key: String, vararg options: String): String {
    val value = text(key) ?: return options.first()
    return value.takeIf { it in options } ?: throw ToolError("$key must be one of ${options.joinToString()}")
}

internal fun JsonObject.items(key: String): List<String>? = when (val value = this[key]) {
    is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.content }
    is JsonPrimitive -> text(key)?.let { listOf(it) }
    else -> null
}

internal fun <T> JsonObject.slice(all: List<T>, default: Int, maximum: Int): List<T> = all
    .drop((number("offset") ?: 0).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    .take((number("limit") ?: default.toLong()).coerceIn(1, maximum.toLong()).toInt())

/** The part of [all] that the AI asked for, and how to get the next one. */
internal fun <T> page(
    name: String,
    all: List<T>,
    args: JsonObject,
    default: Int,
    maximum: Int,
    describe: (T) -> JsonObject,
): JsonObject {
    val items = args.slice(all, default, maximum)
    val end = (args.number("offset") ?: 0).coerceAtLeast(0) + items.size
    val hasMore = items.isNotEmpty() && end < all.size
    return json(
        "total_count" to all.size,
        name to items.map(describe),
        "has_more" to hasMore,
        "next_offset" to end.takeIf { hasMore },
    )
}
