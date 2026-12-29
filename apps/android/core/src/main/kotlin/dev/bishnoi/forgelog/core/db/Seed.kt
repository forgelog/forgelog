package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.domain.requireExerciseType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Reader

/**
 * Supplies the bundled exercise catalog JSON (`exercises.seed.json` in the app's assets). It is
 * invoked only when seeding is actually needed, so an already-seeded database never reads it.
 */
fun interface ExerciseSeedProvider {
    fun openReader(): Reader
}

@Serializable
data class RawSeedExercise(
    val id: String,
    val name: String,
    val equipment: String? = null,
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String>? = null,
    val instructions: List<String>? = null,
    val images: List<String>? = null,
    @SerialName("exercise_type") val exerciseType: String,
)

/** The values written to the `exercises` table for one seed entry. */
data class SeedExerciseRow(
    val id: String,
    val name: String,
    /** Null when the entry has no primary muscle (the NOT NULL column then makes INSERT OR IGNORE skip it). */
    val muscleGroup: String?,
    val equipment: String,
    val exerciseType: String,
    val isCustom: Int,
    val instructions: String,
    val images: String,
    val secondaryMuscles: String,
)

fun toExerciseRow(raw: RawSeedExercise): SeedExerciseRow = SeedExerciseRow(
    id = raw.id,
    name = raw.name,
    muscleGroup = raw.primaryMuscles.firstOrNull(),
    equipment = raw.equipment ?: "other",
    exerciseType = requireExerciseType(raw.exerciseType).wire,
    isCustom = 0,
    instructions = encodeStringList(raw.instructions ?: emptyList()),
    images = encodeStringList(raw.images ?: emptyList()),
    secondaryMuscles = encodeStringList(raw.secondaryMuscles ?: emptyList()),
)

private val seedJson = Json { ignoreUnknownKeys = true }

fun parseSeedExercises(provider: ExerciseSeedProvider): List<RawSeedExercise> {
    val text = provider.openReader().use { it.readText() }
    return seedJson.decodeFromString<List<RawSeedExercise>>(text)
}

internal object Seed {
    suspend fun seedExercises(db: ForgeDatabase, provider: ExerciseSeedProvider) {
        val seeded = db.first("SELECT COUNT(*) AS count FROM exercises WHERE is_custom = 0") { it.long(0) } ?: 0L
        if (seeded > 0) return

        val rows = parseSeedExercises(provider).map(::toExerciseRow)

        db.transaction { tx ->
            for (row in rows) {
                tx.run(
                    """INSERT OR IGNORE INTO exercises
                         (id, name, muscle_group, equipment, exercise_type, is_custom, instructions, images, secondary_muscles)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    row.id,
                    row.name,
                    row.muscleGroup,
                    row.equipment,
                    row.exerciseType,
                    row.isCustom,
                    row.instructions,
                    row.images,
                    row.secondaryMuscles,
                )
            }
        }
    }
}
