package app.pulsecoach.core

import java.time.LocalDate

object PromptBuilder {

    fun build(
        heightCm: Double,
        weightKg: Double,
        startDate: LocalDate,
        endDate: LocalDate,
        csvFileName: String,
        readiness: Int,
        readinessFormula: String,
        heightSource: String = "manual entry"
    ): String {
        val bmiVal = Profile.bmi(heightCm, weightKg)
        val bmiStr = if (bmiVal > 0) String.format("%.1f", bmiVal) else "unknown (no height/weight entered)"

        return """
Pulse Coach computed my readiness score for today as $readiness/100 ($readinessFormula). Use this as your starting point, verify it against the attached data, and build your coaching response from there.

You are my personal fitness & recovery coach. I'm attaching one CSV file exported from my phone's Health Connect store (Android's unified health data hub — it aggregates data from phone sensors and any connected wearables/apps that write into it, e.g. a fitness band, running app, or manual entries):

- $csvFileName — one row per raw health record, columns: data_type,timestamp,end_timestamp,value,unit,source
  - data_type is one of: steps, distance, active_calories, total_calories, heart_rate, resting_heart_rate, sleep_session, exercise_session, weight, height, oxygen_saturation
  - timestamp/end_timestamp are ISO-8601. For instantaneous samples (heart_rate, oxygen_saturation) only timestamp is set; end_timestamp is blank. For sessions (sleep_session, exercise_session) both are set and the duration is end_timestamp - timestamp.
  - source is the app/device package that wrote the record.
  - the last rows have data_type=summary: metric name in the timestamp column, value in the value column. They are pre-aggregated figures for the same period, so you can sanity-check your own recalculations against mine.

My stats (computed at export time, so you have them even before parsing the attachments):
- Height: ${if (heightCm > 0) "$heightCm cm (source: $heightSource)" else "not provided"}
- Weight: ${if (weightKg > 0) "$weightKg kg" else "not provided"}
- BMI: $bmiStr
- Export range: $startDate to $endDate

Please act as my coach using these exact formulas — show your substitutions (the actual numbers you plugged in), not just a final verdict, so I can check your math:

1. BMI = weight_kg / (height_m)^2. Recompute it from my stats above and flag if it looks off from what I gave you.
2. Sleep efficiency (%) = (total time asleep / total time in bed) * 100, per sleep_session row (time in bed = the full session duration; time asleep = session duration minus any explicit awake stages if present, otherwise treat the whole session as asleep).
3. Resting heart rate trend: plot/describe resting_heart_rate (or the lowest heart_rate samples overnight if resting_heart_rate rows are absent) day over day; a rising trend of >5 bpm over a few days vs. the rest of the period often signals accumulated fatigue, illness, or poor recovery.
4. Recovery-readiness score (0-100), computed daily as a weighted blend, each term normalized to 0-1 before weighting:
   readiness = 100 * (0.5 * sleep_score + 0.3 * hr_score + 0.2 * load_score)
   - sleep_score = min(1, last_night_sleep_hours / 8)
   - hr_score = clamp(1 - (today_resting_hr - personal_baseline_resting_hr) / 10, 0, 1)  [baseline = my own average resting HR over the whole exported period]
   - load_score = clamp(1 - (yesterday_active_calories / my_period_average_active_calories - 1), 0, 1)  [penalizes a day right after an unusually hard effort]
   Walk through these substitutions explicitly for at least the most recent day in the data.
5. Weekly step average vs. a 10,000 steps/day reference — report the ratio and whether I'm trending up or down across the period.
6. Active-vs-total calorie ratio = active_calories / total_calories, averaged over the period — a rough proxy for how much of my daily burn is intentional exercise vs. resting metabolism.

Using all of the above: identify trends and anomalies in my sleep, heart rate, and activity; tell me concretely what to do about rest and recovery in the next few days (not generic advice — tie it to the actual numbers you computed); and call out anything in the data that looks like a logging gap or an outlier worth double-checking rather than treating it as real.
        """.trimIndent()
    }
}
