package io.github.childscreentime.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class ReviewStatus { PENDING, APPROVED, NEEDS_CHANGES }
enum class GoalFulfillment { NONE, ITEM_DELIVERED, PAID_IN_CASH }

data class FamilyTask(
    val id: String,
    val title: String,
    val description: String,
    val rewardMinutes: Int,
    val photoRequired: Boolean,
    val autoApproveDaily: Boolean = false,
)

data class TaskSubmission(
    val id: String,
    val taskId: String,
    val taskTitle: String,
    val rewardMinutes: Int,
    val submittedAt: Long,
    val status: ReviewStatus,
    val note: String,
    val photoUri: String?,
    val feedback: String,
    val reviewedAt: Long,
    val rewardGranted: Boolean = false,
)

data class ChildGoal(
    val id: String,
    val title: String,
    val priceCents: Int?,
    val approved: Boolean,
    val fulfillment: GoalFulfillment = GoalFulfillment.NONE,
    val fulfilledAt: Long = 0L,
)

/** Local task, review, child-label and daily-limit storage for this device. */
class FamilyTaskStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    val childName: String
        get() = preferences.getString(KEY_CHILD_NAME, DEFAULT_CHILD_NAME).orEmpty().ifBlank { DEFAULT_CHILD_NAME }

    val dailyLimitMinutes: Int
        get() = preferences.getInt(KEY_DAILY_LIMIT, Credit.DEFAULT_CREDIT.minutes.toInt()).coerceAtLeast(0)

    val pointValueCents: Int?
        get() = if (preferences.contains(KEY_POINT_VALUE_CENTS)) {
            preferences.getInt(KEY_POINT_VALUE_CENTS, 0).coerceAtLeast(0)
        } else {
            null
        }

    val isTodayUnlocked: Boolean
        get() = preferences.getString(KEY_UNLOCKED_DAY, null) == todayKey()

    fun blockedAppPackages(): Set<String> = preferences.getStringSet(KEY_BLOCKED_APPS, emptySet()).orEmpty().toSet()

    fun isAppBlocked(packageName: String): Boolean = packageName in blockedAppPackages()

    fun setAppBlocked(packageName: String, blocked: Boolean) {
        if (packageName.isBlank()) return
        val packages = blockedAppPackages().toMutableSet().apply {
            if (blocked) add(packageName) else remove(packageName)
        }
        preferences.edit().putStringSet(KEY_BLOCKED_APPS, packages.toSet()).apply()
    }

    fun appDailyLimits(): Map<String, Int> {
        val saved = preferences.getString(KEY_APP_LIMITS, null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(saved)
            json.keys().asSequence().mapNotNull { packageName ->
                json.optInt(packageName, 0).takeIf { it in 1..MAX_DAILY_LIMIT_MINUTES }?.let { packageName to it }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun appDailyLimitMinutes(packageName: String): Int? = appDailyLimits()[packageName]

    fun setAppDailyLimitMinutes(packageName: String, minutes: Int?) {
        if (packageName.isBlank() || (minutes != null && minutes !in 1..MAX_DAILY_LIMIT_MINUTES)) return
        val limits = appDailyLimits().toMutableMap()
        if (minutes == null) limits.remove(packageName) else limits[packageName] = minutes
        val json = JSONObject().apply { limits.forEach { (key, value) -> put(key, value) } }
        preferences.edit().putString(KEY_APP_LIMITS, json.toString()).apply()
    }

    fun hasAppRestrictions(): Boolean = blockedAppPackages().isNotEmpty() || appDailyLimits().isNotEmpty()

    fun setChildName(value: String) {
        val cleanName = value.trim().take(MAX_CHILD_NAME_LENGTH).ifBlank { DEFAULT_CHILD_NAME }
        preferences.edit().putString(KEY_CHILD_NAME, cleanName).apply()
    }

    fun setDailyLimitMinutes(minutes: Int) {
        preferences.edit().putInt(KEY_DAILY_LIMIT, minutes.coerceIn(0, MAX_DAILY_LIMIT_MINUTES)).apply()
    }

    fun setPointValueCents(cents: Int) {
        preferences.edit().putInt(KEY_POINT_VALUE_CENTS, cents.coerceAtLeast(0)).apply()
    }

    fun goals(): List<ChildGoal> {
        val saved = preferences.getString(KEY_GOALS, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(saved)
            (0 until json.length()).map { index ->
                val item = json.getJSONObject(index)
                ChildGoal(
                    id = item.getString("id"),
                    title = item.getString("title"),
                    priceCents = if (item.isNull("priceCents")) null else item.optInt("priceCents").coerceAtLeast(0),
                    approved = item.optBoolean("approved"),
                    fulfillment = runCatching {
                        GoalFulfillment.valueOf(item.optString("fulfillment", GoalFulfillment.NONE.name))
                    }.getOrDefault(GoalFulfillment.NONE),
                    fulfilledAt = item.optLong("fulfilledAt"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun addGoal(title: String): ChildGoal? {
        val cleanTitle = title.trim().take(MAX_GOAL_TITLE_LENGTH)
        val current = goals()
        if (cleanTitle.isBlank() || current.size >= MAX_GOALS || current.any { it.title.equals(cleanTitle, ignoreCase = true) }) return null
        val goal = ChildGoal(UUID.randomUUID().toString(), cleanTitle, null, approved = false)
        saveGoals(current + goal)
        return goal
    }

    /** Saving a price also approves a new child suggestion. */
    fun saveGoalPrice(goalId: String, priceCents: Int): ChildGoal? {
        if (priceCents !in 1..MAX_GOAL_PRICE_CENTS) return null
        val current = goals()
        val index = current.indexOfFirst { it.id == goalId }
        if (index == -1) return null
        if (current[index].fulfillment != GoalFulfillment.NONE) return null
        val updated = current[index].copy(priceCents = priceCents, approved = true)
        saveGoals(current.toMutableList().apply { this[index] = updated })
        return updated
    }

    fun deleteGoal(goalId: String): Boolean {
        val current = goals()
        if (current.none { it.id == goalId }) return false
        saveGoals(current.filterNot { it.id == goalId })
        if (preferences.getString(KEY_ACTIVE_GOAL_ID, null) == goalId) {
            preferences.edit().remove(KEY_ACTIVE_GOAL_ID).apply()
        }
        return true
    }

    fun fulfillGoal(goalId: String, fulfillment: GoalFulfillment): ChildGoal? {
        if (fulfillment == GoalFulfillment.NONE) return null
        val current = goals()
        val index = current.indexOfFirst { it.id == goalId }
        if (index == -1) return null
        val goal = current[index]
        if (!goal.approved || goal.priceCents == null || goal.fulfillment != GoalFulfillment.NONE) return null
        val updated = goal.copy(fulfillment = fulfillment, fulfilledAt = System.currentTimeMillis())
        saveGoals(current.toMutableList().apply { this[index] = updated })
        if (preferences.getString(KEY_ACTIVE_GOAL_ID, null) == goalId) {
            preferences.edit().remove(KEY_ACTIVE_GOAL_ID).apply()
        }
        return updated
    }

    fun activeGoal(): ChildGoal? {
        val activeId = preferences.getString(KEY_ACTIVE_GOAL_ID, null) ?: return null
        return goals().firstOrNull {
            it.id == activeId && it.approved && it.priceCents != null && it.fulfillment == GoalFulfillment.NONE
        }
    }

    fun setActiveGoal(goalId: String): Boolean {
        val goal = goals().firstOrNull {
            it.id == goalId && it.approved && it.priceCents != null && it.fulfillment == GoalFulfillment.NONE
        } ?: return false
        preferences.edit().putString(KEY_ACTIVE_GOAL_ID, goal.id).apply()
        return true
    }

    fun unlockToday() {
        preferences.edit().putString(KEY_UNLOCKED_DAY, todayKey()).apply()
    }

    fun tasks(): List<FamilyTask> {
        val saved = preferences.getString(KEY_TASKS, null)
        if (saved == null) {
            return DEFAULT_TASKS.also(::saveTasks)
        }
        return runCatching {
            val json = JSONArray(saved)
            (0 until json.length()).map { index ->
                val item = json.getJSONObject(index)
                FamilyTask(
                    id = item.getString("id"),
                    title = item.getString("title"),
                    description = item.optString("description"),
                    rewardMinutes = item.getInt("rewardMinutes").coerceAtLeast(1),
                    photoRequired = item.optBoolean("photoRequired"),
                    autoApproveDaily = item.optBoolean("autoApproveDaily", item.optBoolean("monthlyApproval")),
                )
            }
        }.getOrElse {
            DEFAULT_TASKS.also(::saveTasks)
        }
    }

    fun addTask(
        title: String,
        description: String,
        rewardMinutes: Int,
        photoRequired: Boolean,
        autoApproveDaily: Boolean = false,
    ): FamilyTask? {
        val cleanTitle = title.trim().take(MAX_TASK_TITLE_LENGTH)
        if (cleanTitle.isBlank() || rewardMinutes !in 1..MAX_REWARD_MINUTES) return null
        val task = FamilyTask(
            UUID.randomUUID().toString(), cleanTitle, description.trim(), rewardMinutes, photoRequired, autoApproveDaily,
        )
        saveTasks(tasks() + task)
        return task
    }

    fun updateTask(
        id: String,
        title: String,
        description: String,
        rewardMinutes: Int,
        photoRequired: Boolean,
    ): FamilyTask? {
        val cleanTitle = title.trim().take(MAX_TASK_TITLE_LENGTH)
        if (cleanTitle.isBlank() || rewardMinutes !in 1..MAX_REWARD_MINUTES) return null
        val currentTasks = tasks()
        val existing = currentTasks.firstOrNull { it.id == id } ?: return null
        val updated = existing.copy(
            title = cleanTitle,
            description = description.trim().take(MAX_TASK_DESCRIPTION_LENGTH),
            rewardMinutes = rewardMinutes,
            photoRequired = photoRequired,
        )
        saveTasks(currentTasks.map { if (it.id == id) updated else it })
        return updated
    }

    fun deleteTask(id: String): Boolean {
        val currentTasks = tasks()
        if (currentTasks.none { it.id == id }) return false
        saveTasks(currentTasks.filterNot { it.id == id })
        return true
    }

    fun todaySubmissions(): List<TaskSubmission> = submissions().filter { dayKey(it.submittedAt) == todayKey() }

    fun latestTodaySubmission(taskId: String): TaskSubmission? =
        todaySubmissions().filter { it.taskId == taskId }.maxByOrNull { it.submittedAt }

    fun pendingSubmissions(): List<TaskSubmission> =
        submissions().filter { it.status == ReviewStatus.PENDING }.sortedBy { it.submittedAt }

    fun submissionsInMonth(month: YearMonth): List<TaskSubmission> = submissions()
        .filter { YearMonth.from(localDate(it.submittedAt)) == month }
        .sortedBy { it.submittedAt }

    /** Months removed from the review list keep all their submissions and point records intact. */
    fun reviewMonths(): List<YearMonth> {
        val hiddenMonths = preferences.getStringSet(KEY_HIDDEN_REVIEW_MONTHS, emptySet()).orEmpty()
        return submissionMonths()
            .filterNot { it.toString() in hiddenMonths }
            .sortedDescending()
    }

    fun hideReviewedMonthFromHistory(month: YearMonth): Boolean {
        if (!isMonthReviewed(month) || pendingSubmissionsInMonth(month).isNotEmpty()) return false
        if (submissionsInMonth(month).isEmpty()) return false
        val hiddenMonths = preferences.getStringSet(KEY_HIDDEN_REVIEW_MONTHS, emptySet()).orEmpty().toMutableSet()
        if (!hiddenMonths.add(month.toString())) return false
        preferences.edit().putStringSet(KEY_HIDDEN_REVIEW_MONTHS, hiddenMonths.toSet()).apply()
        return true
    }

    fun pendingSubmissionsInMonth(month: YearMonth): List<TaskSubmission> =
        submissionsInMonth(month).filter { it.status == ReviewStatus.PENDING }

    /** Old months stay locked until a parent explicitly closes their monthly review. */
    fun monthForParentReview(today: LocalDate = LocalDate.now()): YearMonth? {
        val currentMonth = YearMonth.from(today)
        val overdueMonth = submissionMonths().firstOrNull { it < currentMonth && !isMonthReviewed(it) }
        if (overdueMonth != null) return overdueMonth
        if (today.dayOfMonth != currentMonth.lengthOfMonth()) return null
        return currentMonth.takeIf { submissionsInMonth(it).isNotEmpty() && !isMonthReviewed(it) }
    }

    /** Task submissions pause on the review day and while any earlier month is still open. */
    fun taskSubmissionLockMonth(today: LocalDate = LocalDate.now()): YearMonth? {
        val currentMonth = YearMonth.from(today)
        val overdueMonth = submissionMonths().firstOrNull { it < currentMonth && !isMonthReviewed(it) }
        return overdueMonth ?: currentMonth.takeIf { today.dayOfMonth == currentMonth.lengthOfMonth() }
    }

    fun completeMonthlyReview(month: YearMonth): Boolean {
        if (pendingSubmissionsInMonth(month).isNotEmpty()) return false
        val reviewedMonths = preferences.getStringSet(KEY_REVIEWED_MONTHS, emptySet()).orEmpty().toMutableSet()
        reviewedMonths.add(month.toString())
        preferences.edit().putStringSet(KEY_REVIEWED_MONTHS, reviewedMonths.toSet()).apply()
        return true
    }

    fun canSubmit(task: FamilyTask, today: LocalDate = LocalDate.now()): Boolean =
        latestTodaySubmission(task.id) == null && taskSubmissionLockMonth(today) == null

    fun submit(task: FamilyTask, note: String, photoUri: String?): TaskSubmission? {
        if (!canSubmit(task) || (task.photoRequired && photoUri.isNullOrBlank())) return null
        val submission = TaskSubmission(
            id = UUID.randomUUID().toString(),
            taskId = task.id,
            taskTitle = task.title,
            rewardMinutes = task.rewardMinutes,
            submittedAt = System.currentTimeMillis(),
            status = ReviewStatus.PENDING,
            note = note.trim().take(MAX_NOTE_LENGTH),
            photoUri = photoUri,
            feedback = "",
            reviewedAt = 0,
        )
        saveSubmissions(submissions() + submission)
        return submission
    }

    fun approve(submissionId: String): TaskSubmission? {
        val approved = updateSubmission(submissionId) {
            if (it.status != ReviewStatus.PENDING) return@updateSubmission null
            it.copy(status = ReviewStatus.APPROVED, reviewedAt = System.currentTimeMillis())
        } ?: return null
        rememberApprovedDay(localDate(approved.submittedAt))
        return approved
    }

    fun approvePendingSubmissions(): List<TaskSubmission> = approvePendingSubmissionsForMonth(null)

    fun approvePendingSubmissions(month: YearMonth): List<TaskSubmission> = approvePendingSubmissionsForMonth(month)

    private fun approvePendingSubmissionsForMonth(month: YearMonth?): List<TaskSubmission> {
        val current = submissions()
        val pending = current.filter { submission ->
            submission.status == ReviewStatus.PENDING &&
                (month == null || YearMonth.from(localDate(submission.submittedAt)) == month)
        }
        if (pending.isEmpty()) return emptyList()
        val reviewedAt = System.currentTimeMillis()
        saveSubmissions(current.map { submission ->
            if (submission in pending) {
                submission.copy(status = ReviewStatus.APPROVED, reviewedAt = reviewedAt)
            } else {
                submission
            }
        })
        pending.map { localDate(it.submittedAt) }.distinct().forEach(::rememberApprovedDay)
        return pending.map { it.copy(status = ReviewStatus.APPROVED, reviewedAt = reviewedAt) }
    }

    fun markRewardGranted(submissionId: String): TaskSubmission? = updateSubmission(submissionId) { submission ->
        if (submission.rewardGranted) submission else submission.copy(rewardGranted = true)
    }

    fun requestChanges(submissionId: String, reason: String): TaskSubmission? {
        val cleanReason = reason.trim().take(MAX_NOTE_LENGTH)
        if (cleanReason.isBlank()) return null
        return updateSubmission(submissionId) {
            if (it.status != ReviewStatus.PENDING) return@updateSubmission null
            it.copy(status = ReviewStatus.NEEDS_CHANGES, feedback = cleanReason, reviewedAt = System.currentTimeMillis())
        }
    }

    fun approvedMinutesToday(): Int = submissions()
        .filter { it.status == ReviewStatus.APPROVED && it.reviewedAt > 0L && dayKey(it.reviewedAt) == todayKey() }
        .sumOf { it.rewardMinutes }

    /** One point per local calendar day with at least one approved task. */
    fun approvedDaysIn(month: YearMonth): Set<LocalDate> = approvedDays().filterTo(mutableSetOf()) { YearMonth.from(it) == month }

    fun approvedDays(): Set<LocalDate> {
        val savedDays = preferences.getStringSet(KEY_APPROVED_DAYS, emptySet()).orEmpty().toMutableSet()
        val approvedSubmissionDays = submissions()
            .asSequence()
            .filter { it.status == ReviewStatus.APPROVED }
            .map { localDate(it.submittedAt).toString() }
            .toSet()
        if (savedDays.addAll(approvedSubmissionDays)) {
            preferences.edit().putStringSet(KEY_APPROVED_DAYS, savedDays.toSet()).apply()
        }
        return savedDays.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet()
    }

    fun completedDaysIn(month: YearMonth): Set<LocalDate> = completedDays()
        .filterTo(mutableSetOf()) { YearMonth.from(it) == month }

    fun completedDays(): Set<LocalDate> = approvedDays() + submissions()
        .asSequence()
        .filter { it.status != ReviewStatus.NEEDS_CHANGES && (it.rewardGranted || it.status == ReviewStatus.APPROVED) }
        .map { localDate(it.submittedAt) }
        .toSet()

    /** A Duolingo-style active streak: if today is incomplete, count back from yesterday. */
    fun currentStreak(today: LocalDate = LocalDate.now()): Int {
        val days = completedDays()
        var day = if (today in days) today else today.minusDays(1)
        if (day !in days) return 0
        var streak = 0
        while (day in days) {
            streak++
            day = day.minusDays(1)
        }
        return streak
    }

    fun monthlyAllowanceCents(month: YearMonth): Long? = pointValueCents?.toLong()?.times(approvedDaysIn(month).size)

    fun projectedAllowanceCents(month: YearMonth): Long? = pointValueCents?.toLong()?.times(completedDaysIn(month).size)

    fun grantedMinutesToday(): Int = submissions()
        .filter { it.rewardGranted && dayKey(it.submittedAt) == todayKey() }
        .sumOf { it.rewardMinutes }

    private fun updateSubmission(id: String, transform: (TaskSubmission) -> TaskSubmission?): TaskSubmission? {
        val current = submissions()
        val index = current.indexOfFirst { it.id == id }
        if (index == -1) return null
        val updated = transform(current[index]) ?: return null
        saveSubmissions(current.toMutableList().apply { this[index] = updated })
        return updated
    }

    private fun rememberApprovedDay(day: LocalDate) {
        val savedDays = preferences.getStringSet(KEY_APPROVED_DAYS, emptySet()).orEmpty().toMutableSet()
        savedDays.add(day.toString())
        preferences.edit().putStringSet(KEY_APPROVED_DAYS, savedDays.toSet()).apply()
    }

    private fun submissionMonths(): List<YearMonth> = submissions()
        .map { YearMonth.from(localDate(it.submittedAt)) }
        .distinct()
        .sorted()

    fun isMonthReviewed(month: YearMonth): Boolean =
        month.toString() in preferences.getStringSet(KEY_REVIEWED_MONTHS, emptySet()).orEmpty()

    private fun submissions(): List<TaskSubmission> {
        val saved = preferences.getString(KEY_SUBMISSIONS, "[]") ?: "[]"
        return runCatching {
            val json = JSONArray(saved)
            (0 until json.length()).map { index ->
                val item = json.getJSONObject(index)
                val status = runCatching { ReviewStatus.valueOf(item.getString("status")) }.getOrDefault(ReviewStatus.PENDING)
                TaskSubmission(
                    id = item.getString("id"),
                    taskId = item.getString("taskId"),
                    taskTitle = item.getString("taskTitle"),
                    rewardMinutes = item.getInt("rewardMinutes").coerceAtLeast(0),
                    submittedAt = item.getLong("submittedAt"),
                    status = status,
                    note = item.optString("note"),
                    photoUri = item.optString("photoUri").takeIf(String::isNotBlank),
                    feedback = item.optString("feedback"),
                    reviewedAt = item.optLong("reviewedAt"),
                    rewardGranted = item.optBoolean("rewardGranted", status == ReviewStatus.APPROVED),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveTasks(items: List<FamilyTask>) {
        val json = JSONArray()
        items.forEach { item ->
            json.put(JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("description", item.description)
                .put("rewardMinutes", item.rewardMinutes)
                .put("photoRequired", item.photoRequired)
                .put("autoApproveDaily", item.autoApproveDaily))
        }
        preferences.edit().putString(KEY_TASKS, json.toString()).apply()
    }

    private fun saveGoals(items: List<ChildGoal>) {
        val json = JSONArray()
        items.forEach { goal ->
            json.put(JSONObject()
                .put("id", goal.id)
                .put("title", goal.title)
                .put("priceCents", goal.priceCents ?: JSONObject.NULL)
                .put("approved", goal.approved)
                .put("fulfillment", goal.fulfillment.name)
                .put("fulfilledAt", goal.fulfilledAt))
        }
        preferences.edit().putString(KEY_GOALS, json.toString()).apply()
    }

    private fun saveSubmissions(items: List<TaskSubmission>) {
        val json = JSONArray()
        items.takeLast(MAX_SAVED_SUBMISSIONS).forEach { item ->
            json.put(JSONObject()
                .put("id", item.id)
                .put("taskId", item.taskId)
                .put("taskTitle", item.taskTitle)
                .put("rewardMinutes", item.rewardMinutes)
                .put("submittedAt", item.submittedAt)
                .put("status", item.status.name)
                .put("note", item.note)
                .put("photoUri", item.photoUri)
                .put("feedback", item.feedback)
                .put("reviewedAt", item.reviewedAt)
                .put("rewardGranted", item.rewardGranted))
        }
        preferences.edit().putString(KEY_SUBMISSIONS, json.toString()).apply()
    }

    private fun todayKey(): String = dayKey(System.currentTimeMillis())

    private fun dayKey(timestamp: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(timestamp))

    private fun localDate(timestamp: Long): LocalDate = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()

    companion object {
        private const val PREFERENCES = "familyflow_tasks"
        private const val KEY_CHILD_NAME = "child_name"
        private const val KEY_DAILY_LIMIT = "daily_limit_minutes"
        private const val KEY_POINT_VALUE_CENTS = "point_value_cents"
        private const val KEY_UNLOCKED_DAY = "unlocked_day"
        private const val KEY_TASKS = "tasks_json"
        private const val KEY_SUBMISSIONS = "submissions_json"
        private const val KEY_APPROVED_DAYS = "approved_day_keys"
        private const val KEY_REVIEWED_MONTHS = "reviewed_months"
        private const val KEY_HIDDEN_REVIEW_MONTHS = "hidden_review_months"
        private const val KEY_GOALS = "child_goals_json"
        private const val KEY_ACTIVE_GOAL_ID = "active_goal_id"
        private const val KEY_BLOCKED_APPS = "blocked_app_packages"
        private const val KEY_APP_LIMITS = "app_daily_limits_json"
        private const val DEFAULT_CHILD_NAME = "Criança"
        private const val MAX_CHILD_NAME_LENGTH = 24
        private const val MAX_TASK_TITLE_LENGTH = 48
        private const val MAX_TASK_DESCRIPTION_LENGTH = 120
        private const val MAX_NOTE_LENGTH = 240
        private const val MAX_REWARD_MINUTES = 180
        private const val MAX_DAILY_LIMIT_MINUTES = 1440
        private const val MAX_SAVED_SUBMISSIONS = 200
        private const val MAX_GOAL_TITLE_LENGTH = 48
        private const val MAX_GOALS = 50
        private const val MAX_GOAL_PRICE_CENTS = 100_000_000
        private val DEFAULT_TASKS = listOf(
            FamilyTask("study", "Estudar", "Mostre o que você concluiu.", 30, true),
            FamilyTask("reading", "Ler por 20 minutos", "Escolha um livro e aproveite a leitura.", 20, false),
            FamilyTask("room", "Organizar o quarto", "Guarde os brinquedos e arrume a cama.", 15, false),
            FamilyTask("teeth", "Escovar os dentes", "Uma rotina saudável também conta.", 5, false),
        )
    }
}
