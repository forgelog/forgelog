package dev.bishnoi.forgelog.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Set classification. [wire] is the value persisted in SQLite and sent over the wire. */
@Serializable
enum class SetType(val wire: String) {
    @SerialName("normal") NORMAL("normal"),
    @SerialName("warmup") WARMUP("warmup"),
    @SerialName("dropset") DROPSET("dropset"),
    @SerialName("failure") FAILURE("failure"),
    ;

    companion object {
        fun fromWire(value: String): SetType? = entries.firstOrNull { it.wire == value }
    }
}

@Serializable
enum class RecordType(val wire: String) {
    @SerialName("max_weight") MAX_WEIGHT("max_weight"),
    @SerialName("max_reps") MAX_REPS("max_reps"),
    @SerialName("max_volume") MAX_VOLUME("max_volume"),
    @SerialName("est_1rm") EST_1RM("est_1rm"),
    ;

    companion object {
        fun fromWire(value: String): RecordType? = entries.firstOrNull { it.wire == value }
    }
}

@Serializable
enum class RecordScope(val wire: String) {
    @SerialName("set") SET("set"),
    @SerialName("exercise_session") EXERCISE_SESSION("exercise_session"),
    ;

    companion object {
        fun fromWire(value: String): RecordScope? = entries.firstOrNull { it.wire == value }
    }
}
