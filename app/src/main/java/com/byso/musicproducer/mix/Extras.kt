package com.byso.musicproducer.mix

import android.content.Context

/** Mixer extras that can be switched on and off. */
object Extras {
    private fun p(c: Context) = c.getSharedPreferences("extras", Context.MODE_PRIVATE)
    fun smartBlend(c: Context) = p(c).getBoolean("smart", true)
    fun setSmartBlend(c: Context, on: Boolean) = p(c).edit().putBoolean("smart", on).apply()
    fun hum(c: Context) = p(c).getBoolean("hum", true)
    fun setHum(c: Context, on: Boolean) = p(c).edit().putBoolean("hum", on).apply()
}
