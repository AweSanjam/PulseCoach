package app.pulsecoach.core

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ExportSelection(
    val fitness: Boolean,
    val workouts: Boolean,
    val sleep: Boolean,
    val heart: Boolean
)

class HealthExporter(private val context: Context) {

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun prefillHeightWeight(): Pair<Double, Double> {
        var h = 0.0
        var w = 0.0
        runCatching {
            val rr = client.readRecords(ReadRecordsRequest(HeightRecord::class, TimeRangeFilter.before(Instant.now())))
            rr.records.maxByOrNull { it.time }?.let { h = it.height.inMeters * 100.0 }
        }
        runCatching {
            val rr = client.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.before(Instant.now())))
            rr.records.maxByOrNull { it.time }?.let { w = it.weight.inKilograms }
        }
        return h to w
    }

    data class ExportResult(val csvFile: File, val readiness: Int, val readinessFormula: String)

    suspend fun export(
        selection: ExportSelection,
        start: LocalDate,
        end: LocalDate,
        heightCm: Double,
        weightKg: Double,
        heightSource: String = "manual entry"
    ): ExportResult {
        val zone = ZoneId.systemDefault()
        val startInstant = start.atStartOfDay(zone).toInstant()
        val endInstant = end.plusDays(1).atStartOfDay(zone).toInstant()
        val range = TimeRangeFilter.between(startInstant, endInstant)

        val rows = StringBuilder("data_type,timestamp,end_timestamp,value,unit,source\n")

        var totalSteps = 0.0
        var totalActiveCal = 0.0
        var totalCal = 0.0
        val restingHrs = mutableListOf<Double>()
        val sleepHours = mutableListOf<Double>()
        val activeCalEntries = mutableListOf<Double>()

        val includeFitness = selection.fitness
        val includeWorkouts = selection.workouts
        val includeSleep = selection.sleep
        val includeHeart = selection.heart

        if (includeFitness) {
            runCatching {
                client.readRecords(ReadRecordsRequest(StepsRecord::class, range)).records.forEach {
                    rows.append("steps,${it.startTime},${it.endTime},${it.count},count,${it.metadata.dataOrigin.packageName}\n")
                    totalSteps += it.count
                }
            }
            runCatching {
                client.readRecords(ReadRecordsRequest(DistanceRecord::class, range)).records.forEach {
                    rows.append("distance,${it.startTime},${it.endTime},${it.distance.inMeters},meters,${it.metadata.dataOrigin.packageName}\n")
                }
            }
            runCatching {
                client.readRecords(ReadRecordsRequest(ActiveCaloriesBurnedRecord::class, range)).records.forEach {
                    rows.append("active_calories,${it.startTime},${it.endTime},${it.energy.inKilocalories},kcal,${it.metadata.dataOrigin.packageName}\n")
                    totalActiveCal += it.energy.inKilocalories
                    activeCalEntries.add(it.energy.inKilocalories)
                }
            }
            runCatching {
                client.readRecords(ReadRecordsRequest(TotalCaloriesBurnedRecord::class, range)).records.forEach {
                    rows.append("total_calories,${it.startTime},${it.endTime},${it.energy.inKilocalories},kcal,${it.metadata.dataOrigin.packageName}\n")
                    totalCal += it.energy.inKilocalories
                }
            }
        }

        if (includeWorkouts) {
            runCatching {
                client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range)).records.forEach {
                    rows.append("exercise_session,${it.startTime},${it.endTime},${it.exerciseType},type_code,${it.metadata.dataOrigin.packageName}\n")
                }
            }
        }

        if (includeSleep) {
            runCatching {
                client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, range)).records.forEach {
                    val hours = java.time.Duration.between(it.startTime, it.endTime).toMinutes() / 60.0
                    rows.append("sleep_session,${it.startTime},${it.endTime},${"%.2f".format(hours)},hours,${it.metadata.dataOrigin.packageName}\n")
                    sleepHours.add(hours)
                }
            }
        }

        if (includeHeart) {
            runCatching {
                client.readRecords(ReadRecordsRequest(HeartRateRecord::class, range)).records.forEach { rec ->
                    rec.samples.forEach { s ->
                        rows.append("heart_rate,${s.time},,${s.beatsPerMinute},bpm,${rec.metadata.dataOrigin.packageName}\n")
                    }
                }
            }
            runCatching {
                client.readRecords(ReadRecordsRequest(RestingHeartRateRecord::class, range)).records.forEach {
                    rows.append("resting_heart_rate,${it.time},,${it.beatsPerMinute},bpm,${it.metadata.dataOrigin.packageName}\n")
                    restingHrs.add(it.beatsPerMinute.toDouble())
                }
            }
            runCatching {
                client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, range)).records.forEach {
                    rows.append("oxygen_saturation,${it.time},,${it.percentage.value},percent,${it.metadata.dataOrigin.packageName}\n")
                }
            }
        }

        runCatching {
            client.readRecords(ReadRecordsRequest(WeightRecord::class, range)).records.forEach {
                rows.append("weight,${it.time},,${it.weight.inKilograms},kg,${it.metadata.dataOrigin.packageName}\n")
            }
        }
        runCatching {
            client.readRecords(ReadRecordsRequest(HeightRecord::class, range)).records.forEach {
                rows.append("height,${it.time},,${it.height.inMeters * 100.0},cm,${it.metadata.dataOrigin.packageName}\n")
            }
        }

        val days = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1
        val avgSleep = if (sleepHours.isNotEmpty()) sleepHours.average() else 0.0
        val avgRestingHr = if (restingHrs.isNotEmpty()) restingHrs.average() else 0.0
        val bmiVal = Profile.bmi(heightCm, weightKg)

        val summary = StringBuilder("metric,value\n")
        summary.append("days_covered,$days\n")
        summary.append("total_steps,${"%.0f".format(totalSteps)}\n")
        summary.append("total_active_calories_kcal,${"%.0f".format(totalActiveCal)}\n")
        summary.append("total_calories_kcal,${"%.0f".format(totalCal)}\n")
        summary.append("avg_sleep_hours_per_session,${"%.2f".format(avgSleep)}\n")
        summary.append("avg_resting_heart_rate_bpm,${"%.1f".format(avgRestingHr)}\n")
        summary.append("height_cm,${"%.1f".format(heightCm)}\n")
        summary.append("height_source,$heightSource\n")
        summary.append("weight_kg,${"%.1f".format(weightKg)}\n")
        summary.append("bmi,${"%.1f".format(bmiVal)}\n")

        val lastNightSleep = if (sleepHours.isNotEmpty()) sleepHours.last() else avgSleep
        val todayRestingHr = if (restingHrs.isNotEmpty()) restingHrs.last() else avgRestingHr
        val avgActivePerDay = if (days > 0) totalActiveCal / days else 0.0
        val yesterdayActive = if (activeCalEntries.isNotEmpty()) activeCalEntries.last() else avgActivePerDay

        val sleepScore = (lastNightSleep / 8.0).coerceIn(0.0, 1.0)
        val hrScore = if (avgRestingHr > 0) (1.0 - (todayRestingHr - avgRestingHr) / 10.0).coerceIn(0.0, 1.0) else 1.0
        val loadScore = if (avgActivePerDay > 0) (1.0 - (yesterdayActive / avgActivePerDay - 1.0)).coerceIn(0.0, 1.0) else 1.0
        val readinessRaw = 100.0 * (0.5 * sleepScore + 0.3 * hrScore + 0.2 * loadScore)
        val readiness = readinessRaw.coerceIn(0.0, 100.0).toInt()

        val readinessFormula = "readiness = 100*(0.5*sleep_score + 0.3*hr_score + 0.2*load_score); " +
            "sleep_score=min(1, ${"%.2f".format(lastNightSleep)}h/8h)=${"%.2f".format(sleepScore)}; " +
            "hr_score=clamp(1-(${"%.1f".format(todayRestingHr)}-${"%.1f".format(avgRestingHr)})/10,0,1)=${"%.2f".format(hrScore)}; " +
            "load_score=clamp(1-(${"%.0f".format(yesterdayActive)}kcal/${"%.0f".format(avgActivePerDay)}kcal-1),0,1)=${"%.2f".format(loadScore)} " +
            "=> readiness=${readiness}/100"

        summary.append("readiness_score,$readiness\n")
        summary.append("readiness_formula,\"$readinessFormula\"\n")

        // Summary rows go into the same single CSV (data_type=summary), one per metric.
        summary.lines().drop(1).filter { it.isNotBlank() }.forEach { line ->
            rows.append("summary,${line.substringBefore(',')},,${line.substringAfter(',')},,pulse_coach\n")
        }

        val promptText = PromptBuilder.build(
            heightCm, weightKg, start, end,
            "pulse_coach_data.csv",
            readiness, readinessFormula, heightSource
        )
        // The prompt is included at the top of the CSV as commented lines, so the file carries its own instructions.
        val csvHeader = "# ===== PULSE COACH PROMPT (paste into your AI, or use the attached file) =====\n" +
            promptText.lines().joinToString("\n") { "# $it" } + "\n# ===== END PROMPT =====\n#\n"

        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(java.time.LocalDateTime.now())
        val csvFile = File(dir, "pulse_coach_data_$stamp.csv")
        csvFile.writeText(csvHeader + rows.toString())
        return ExportResult(csvFile, readiness, readinessFormula)
    }
}
