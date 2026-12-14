package io.github.childscreentime

import android.content.Context
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.childscreentime.model.FamilyTask
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.model.GoalFulfillment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class FamilyTaskMonthlyReviewTest {
    private lateinit var preferences: SharedPreferences
    private lateinit var originalPreferences: Map<String, *>
    private lateinit var taskStore: FamilyTaskStore

    @Before
    fun saveAndClearTaskPreferences() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        preferences = context.getSharedPreferences("familyflow_tasks", Context.MODE_PRIVATE)
        originalPreferences = preferences.all
        preferences.edit().clear().commit()
        taskStore = FamilyTaskStore(context)
    }

    @After
    fun restoreTaskPreferences() {
        val editor = preferences.edit().clear()
        originalPreferences.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                else -> error("Unsupported preference type for $key")
            }
        }
        editor.commit()
    }

    @Test
    fun previousMonthBlocksTasksUntilParentCompletesReview() {
        val previousMonth = YearMonth.of(2026, 11)
        val firstDayOfNewMonth = LocalDate.of(2026, 12, 1)
        saveSubmission(previousMonth, status = "PENDING")

        assertEquals(previousMonth, taskStore.monthForParentReview(firstDayOfNewMonth))
        assertEquals(previousMonth, taskStore.taskSubmissionLockMonth(firstDayOfNewMonth))
        assertFalse(taskStore.completeMonthlyReview(previousMonth))

        assertEquals(1, taskStore.approvePendingSubmissions(previousMonth).size)
        assertTrue(taskStore.completeMonthlyReview(previousMonth))
        assertNull(taskStore.taskSubmissionLockMonth(firstDayOfNewMonth))
    }

    @Test
    fun lastDayPausesTasksAndMakesCurrentMonthReviewAvailable() {
        val month = YearMonth.of(2026, 11)
        saveSubmission(month, status = "APPROVED")

        assertNull(taskStore.monthForParentReview(month.atDay(month.lengthOfMonth() - 1)))
        assertNull(taskStore.taskSubmissionLockMonth(month.atDay(month.lengthOfMonth() - 1)))
        assertEquals(month, taskStore.monthForParentReview(month.atDay(month.lengthOfMonth())))
        assertEquals(month, taskStore.taskSubmissionLockMonth(month.atDay(month.lengthOfMonth())))
    }

    @Test
    fun parentCanMarkAnActiveGoalAsDelivered() {
        val goal = requireNotNull(taskStore.addGoal("Bicicleta"))
        assertNotNull(taskStore.saveGoalPrice(goal.id, 12_500))
        assertTrue(taskStore.setActiveGoal(goal.id))

        val fulfilled = requireNotNull(taskStore.fulfillGoal(goal.id, GoalFulfillment.ITEM_DELIVERED))

        assertEquals(GoalFulfillment.ITEM_DELIVERED, fulfilled.fulfillment)
        assertTrue(fulfilled.fulfilledAt > 0L)
        assertNull(taskStore.activeGoal())
        assertEquals(GoalFulfillment.ITEM_DELIVERED, taskStore.goals().single().fulfillment)
        assertNull(taskStore.fulfillGoal(goal.id, GoalFulfillment.PAID_IN_CASH))
    }

    @Test
    fun parentCanRecordAnApprovedGoalAsPaidInCash() {
        val goal = requireNotNull(taskStore.addGoal("Livro"))
        assertNotNull(taskStore.saveGoalPrice(goal.id, 4_000))

        val fulfilled = requireNotNull(taskStore.fulfillGoal(goal.id, GoalFulfillment.PAID_IN_CASH))

        assertEquals(GoalFulfillment.PAID_IN_CASH, fulfilled.fulfillment)
        assertEquals(GoalFulfillment.PAID_IN_CASH, taskStore.goals().single().fulfillment)
    }

    @Test
    fun parentCanApproveCurrentMonthSubmissionsBeforeReviewDay() {
        val month = YearMonth.now()
        saveSubmission(month, status = "PENDING")

        assertEquals(1, taskStore.approvePendingSubmissions(month).size)
        assertEquals("APPROVED", taskStore.submissionsInMonth(month).single().status.name)
        assertEquals(1, taskStore.approvedDaysIn(month).size)
    }

    private fun saveSubmission(month: YearMonth, status: String) {
        val submittedAt = month.atDay(20).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val submission = JSONObject()
            .put("id", "monthly-review-test")
            .put("taskId", "reading")
            .put("taskTitle", "Ler")
            .put("rewardMinutes", 20)
            .put("submittedAt", submittedAt)
            .put("status", status)
            .put("note", "")
            .put("photoUri", JSONObject.NULL)
            .put("feedback", "")
            .put("reviewedAt", 0L)
            .put("rewardGranted", true)
        preferences.edit().putString("submissions_json", JSONArray().put(submission).toString()).commit()
    }
}
