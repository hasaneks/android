package build.servera.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.floor

/**
 * Any JSON, kept whole: a document the app reads and writes back (a service's configuration, a
 * dashboard) passes through unchanged except where it is edited, so fields this version of the app
 * does not know are never dropped.
 */
@Serializable(with = JSONValueSerializer::class)
sealed interface JSONValue {
    data object Null : JSONValue
    data class Bool(val value: Boolean) : JSONValue
    data class Num(val value: Double) : JSONValue
    data class Str(val value: String) : JSONValue
    data class Arr(val items: List<JSONValue>) : JSONValue
    data class Obj(val fields: Map<String, JSONValue>) : JSONValue

    val string: String? get() = (this as? Str)?.value
    val double: Double? get() = (this as? Num)?.value
    val int: Int? get() = double?.toInt()
    val bool: Boolean? get() = (this as? Bool)?.value
    val array: List<JSONValue>? get() = (this as? Arr)?.items
    val obj: Map<String, JSONValue>? get() = (this as? Obj)?.fields
    val isNull: Boolean get() = this == Null

    /** The value at a dotted path ("deploy.resources.cpus"), or null. */
    operator fun get(path: String): JSONValue {
        var current: JSONValue = this
        for (key in path.split(".").filter { it.isNotEmpty() }) current = (current as? Obj)?.fields?.get(key) ?: return Null
        return current
    }

    /** The document with the value at a dotted path changed; null takes the field away. */
    fun with(path: String, value: JSONValue): JSONValue = setting(this, path.split(".").filter { it.isNotEmpty() }, value)

    /**
     * As the dashboard prints it (JSON.stringify(value, null, 2)): two spaces a level, `"key": value`,
     * `{}` and `[]` when empty; keys sorted.
     */
    val prettyPrinted: String get() = printed(0)

    private fun printed(level: Int): String {
        val pad = "  ".repeat(level + 1)
        val close = "  ".repeat(level)
        return when (this) {
            Null -> "null"
            is Bool -> value.toString()
            is Num -> numberText(value)
            is Str -> JsonPrimitive(value).toString()
            is Arr -> if (items.isEmpty()) "[]" else items.joinToString(",\n", "[\n", "\n$close]") { pad + it.printed(level + 1) }
            is Obj -> if (fields.isEmpty()) "{}" else fields.keys.sorted().joinToString(",\n", "{\n", "\n$close}") { key ->
                pad + JsonPrimitive(key).toString() + ": " + fields.getValue(key).printed(level + 1)
            }
        }
    }

    companion object {
        /** A text field's value: empty is no value. */
        fun text(s: String): JSONValue = if (s.isEmpty()) Null else Str(s)
        fun number(n: Double?): JSONValue = n?.let(::Num) ?: Null
        fun number(n: Int?): JSONValue = n?.let { Num(it.toDouble()) } ?: Null
        fun obj(vararg fields: Pair<String, JSONValue>): JSONValue = Obj(linkedMapOf(*fields))
        fun parse(text: String): JSONValue = Json.lenient.decodeFromString(JSONValueSerializer, text)

        internal fun numberText(n: Double) = if (n == floor(n) && abs(n) < 1e15) n.toLong().toString() else n.toString()

        private fun setting(value: JSONValue, keys: List<String>, new: JSONValue): JSONValue {
            val key = keys.firstOrNull() ?: return new
            val fields = LinkedHashMap((value as? Obj)?.fields ?: emptyMap())
            val child = setting(fields[key] ?: Null, keys.drop(1), new)
            if (child == Null) fields.remove(key) else fields[key] = child
            return Obj(fields)
        }

        fun from(e: JsonElement): JSONValue = when (e) {
            is JsonNull -> Null
            is JsonPrimitive -> when {
                e.isString -> Str(e.content)
                e.booleanOrNull != null -> Bool(e.booleanOrNull!!)
                else -> e.doubleOrNull?.let(::Num) ?: Str(e.content)
            }
            is JsonArray -> Arr(e.map(::from))
            is JsonObject -> Obj(e.mapValues { from(it.value) })
        }
    }

    fun element(): JsonElement = when (this) {
        Null -> JsonNull
        is Bool -> JsonPrimitive(value)
        is Num -> if (value == floor(value) && abs(value) < 1e15) JsonPrimitive(value.toLong()) else JsonPrimitive(value)
        is Str -> JsonPrimitive(value)
        is Arr -> JsonArray(items.map { it.element() })
        is Obj -> JsonObject(fields.mapValues { it.value.element() })
    }
}

object JSONValueSerializer : KSerializer<JSONValue> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor
    override fun deserialize(decoder: Decoder) = JSONValue.from(decoder.decodeSerializableValue(JsonElement.serializer()))
    override fun serialize(encoder: Encoder, value: JSONValue) = encoder.encodeSerializableValue(JsonElement.serializer(), value.element())
}
