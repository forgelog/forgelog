package dev.bishnoi.forgelog.core.db

import dev.bishnoi.forgelog.core.model.SetType
import dev.bishnoi.forgelog.core.support.StoreRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Port of db/__tests__/mobileStore.test.ts. */
class MobileStoreTest {
    @get:Rule val rule = StoreRule()
    private val store get() = rule.store

    private fun routineInput(name: String, exerciseId: String, sets: List<SaveRoutineSetInput> = emptyList()) =
        SaveRoutineDraftInput(
            name = name,
            notes = null,
            exercises = listOf(SaveRoutineExerciseInput(exerciseId = exerciseId, exerciseType = "weight_reps", notes = null, sets = sets)),
        )

    @Test
    fun `mobileStore omits invariant-breaking workout and record primitives`() {
        fun methods(type: Class<*>) = type.methods.map { it.name }.toSet()
        // The public MobileStore has no raw transaction entry point other than the use-case one.
        assertFalse("transaction" in methods(MobileStore::class.java))
        val workouts = methods(MobileWorkouts::class.java)
        for (name in listOf("start", "updateSet", "removeSet", "removeExercise", "remove")) assertFalse(name in workouts, name)
        val records = methods(MobileRecords::class.java)
        for (name in listOf("replaceForExercise", "clearSetReference")) assertFalse(name in records, name)
    }

    @Test
    fun `mobileStore exposes feature operations through one persistence entry point`() = runBlocking {
        val bench = rule.seededExercise("Barbell Bench Press - Medium Grip")

        store.profile.completeOnboarding(OnboardingProfile(name = "Jordan", bodyweightKg = 75.0))
        assertEquals("Jordan", store.profile.get().name)

        val routine = store.routines.saveDraft(
            routineInput(
                "Facade routine",
                bench.id,
                listOf(SaveRoutineSetInput(SetType.NORMAL, 80.0, 5, null, null)),
            ),
        )

        val workout = store.runInTransaction { it.workoutReplicas.start(routineId = routine.id) }
        val detail = assertNotNull(store.workouts.getDetail(workout.id))
        assertEquals(workout.id, detail.id)
        assertEquals(listOf(bench.id), detail.exercises.map { it.exerciseId })
        store.workouts.updateName(workout.id, "Renamed active workout")
        assertEquals("Renamed active workout", store.workouts.getDetail(workout.id)?.name)
    }

    @Test
    fun `transaction supplies a bound store and returns its result`() = runBlocking {
        val result = store.runInTransaction { bound ->
            val exercise = bound.exercises.list(ExerciseFilters(search = "Barbell Bench Press")).first()
            bound.routines.saveDraft(routineInput("Transactional routine", exercise.id)).name
        }
        assertEquals("Transactional routine", result)
        assertEquals(listOf("Transactional routine"), store.routines.list().map { it.name })
    }

    @Test
    fun `transaction-bound atomic operations do not nest and roll back together`() = runBlocking {
        val error = assertFailsWith<IllegalStateException> {
            store.runInTransaction { bound ->
                bound.workouts.start(name = "Rolled back workout")
                throw IllegalStateException("abort transaction")
            }
        }
        assertEquals("abort transaction", error.message)
        assertNull(store.workouts.getActive())
    }

    @Test
    fun `overlapping exclusive transactions isolate rollback from the next commit`() = runBlocking {
        val firstCanFinish = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())

        val failing = async {
            runCatching {
                store.runInTransaction { bound ->
                    val exercise = bound.exercises.list(ExerciseFilters(search = "Barbell Bench Press")).first()
                    bound.routines.saveDraft(routineInput("Rolled back routine", exercise.id))
                    events += "first write"
                    firstStarted.complete(Unit)
                    firstCanFinish.await()
                    throw IllegalStateException("abort first transaction")
                }
            }
        }
        firstStarted.await()
        val successful = async {
            store.runInTransaction { bound ->
                events += "second start"
                val exercise = bound.exercises.list(ExerciseFilters(search = "Barbell Bench Press")).first()
                bound.routines.saveDraft(routineInput("Committed routine", exercise.id))
            }
        }
        repeat(20) { yield() }
        assertEquals(listOf("first write"), events.toList())

        firstCanFinish.complete(Unit)
        assertEquals("abort first transaction", failing.await().exceptionOrNull()?.message)
        successful.await()

        assertEquals(listOf("first write", "second start"), events.toList())
        assertEquals(listOf("Committed routine"), store.routines.list().map { it.name })
    }
}
