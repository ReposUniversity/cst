package io.github.childscreentime.model

import android.content.SharedPreferences
import io.github.childscreentime.utils.Utils

class CreditPreferences(
    private val sharedPreferences: SharedPreferences,
    todayAsString: String,
    private val listener: SharedPreferences.OnSharedPreferenceChangeListener,
) {
    private val key = todayAsString

    fun save(credit: Credit) {
        sharedPreferences.edit().putString(key, credit.asString()).apply()
        listener.onSharedPreferenceChanged(sharedPreferences, key)
    }

    fun get(): Credit = Credit.fromString(getAsString())

    fun getAsString(): String = sharedPreferences.getString(key, DEFAULT_CREDIT.asString())
        ?: DEFAULT_CREDIT.asString()

    companion object {
        @JvmField
        val DEFAULT_CREDIT = Credit(20, 1, 1)

        @JvmStatic
        fun getTodayCreditPreferences(
            sharedPreferences: SharedPreferences,
            listener: SharedPreferences.OnSharedPreferenceChangeListener,
        ) = CreditPreferences(sharedPreferences, Utils.getTodayAsString(), listener)
    }
}
