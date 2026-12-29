package dev.bishnoi.forgelog.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Reference data the phone publishes for the watch. Every payload carries protocol_version and
// min_reader_version and decodes tolerantly, like the workout record.

/** The routines the watch should show, in order; the watch fetches a routine once its hash changes. */
data class RoutineList(val routines: List<RoutineListEntry>, val publishedAtMs: Long)

data class RoutineListEntry(val id: String, val hash: String)

data class RoutinePayload(
    val id: String,
    val name: String,
    val exercises: List<RoutineExercise>,
    /** Current personal records for the routine's exercises, shown while logging. */
    val records: List<RoutineRecord> = emptyList(),
)

data class RoutineExercise(
    val id: String,
    val exerciseId: String,
    val exerciseName: String,
    val exerciseType: String,
    val position: Int,
    val supersetGroupId: String?,
    val notes: String?,
    val sets: List<RoutineSet>,
)

data class RoutineSet(
    val id: String,
    val position: Int,
    val setType: String,
    val targetWeight: Double? = null,
    val targetReps: Int? = null,
    val targetDurationSeconds: Int? = null,
    val targetDistanceMeters: Double? = null,
)

data class RoutineRecord(val exerciseId: String, val recordType: String, val value: Double)

data class ProfilePayload(
    val name: String,
    val sex: String? = null,
    val birthDate: String? = null,
    val heightCm: Double? = null,
    val bodyweightKg: Double? = null,
)

/** Hash of the encoded payload; the watch compares it with what it already holds. */
fun RoutinePayload.contentHash(): String = fnv1a64Hex(encodeRoutine(this))

fun RoutinePayload.listEntry() = RoutineListEntry(id, contentHash())

// --- wire shapes ---

@Serializable
internal class RoutineListDto(
    @SerialName("protocol_version") val protocolVersion: Int,
    @SerialName("min_reader_version") val minReaderVersion: Int,
    @SerialName("published_at_ms") val publishedAtMs: Long,
    val routines: List<RoutineListEntryDto> = emptyList(),
)

@Serializable
internal class RoutineListEntryDto(val id: String, val hash: String)

@Serializable
internal class RoutineDto(
    @SerialName("protocol_version") val protocolVersion: Int,
    @SerialName("min_reader_version") val minReaderVersion: Int,
    val id: String,
    val name: String,
    val exercises: List<RoutineExerciseDto> = emptyList(),
    val records: List<RoutineRecordDto> = emptyList(),
)

@Serializable
internal class RoutineExerciseDto(
    val id: String,
    @SerialName("exercise_id") val exerciseId: String,
    @SerialName("exercise_name") val exerciseName: String,
    @SerialName("exercise_type") val exerciseType: String,
    val position: Int,
    @SerialName("superset_group_id") val supersetGroupId: String? = null,
    val notes: String? = null,
    val sets: List<RoutineSetDto> = emptyList(),
)

@Serializable
internal class RoutineSetDto(
    val id: String,
    val position: Int,
    @SerialName("set_type") val setType: String,
    @SerialName("target_weight") val targetWeight: Double? = null,
    @SerialName("target_reps") val targetReps: Int? = null,
    @SerialName("target_duration_seconds") val targetDurationSeconds: Int? = null,
    @SerialName("target_distance_meters") val targetDistanceMeters: Double? = null,
)

@Serializable
internal class RoutineRecordDto(
    @SerialName("exercise_id") val exerciseId: String,
    @SerialName("record_type") val recordType: String,
    val value: Double,
)

@Serializable
internal class ProfileDto(
    @SerialName("protocol_version") val protocolVersion: Int,
    @SerialName("min_reader_version") val minReaderVersion: Int,
    val name: String,
    val sex: String? = null,
    @SerialName("birth_date") val birthDate: String? = null,
    @SerialName("height_cm") val heightCm: Double? = null,
    @SerialName("bodyweight_kg") val bodyweightKg: Double? = null,
)

// --- encode / decode ---

fun encodeRoutineList(list: RoutineList): String = wireJson.encodeToString(
    RoutineListDto.serializer(),
    RoutineListDto(
        PROTOCOL_VERSION,
        PROTOCOL_VERSION,
        list.publishedAtMs,
        list.routines.map { RoutineListEntryDto(it.id, it.hash) },
    ),
)

