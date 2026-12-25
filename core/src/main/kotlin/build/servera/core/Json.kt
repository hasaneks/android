@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package build.servera.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.contextual
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID

/** An id, in a type that is written `@Serializable` without more. */
typealias Id = @kotlinx.serialization.Serializable(with = UUIDSerializer::class) UUID

/** A moment, as the API writes it (RFC 3339, with a fraction or without, in any zone). */
typealias Time = @kotlinx.serialization.Serializable(with = InstantSerializer::class) Instant

object UUIDSerializer : KSerializer<UUID> {
    override val descriptor = PrimitiveSerialDescriptor("build.servera.UUID", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): UUID =
        decoder.decodeString().let { uuidOrNull(it) ?: throw kotlinx.serialization.SerializationException("not an id: $it") }
    override fun serialize(encoder: Encoder, value: UUID) = encoder.encodeString(value.toString())
}

object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("build.servera.Instant", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): Instant =
        decoder.decodeString().let { instantOrNull(it) ?: throw kotlinx.serialization.SerializationException("not a date: $it") }
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
}

/** Strict, unlike UUID.fromString, which takes "1-1-1-1-1". */
fun uuidOrNull(text: String?): UUID? {
    if (text == null || text.length != 36) return null
    return try { UUID.fromString(text) } catch (_: IllegalArgumentException) { null }
}

fun instantOrNull(text: String?): Instant? = try {
    text?.let { OffsetDateTime.parse(it).toInstant() }
} catch (_: DateTimeParseException) { null }

object Json {
    /**
     * The API's answers: what this version does not know is passed over, what is missing is null. A later installation
     * may add values to a list, so a field that holds an enum has a default, which stands for those.
     */
    val api = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        encodeDefaults = true
        serializersModule = SerializersModule {
            contextual(UUIDSerializer)
            contextual(InstantSerializer)
        }
    }
    val lenient = kotlinx.serialization.json.Json { isLenient = false }
}
