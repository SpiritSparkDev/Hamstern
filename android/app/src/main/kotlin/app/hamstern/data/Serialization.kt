package app.hamstern.data

import androidx.room.TypeConverter
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant
import java.time.OffsetDateTime

/** ISO 8601 im JSON, das PostgreSQL direkt als timestamptz einliest. */
object InstantIsoSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("app.hamstern.Instant", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): Instant = OffsetDateTime.parse(decoder.decodeString()).toInstant()
}

class Converters {
    @TypeConverter fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()
    @TypeConverter fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)
    @TypeConverter fun receiptSourceToText(value: ReceiptSource): String = value.name.lowercase()
    @TypeConverter fun textToReceiptSource(value: String): ReceiptSource = ReceiptSource.valueOf(value.uppercase())
    @TypeConverter fun visibilityToText(value: Visibility): String = value.name.lowercase()
    @TypeConverter fun textToVisibility(value: String): Visibility = Visibility.valueOf(value.uppercase())
}
