package app.pulsecoach.core

import android.content.Context

object Profile {
    private const val PREFS = "pulse_coach_profile"

    fun getHeightCm(ctx: Context): Double =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat("height_cm", 0f).toDouble()

    fun getWeightKg(ctx: Context): Double =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat("weight_kg", 0f).toDouble()

    fun save(ctx: Context, heightCm: Double, weightKg: Double) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("height_cm", heightCm.toFloat())
            .putFloat("weight_kg", weightKg.toFloat())
            .apply()
    }

    fun bmi(heightCm: Double, weightKg: Double): Double {
        if (heightCm <= 0 || weightKg <= 0) return 0.0
        val hM = heightCm / 100.0
        return weightKg / (hM * hM)
    }
}
