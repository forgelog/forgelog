package dev.bishnoi.forgelog.core.db.repositories

import dev.bishnoi.forgelog.core.db.CurrentMeasurement
import dev.bishnoi.forgelog.core.db.CurrentMeasurementValue
import dev.bishnoi.forgelog.core.db.DatabaseExecutor
import dev.bishnoi.forgelog.core.db.MeasurementDimension
import dev.bishnoi.forgelog.core.db.RecordMeasurementsInput
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.core.validation.BODYWEIGHT_MAX_KG
import dev.bishnoi.forgelog.core.validation.BODYWEIGHT_MIN_KG
import dev.bishnoi.forgelog.core.validation.ValidateNumberOptions
import dev.bishnoi.forgelog.core.validation.validateNumber
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId

object Measurements {
    suspend fun listCurrentMeasurements(db: DatabaseExecutor): List<CurrentMeasurement> = db.all(
        """SELECT
             types.id AS type_id,
             types.name AS type_name,
             types.dimension,
             types.canonical_unit,
             types.position,
             latest.id AS measurement_id,
             latest.canonical_value,
             latest.measured_at,
             latest.notes
           FROM measurement_types AS types
           LEFT JOIN measurements AS latest
             ON latest.rowid = (
               SELECT candidate.rowid
               FROM measurements AS candidate
               WHERE candidate.measurement_type_id = types.id
                 AND (
                   candidate.measurement_type_id != 'bodyweight'
                   OR candidate.canonical_value BETWEEN ?1 AND ?2
                 )
               ORDER BY candidate.measured_at DESC, candidate.created_at DESC, candidate.rowid DESC
               LIMIT 1
             )
           ORDER BY types.position""",
        BODYWEIGHT_MIN_KG,
        BODYWEIGHT_MAX_KG,
    ) { r ->
        val measurementId = r.textOrNull(5)
        val value = r.doubleOrNull(6)
        val measuredAt = r.textOrNull(7)
        CurrentMeasurement(
            id = r.text(0),
            name = r.text(1),
            dimension = MeasurementDimension.fromWire(r.text(2)),
            canonicalUnit = r.text(3),
            position = r.int(4),
            current = if (measurementId == null || value == null || measuredAt == null) {
                null
            } else {
                CurrentMeasurementValue(measurementId, value, measuredAt, r.textOrNull(8))
            },
        )
    }

    suspend fun recordMeasurements(db: DatabaseExecutor, input: RecordMeasurementsInput) {
        validateMeasuredAt(input.measuredAt, db)

        val seenTypes = HashSet<String>()
        for (value in input.values) {
            if (!value.canonicalValue.isFinite() || value.canonicalValue < 0) {
                throw IllegalArgumentException("Measurement values must be zero or greater.")
            }
            if (value.measurementTypeId == "bodyweight") {
                val result = validateNumber(
                    value.canonicalValue,
                    ValidateNumberOptions(BODYWEIGHT_MIN_KG, BODYWEIGHT_MAX_KG, "Bodyweight"),
                )
                if (result.error != null) throw IllegalArgumentException(result.error)
            }
            if (!seenTypes.add(value.measurementTypeId)) {
                throw IllegalArgumentException("Each measurement type can only be recorded once.")
            }

            val type = db.first("SELECT id FROM measurement_types WHERE id = ?", value.measurementTypeId) { it.text(0) }
            if (type == null) throw IllegalArgumentException("Measurement type not found.")

            db.run(
                """INSERT INTO measurements
                     (id, measurement_type_id, canonical_value, measured_at, notes)
                   VALUES (?, ?, ?, ?, ?)""",
                db.newId(),
                value.measurementTypeId,
                value.canonicalValue,
                input.measuredAt,
                value.notes?.let(::jsTrim)?.ifEmpty { null },
            )
        }

        if ("bodyweight" in seenTypes) {
            syncProfileBodyweightFromMeasurements(db)
        }
    }

    private suspend fun syncProfileBodyweightFromMeasurements(db: DatabaseExecutor) {
        db.run(
            """UPDATE profile
                  SET bodyweight_kg = (
                    SELECT canonical_value
                      FROM measurements
                     WHERE measurement_type_id = 'bodyweight'
                       AND canonical_value BETWEEN ?1 AND ?2
                     ORDER BY measured_at DESC, created_at DESC, rowid DESC
                     LIMIT 1
                  )
                WHERE id = 0""",
            BODYWEIGHT_MIN_KG,
            BODYWEIGHT_MAX_KG,
        )
    }

    private val DATE_SHAPE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private fun validateMeasuredAt(measuredAt: String, db: DatabaseExecutor) {
        if (!DATE_SHAPE.matches(measuredAt)) throw IllegalArgumentException("Measurement date is invalid.")
        val year = measuredAt.substring(0, 4).toInt()
        val month = measuredAt.substring(5, 7).toInt()
        val day = measuredAt.substring(8, 10).toInt()
        // JS `new Date(year, ...)` maps years 0..99 to 1900..1999, so those never round-trip.
        if (year < 100) throw IllegalArgumentException("Measurement date is invalid.")
        try {
            LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("Measurement date is invalid.")
        }
        val today = db.clock.instant().atZone(ZoneId.systemDefault()).toLocalDate()
        val todayKey = "%04d-%02d-%02d".format(java.util.Locale.ROOT, today.year, today.monthValue, today.dayOfMonth)
        if (measuredAt > todayKey) throw IllegalArgumentException("Measurement date cannot be in the future.")
    }
}
