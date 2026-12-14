package io.github.childscreentime.model

import android.content.SharedPreferences
import io.github.childscreentime.utils.Utils

class CreditPreferences(
    private val sharedPreferences: SharedPreferences,
    todayAsString: String,
    private val listener: SharedPreferences.OnSharedPreferenceChangeListener,
    private val defaultMinutes: Long = DEFAULT_CREDIT.minutes,
) {
    private val key = todayAsString

    fun save(credit: Credit) {
        sharedPreferences.edit().putString(key, credit.asString()).apply()
        listener.onSharedPreferenceChanged(sharedPreferences, key)
    }

    /** Atomically saves an approved task reward and its idempotency key. */
    fun saveTaskGrantOnce(credit: Credit, submissionId: String): Boolean {
        return saveGrantedIds(credit, setOf(submissionId))
    }

    /** Credits each submission once, including when a parent approves a monthly batch. */
    fun saveTaskGrantsOnce(credit: Credit, rewards: Map<String, Int>): Boolean {
        val validRewards = rewards.filter { (id, minutes) -> id.isNotBlank() && minutes > 0 }
        if (validRewards.isEmpty()) return false

        val previouslyGranted = allGrantedSubmissionIds()
        val newRewards = validRewards.filterKeys { it !in previouslyGranted }
        if (newRewards.isEmpty()) return true

        val updatedCredit = credit.copy(minutes = credit.minutes + newRewards.values.sum())
        return saveGrantedIds(updatedCredit, newRewards.keys)
    }

    fun hasTaskGrant(submissionId: String): Boolean = submissionId in allGrantedSubmissionIds()

    private fun saveGrantedIds(credit: Credit, submissionIds: Set<String>): Boolean {
        if (submissionIds.isEmpty()) return false
        val allGranted = allGrantedSubmissionIds()
        if (submissionIds.any { it in allGranted }) return false

        val globalGrants = sharedPreferences.getStringSet(GLOBAL_TASK_GRANTS_KEY, emptySet())
            .orEmpty().toMutableSet().apply { addAll(submissionIds) }
        val todayGrantsKey = "$key$LEGACY_TASK_GRANTS_SUFFIX"
        val todayGrants = sharedPreferences.getStringSet(todayGrantsKey, emptySet())
            .orEmpty().toMutableSet().apply { addAll(submissionIds) }
        val saved = sharedPreferences.edit()
            .putString(key, credit.asString())
            .putStringSet(GLOBAL_TASK_GRANTS_KEY, globalGrants)
            .putStringSet(todayGrantsKey, todayGrants)
            .commit()
        if (saved) listener.onSharedPreferenceChanged(sharedPreferences, key)
        return saved
    }

    private fun allGrantedSubmissionIds(): Set<String> = buildSet {
        addAll(sharedPreferences.getStringSet(GLOBAL_TASK_GRANTS_KEY, emptySet()).orEmpty())
        sharedPreferences.all.forEach { (preferenceKey, value) ->
            if (preferenceKey.endsWith(LEGACY_TASK_GRANTS_SUFFIX)) {
                (value as? Set<*>)?.filterIsInstance<String>()?.let(::addAll)
            }
        }
    }

    fun get(): Credit = Credit.fromString(getAsString())

    fun getAsString(): String {
        val defaultCredit = Credit(defaultMinutes.coerceAtLeast(0), 0, 0).asString()
        return sharedPreferences.getString(key, defaultCredit) ?: defaultCredit
    }

    companion object {
        private const val GLOBAL_TASK_GRANTS_KEY = "approved_task_grants"
        private const val LEGACY_TASK_GRANTS_SUFFIX = "_approved_task_grants"

        @JvmField
        val DEFAULT_CREDIT = Credit(20, 1, 1)

        @JvmStatic
        fun getTodayCreditPreferences(
            sharedPreferences: SharedPreferences,
            listener: SharedPreferences.OnSharedPreferenceChangeListener,
            defaultMinutes: Long = DEFAULT_CREDIT.minutes,
        ) = CreditPreferences(sharedPreferences, Utils.getTodayAsString(), listener, defaultMinutes)
    }
}