fun decodeRoutineList(payload: String): DecodeResult<RoutineList> =
    decodePayload(payload, RoutineListDto.serializer()) { dto ->
        requireNotNegative(dto.publishedAtMs, "published_at_ms")
        for (entry in dto.routines) require(entry.id.isNotBlank() && entry.hash.isNotBlank()) { "blank routine id or hash" }
        require(dto.routines.map { it.id }.toSet().size == dto.routines.size) { "duplicate routine id" }
        RoutineList(dto.routines.map { RoutineListEntry(it.id, it.hash) }, dto.publishedAtMs)
    }

/** Exercises and sets are written in position order and records by exercise, so equal routines encode equally. */
fun encodeRoutine(routine: RoutinePayload): String = wireJson.encodeToString(
    RoutineDto.serializer(),
    RoutineDto(
        protocolVersion = PROTOCOL_VERSION,
        minReaderVersion = PROTOCOL_VERSION,
        id = routine.id,
        name = routine.name,
        exercises = routine.exercises.sortedWith(compareBy({ it.position }, { it.id })).map { e ->
            RoutineExerciseDto(
                id = e.id,
                exerciseId = e.exerciseId,
                exerciseName = e.exerciseName,
                exerciseType = e.exerciseType,
                position = e.position,
                supersetGroupId = e.supersetGroupId,
                notes = e.notes,
                sets = e.sets.sortedWith(compareBy({ it.position }, { it.id })).map { s ->
                    RoutineSetDto(
                        id = s.id,
                        position = s.position,
                        setType = s.setType,
                        targetWeight = s.targetWeight,
                        targetReps = s.targetReps,
                        targetDurationSeconds = s.targetDurationSeconds,
                        targetDistanceMeters = s.targetDistanceMeters,
                    )
                },
            )
        },
        records = routine.records.sortedWith(compareBy({ it.exerciseId }, { it.recordType }))
            .map { RoutineRecordDto(it.exerciseId, it.recordType, it.value) },
    ),
)

fun decodeRoutine(payload: String): DecodeResult<RoutinePayload> =
    decodePayload(payload, RoutineDto.serializer()) { dto ->
        require(dto.id.isNotBlank()) { "blank routine id" }
        require(dto.exercises.map { it.id }.toSet().size == dto.exercises.size) { "duplicate routine exercise id" }
        val setIds = dto.exercises.flatMap { e -> e.sets.map { it.id } }
        require(setIds.toSet().size == setIds.size) { "duplicate routine set id" }
        for (e in dto.exercises) {
            require(e.id.isNotBlank() && e.exerciseId.isNotBlank()) { "blank exercise id" }
            require(e.position >= 0) { "negative exercise position" }
            for (s in e.sets) {
                require(s.id.isNotBlank()) { "blank set id" }
                require(s.position >= 0) { "negative set position" }
                requireFinite(s.targetWeight, "target_weight")
                requireFinite(s.targetDistanceMeters, "target_distance_meters")
            }
        }
        for (r in dto.records) {
            require(r.exerciseId.isNotBlank()) { "blank record exercise_id" }
            requireFinite(r.value, "record value")
        }
        RoutinePayload(
            id = dto.id,
            name = dto.name,
            exercises = dto.exercises.map { e ->
                RoutineExercise(
                    id = e.id,
                    exerciseId = e.exerciseId,
                    exerciseName = e.exerciseName,
                    exerciseType = e.exerciseType,
                    position = e.position,
                    supersetGroupId = e.supersetGroupId,
                    notes = e.notes,
                    sets = e.sets.map { s ->
                        RoutineSet(s.id, s.position, s.setType, s.targetWeight, s.targetReps, s.targetDurationSeconds, s.targetDistanceMeters)
                    }.sortedWith(compareBy({ it.position }, { it.id })),
                )
            }.sortedWith(compareBy({ it.position }, { it.id })),
            records = dto.records.map { RoutineRecord(it.exerciseId, it.recordType, it.value) }
                .sortedWith(compareBy({ it.exerciseId }, { it.recordType })),
        )
    }

fun encodeProfile(profile: ProfilePayload): String = wireJson.encodeToString(
    ProfileDto.serializer(),
    ProfileDto(
        PROTOCOL_VERSION,
        PROTOCOL_VERSION,
        profile.name,
        profile.sex,
        profile.birthDate,
        profile.heightCm,
        profile.bodyweightKg,
    ),
)

fun decodeProfile(payload: String): DecodeResult<ProfilePayload> =
    decodePayload(payload, ProfileDto.serializer()) { dto ->
        requireFinite(dto.heightCm, "height_cm")
        requireFinite(dto.bodyweightKg, "bodyweight_kg")
        ProfilePayload(dto.name, dto.sex, dto.birthDate, dto.heightCm, dto.bodyweightKg)
    }
