package io.github.childscreentime.ui.fragments

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Typeface
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.content.res.ColorStateList
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import io.github.childscreentime.R
import io.github.childscreentime.core.ParentPinStore
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.service.ScreenLockService
import io.github.childscreentime.service.AppRestrictionAccessibilityService
import io.github.childscreentime.databinding.FragmentSecondBinding
import io.github.childscreentime.model.ChildGoal
import io.github.childscreentime.model.FamilyTask
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.model.GoalFulfillment
import io.github.childscreentime.model.ReviewStatus
import io.github.childscreentime.model.TaskSubmission
import io.github.childscreentime.utils.AdminPasswordDialog
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

private object ParentAccessSession {
    private const val SESSION_DURATION_MS = 2 * 60 * 1000L
    private var authenticatedUntilMs = 0L

    val isAuthenticated: Boolean
        get() = System.currentTimeMillis() < authenticatedUntilMs

    fun grant() {
        authenticatedUntilMs = System.currentTimeMillis() + SESSION_DURATION_MS
    }

    fun clear() {
        authenticatedUntilMs = 0L
    }
}

/** Parent menu and protected controls. Detailed controls open in their own destinations. */
open class SecondFragment : Fragment() {
    companion object {
        const val ARG_SECTION = "section"
        const val SECTION_FAMILY = "family"
        const val SECTION_APPS = "apps"
        const val SECTION_REVIEW = "review"
        const val SECTION_LIMITS = "limits"
        const val SECTION_PROFILE = "profile"
        const val SECTION_PASSWORD = "password"
        private const val SECTION_HOME = "home"
        private val proofImageExecutor = Executors.newFixedThreadPool(2)
    }

    private var binding: FragmentSecondBinding? = null
    private lateinit var taskStore: FamilyTaskStore
    private var pinDialogShowing = false
    private val expandedReviewDays = mutableSetOf<LocalDate>()
    private val expandedReviewMonths = mutableSetOf<YearMonth>()
    private var lastAutoExpandedReviewMonth: YearMonth? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val viewBinding = FragmentSecondBinding.inflate(inflater, container, false)
        binding = viewBinding
        taskStore = FamilyTaskStore(requireContext())
        viewBinding.parentContent.visibility = View.GONE
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindParentActions()
    }

    override fun onResume() {
        super.onResume()
        if (!ParentAccessSession.isAuthenticated) requestParentAccess()
        else showParentContent()
    }

    override fun onStop() {
        super.onStop()
        binding?.parentContent?.visibility = View.GONE
        val destination = runCatching { findNavController().currentDestination?.id }.getOrNull()
        if (destination != R.id.SecondFragment && destination != R.id.ParentSectionFragment) {
            ParentAccessSession.clear()
        }
    }

    private fun requestParentAccess() {
        if (pinDialogShowing || !isAdded) return
        pinDialogShowing = true
        binding?.parentContent?.visibility = View.GONE
        AdminPasswordDialog.showPasswordDialog(
            requireContext(),
            onSuccess = {
                pinDialogShowing = false
                ParentAccessSession.grant()
                showParentContent()
            },
            onCancel = {
                pinDialogShowing = false
                if (isAdded && findNavController().currentDestination?.id in setOf(R.id.SecondFragment, R.id.ParentSectionFragment)) {
                    findNavController().popBackStack()
                }
            },
        )
    }

    private fun bindParentActions() {
        val viewBinding = binding ?: return
        viewBinding.saveDailyLimit.setOnClickListener { saveDailyLimit() }
        viewBinding.saveChildName.setOnClickListener { saveChildName() }
        viewBinding.unlockTodayButton.setOnClickListener { unlockToday() }
        viewBinding.savePointValue.setOnClickListener { savePointValue() }
        viewBinding.addTaskButton.setOnClickListener { addTask() }
        viewBinding.changePinButton.setOnClickListener { showChangePinDialog() }
        viewBinding.shortcutFamilyManagement.setOnClickListener { openSection(SECTION_FAMILY) }
        viewBinding.shortcutApps.setOnClickListener { openSection(SECTION_APPS) }
        viewBinding.shortcutReview.setOnClickListener { openSection(SECTION_REVIEW) }
        viewBinding.shortcutLimits.setOnClickListener { openSection(SECTION_LIMITS) }
        viewBinding.shortcutProfile.setOnClickListener { openSection(SECTION_PROFILE) }
        viewBinding.shortcutPassword.setOnClickListener { openSection(SECTION_PASSWORD) }
        viewBinding.parentBackButton.setOnClickListener { findNavController().popBackStack() }
    }

    private fun openSection(section: String) {
        val args = Bundle().apply { putString(ARG_SECTION, section) }
        findNavController().navigate(R.id.action_SecondFragment_to_ParentSectionFragment, args)
    }

    private fun showParentContent() {
        val viewBinding = binding ?: return
        configureParentScreen(viewBinding, arguments?.getString(ARG_SECTION) ?: SECTION_HOME)
        viewBinding.parentContent.visibility = View.VISIBLE
        viewBinding.root.post { viewBinding.root.scrollTo(0, 0) }
        renderDashboard()
    }

    private fun configureParentScreen(viewBinding: FragmentSecondBinding, section: String) {
        val home = section == SECTION_HOME
        val family = section == SECTION_FAMILY
        val apps = section == SECTION_APPS
        val review = section == SECTION_REVIEW
        val limits = section == SECTION_LIMITS
        val profile = section == SECTION_PROFILE
        val password = section == SECTION_PASSWORD
        fun setVisible(view: View, visible: Boolean) {
            view.visibility = if (visible) View.VISIBLE else View.GONE
        }

        setVisible(viewBinding.parentMenu, home)
        setVisible(viewBinding.parentBackButton, !home)
        setVisible(viewBinding.reviewHeading, review)
        setVisible(viewBinding.reviewInstructions, review)
        setVisible(viewBinding.reviewList, review)
        setVisible(viewBinding.reviewEmpty, review)
        setVisible(viewBinding.parentTimeSection, limits)
        setVisible(viewBinding.parentAppSection, apps)
        setVisible(viewBinding.parentGoalSection, family)
        setVisible(viewBinding.parentAllowanceSection, family)
        setVisible(viewBinding.parentTaskHeading, family)
        setVisible(viewBinding.parentTaskList, family)
        setVisible(viewBinding.parentTaskCreateSection, family)
        setVisible(viewBinding.parentProfileSection, profile)
        setVisible(viewBinding.changePinButton, password)

        viewBinding.parentHeading.text = when (section) {
            SECTION_FAMILY -> "Mesada, objetivos e tarefas"
            SECTION_APPS -> "Apps"
            SECTION_REVIEW -> "Revisão mensal"
            SECTION_LIMITS -> "Limites de tempo"
            SECTION_PROFILE -> "Perfil neste aparelho"
            SECTION_PASSWORD -> "Mudar senha"
            else -> "Área dos pais"
        }
        viewBinding.parentSubtitle.text = when (section) {
            SECTION_FAMILY -> "Gerencie os objetivos, a mesada e as tarefas"
            SECTION_APPS -> "Bloqueie apps e defina limites por aplicativo"
            SECTION_REVIEW -> "Confira e conclua a revisão mensal"
            SECTION_LIMITS -> "Configure o tempo total permitido por dia"
            SECTION_PROFILE -> "Informações da criança neste aparelho"
            SECTION_PASSWORD -> "Proteja o acesso dos responsáveis"
            else -> "Selecione uma área para administrar"
        }
    }

    private fun renderDashboard() {
        val viewBinding = binding ?: return
        if (!ParentAccessSession.isAuthenticated) return
        val app = ScreenTimeApplication.getFromContext(requireContext())
        TimeManager.updateBlockedState(requireContext())
        val credit = app.getTodayCredit()
        val usedMinutes = app.getDuration().coerceAtLeast(0)
        val allowedMinutes = credit?.minutes?.coerceAtLeast(0) ?: 0
        viewBinding.dailyLimitInput.setText(taskStore.dailyLimitMinutes.toString())
        viewBinding.childNameInput.setText(taskStore.childName)
        if (!viewBinding.pointValueInput.hasFocus()) {
            viewBinding.pointValueInput.setText(taskStore.pointValueCents?.let { BigDecimal.valueOf(it.toLong(), 2).toPlainString().replace('.', ',') }.orEmpty())
        }
        val unlockedToday = taskStore.isTodayUnlocked
        viewBinding.todayUnlockStatus.text = if (unlockedToday) {
            "O dia está liberado até o fim de hoje."
        } else {
            "O limite de tempo volta a valer amanhã."
        }
        viewBinding.unlockTodayButton.isEnabled = !unlockedToday
        viewBinding.unlockTodayButton.text = if (unlockedToday) "Dia de hoje liberado" else "Liberar o dia de hoje"
        viewBinding.parentTimeSummary.text = "$usedMinutes min usados · $allowedMinutes min liberados hoje"
        val month = YearMonth.now()
        val points = taskStore.approvedDaysIn(month).size
        val allowance = taskStore.monthlyAllowanceCents(month)
        viewBinding.monthlyAllowanceSummary.text = if (allowance == null) {
            "Este mês: $points ${if (points == 1) "ponto" else "pontos"} · defina o valor por ponto"
        } else {
            "Este mês: $points ${if (points == 1) "ponto" else "pontos"} · mesada estimada ${formatBrl(allowance)}"
        }
        when (arguments?.getString(ARG_SECTION) ?: SECTION_HOME) {
            SECTION_REVIEW -> renderReviews(viewBinding.reviewList)
            SECTION_APPS -> renderParentApps(viewBinding.parentAppList)
            SECTION_FAMILY -> {
                renderParentGoals(viewBinding.parentGoalList, viewBinding.parentGoalEmpty)
                renderParentTasks(viewBinding.parentTaskList)
            }
        }
    }

    private fun unlockToday() {
        val context = requireContext()
        if (taskStore.isTodayUnlocked) return
        taskStore.unlockToday()
        TimeManager.updateBlockedState(context)
        Toast.makeText(context, "O acesso está liberado até o fim do dia", Toast.LENGTH_LONG).show()
        renderDashboard()
    }

    private fun savePointValue() {
        val rawValue = binding?.pointValueInput?.text?.toString()?.trim().orEmpty()
        val value = runCatching {
            BigDecimal(rawValue.replace(',', '.')).setScale(2, RoundingMode.HALF_UP)
        }.getOrNull()
        if (value == null || value < BigDecimal.ZERO || value > BigDecimal("10000.00")) {
            Toast.makeText(requireContext(), "Informe um valor entre R$ 0,00 e R$ 10.000,00", Toast.LENGTH_SHORT).show()
            return
        }
        taskStore.setPointValueCents(value.movePointRight(2).intValueExact())
        Toast.makeText(requireContext(), "Valor por ponto salvo", Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun renderReviews(container: LinearLayout) {
        container.removeAllViews()
        val viewBinding = binding ?: return
        val today = LocalDate.now()
        val currentMonth = YearMonth.from(today)
        val reviewMonth = taskStore.monthForParentReview(today)
        val months = taskStore.reviewMonths()
        if (currentMonth in months && lastAutoExpandedReviewMonth != currentMonth) {
            expandedReviewMonths.add(currentMonth)
            lastAutoExpandedReviewMonth = currentMonth
        }
        viewBinding.reviewHeading.text = "Revisão mensal"
        viewBinding.reviewInstructions.text = when {
            reviewMonth != null ->
                "A revisão que libera o próximo mês é de ${formatMonth(reviewMonth)}. Os comprovantes estão agrupados por mês e por dia."
            months.isNotEmpty() ->
                "Os comprovantes estão agrupados por mês e por dia. O mês atual aparece aberto; os anteriores ficam recolhidos."
            today.dayOfMonth == currentMonth.lengthOfMonth() ->
                "Hoje é dia de revisão mensal. Nenhum comprovante foi enviado neste mês."
            else -> "Os meses com comprovantes enviados aparecerão aqui."
        }
        viewBinding.reviewList.visibility = if (months.isEmpty()) View.GONE else View.VISIBLE
        viewBinding.reviewEmpty.visibility = if (months.isEmpty()) View.VISIBLE else View.GONE
        viewBinding.reviewEmpty.text = "Ainda não há meses com comprovantes enviados."

        months.forEach { month ->
            container.addView(createReviewMonthGroup(month, taskStore.submissionsInMonth(month), reviewMonth))
        }
    }

    private fun createReviewMonthGroup(
        month: YearMonth,
        submissions: List<TaskSubmission>,
        monthForParentReview: YearMonth?,
    ): View {
        val context = requireContext()
        val pendingCount = submissions.count { it.status == ReviewStatus.PENDING }
        val dayCount = submissions.map { submissionDate(it.submittedAt) }.distinct().size
        val dayLabel = if (dayCount == 1) "1 dia" else "$dayCount dias"
        val submissionLabel = if (submissions.size == 1) "1 comprovante" else "${submissions.size} comprovantes"
        val pendingLabel = when {
            pendingCount == 1 -> " · 1 pendente"
            pendingCount > 1 -> " · $pendingCount pendentes"
            else -> ""
        }
        val summary = "$dayLabel · $submissionLabel$pendingLabel"
        val canHideMonth = taskStore.isMonthReviewed(month) && pendingCount == 0

        val details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        titleRow.addView(text(formatMonth(month), 16f, R.color.family_ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_delete_24)
            imageTintList = ColorStateList.valueOf(color(if (canHideMonth) R.color.family_rejected_ink else R.color.family_muted))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            alpha = if (canHideMonth) 1f else 0.45f
            contentDescription = "Excluir ${formatMonth(month)} da lista de revisão"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (canHideMonth) confirmHideReviewedMonth(month)
                else Toast.makeText(requireContext(), "Conclua a revisão do mês antes de excluí-lo da lista", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) })
        val indicator = ImageView(context).apply {
            setImageResource(R.drawable.ic_expand_more_24)
            imageTintList = ColorStateList.valueOf(color(R.color.family_green_dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        titleRow.addView(indicator, LinearLayout.LayoutParams(dp(24), dp(24)))
        details.addView(titleRow)
        details.addView(text(summary, 12f, R.color.family_muted))

        val header = card().apply {
            setCardBackgroundColor(color(R.color.family_mint))
            isClickable = true
            isFocusable = true
            addView(details.apply { setPadding(dp(14), dp(8), dp(14), dp(8)) })
        }
        val monthItems = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (month in expandedReviewMonths) View.VISIBLE else View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        if (pendingCount > 0) {
            monthItems.addView(MaterialButton(context).apply {
                text = "Aprovar tudo de ${formatMonth(month)}"
                isAllCaps = false
                cornerRadius = dp(9)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
                setTextColor(color(R.color.family_ink))
                setOnClickListener { confirmApproveAllSubmissions(month) }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(6) })
        }
        if (monthForParentReview == month) {
            monthItems.addView(MaterialButton(context).apply {
                text = if (pendingCount > 0) "Aprovar pendentes e concluir revisão" else "Concluir revisão e liberar novo mês"
                isAllCaps = false
                cornerRadius = dp(9)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
                setTextColor(android.graphics.Color.WHITE)
                setOnClickListener { finishMonthlyReview(month) }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(6) })
        }
        submissions.groupBy { submissionDate(it.submittedAt) }
            .entries
            .sortedByDescending { it.key }
            .forEach { (date, daySubmissions) -> monthItems.addView(createReviewDayGroup(date, daySubmissions)) }

        fun updateIndicator() {
            val expanded = monthItems.visibility == View.VISIBLE
            indicator.setImageResource(
                if (expanded) R.drawable.ic_expand_less_24 else R.drawable.ic_expand_more_24,
            )
            header.contentDescription = if (expanded) "Recolher ${formatMonth(month)}" else "Expandir ${formatMonth(month)}"
        }
        header.setOnClickListener {
            if (monthItems.visibility == View.VISIBLE) {
                monthItems.visibility = View.GONE
                expandedReviewMonths.remove(month)
            } else {
                monthItems.visibility = View.VISIBLE
                expandedReviewMonths.add(month)
            }
            updateIndicator()
        }
        updateIndicator()
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(monthItems)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
    }

    private fun createReviewDayGroup(date: LocalDate, submissions: List<TaskSubmission>): View {
        val pending = submissions.count { it.status == ReviewStatus.PENDING }
        val approved = submissions.count { it.status == ReviewStatus.APPROVED }
        val adjustments = submissions.count { it.status == ReviewStatus.NEEDS_CHANGES }
        val submissionLabel = if (submissions.size == 1) "comprovante" else "comprovantes"
        val summary = buildList {
            if (pending > 0) add("$pending aguardando")
            if (approved == 1) add("1 aprovado")
            else if (approved > 1) add("$approved aprovados")
            if (adjustments > 0) add("$adjustments com ajuste")
        }.joinToString(" · ")
        val context = requireContext()
        val details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        titleRow.addView(text(formatReviewDay(date), 16f, R.color.family_green_dark, true), LinearLayout.LayoutParams(0, -2, 1f))
        val indicator = ImageView(context).apply {
            setImageResource(R.drawable.ic_expand_more_24)
            imageTintList = ColorStateList.valueOf(color(R.color.family_green_dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        titleRow.addView(indicator, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginStart = dp(8)
        })
        details.addView(titleRow)
        details.addView(text("${submissions.size} $submissionLabel · $summary", 12f, R.color.family_muted).apply {
            setPadding(0, dp(3), 0, 0)
        })
        if (pending > 0) {
            details.addView(MaterialButton(context).apply {
                text = "Aprovar esse dia"
                isAllCaps = false
                cornerRadius = dp(9)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
                setTextColor(android.graphics.Color.WHITE)
                setOnClickListener { approveSubmissionsForDay(submissions) }
            }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
        }
        val header = card().apply {
            setCardBackgroundColor(color(R.color.family_mint))
            isClickable = true
            isFocusable = true
            addView(details.apply { setPadding(dp(14), dp(12), dp(14), dp(12)) })
        }
        val dayItems = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (date in expandedReviewDays) View.VISIBLE else View.GONE
        }
        submissions.forEach { submission -> dayItems.addView(createReviewCard(submission)) }
        fun updateIndicator() {
            val expanded = dayItems.visibility == View.VISIBLE
            indicator.setImageResource(
                if (expanded) R.drawable.ic_expand_less_24 else R.drawable.ic_expand_more_24,
            )
            header.contentDescription = if (expanded) {
                "Recolher comprovantes de ${formatReviewDay(date)}"
            } else {
                "Expandir comprovantes de ${formatReviewDay(date)}"
            }
        }
        header.setOnClickListener {
            if (dayItems.visibility == View.VISIBLE) {
                dayItems.visibility = View.GONE
                expandedReviewDays.remove(date)
            } else {
                dayItems.visibility = View.VISIBLE
                expandedReviewDays.add(date)
            }
            updateIndicator()
        }
        updateIndicator()
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(dayItems)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
    }

    private fun createReviewCard(submission: TaskSubmission): View {
        val context = requireContext()
        val card = card()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(12))
        }
        content.addView(text(submission.taskTitle, 17f, R.color.family_ink, true))
        val rewardStatus = if (submission.rewardGranted) "+${submission.rewardMinutes} min já liberados" else "liberação de tempo pendente"
        content.addView(text("Enviada ${formatDateTime(submission.submittedAt)} · $rewardStatus", 13f, R.color.family_muted).apply {
            setPadding(0, dp(4), 0, 0)
        })
        val reviewStatusText = when (submission.status) {
            ReviewStatus.PENDING -> "Aguardando revisão"
            ReviewStatus.APPROVED -> "Revisada e aprovada"
            ReviewStatus.NEEDS_CHANGES -> "Ajuste solicitado: ${submission.feedback}"
        }
        val reviewStatusColor = if (submission.status == ReviewStatus.NEEDS_CHANGES) {
            R.color.family_rejected_ink
        } else {
            R.color.family_green_dark
        }
        content.addView(text(reviewStatusText, 13f, reviewStatusColor).apply {
            setPadding(0, dp(5), 0, 0)
        })
        if (submission.note.isNotBlank()) {
            content.addView(text(submission.note, 14f, R.color.family_ink).apply { setPadding(0, dp(10), 0, 0) })
        }
        submission.photoUri?.let { uri ->
            val proofImage = ImageView(context).apply {
                contentDescription = "Foto enviada como comprovante"
                scaleType = ImageView.ScaleType.CENTER_CROP
                adjustViewBounds = true
                maxHeight = dp(220)
                setPadding(0, dp(10), 0, 0)
                setBackgroundColor(color(R.color.family_mint))
                loadProofImage(this, Uri.parse(uri), 720)
                setOnClickListener { showProofImage(uri, submission.taskTitle) }
            }
            content.addView(proofImage, LinearLayout.LayoutParams(-1, dp(190)).apply { topMargin = dp(8) })
            content.addView(text("Toque na imagem para ampliar", 12f, R.color.family_muted))
        } ?: content.addView(text("Sem imagem anexada", 13f, R.color.family_muted).apply {
            setPadding(0, dp(8), 0, 0)
        })
        if (submission.status == ReviewStatus.PENDING) {
            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            actions.addView(MaterialButton(context).apply {
                text = "Aprovar tarefa"
                isAllCaps = false
                cornerRadius = dp(10)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
                setTextColor(android.graphics.Color.WHITE)
                setOnClickListener { approveSubmission(submission) }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            actions.addView(MaterialButton(context).apply {
                text = "Pedir ajuste"
                isAllCaps = false
                cornerRadius = dp(10)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
                setTextColor(color(R.color.family_ink))
                setOnClickListener { requestChanges(submission) }
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) })
            content.addView(actions)
        }
        card.addView(content)
        return card.apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) } }
    }

    private fun showProofImage(uri: String, taskTitle: String) {
        val image = ImageView(requireContext()).apply {
            contentDescription = "Comprovante de $taskTitle"
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            setBackgroundColor(color(R.color.family_mint))
            loadProofImage(this, Uri.parse(uri), 1_800)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Comprovante · $taskTitle")
            .setView(ScrollView(requireContext()).apply {
                addView(image, ViewGroup.LayoutParams(-1, -2))
            })
            .setPositiveButton("Fechar", null)
            .show()
    }

    private fun loadProofImage(target: ImageView, uri: Uri, maxDimension: Int) {
        val resolver = requireContext().contentResolver
        val uriKey = uri.toString()
        target.tag = uriKey
        proofImageExecutor.execute {
            val bitmap = runCatching { decodeProofBitmap(resolver, uri, maxDimension) }.getOrNull()
            val posted = target.post {
                if (target.tag == uriKey && bitmap != null) {
                    target.setImageBitmap(bitmap)
                } else {
                    target.contentDescription = "Imagem de comprovante indisponível"
                    bitmap?.recycle()
                }
            }
            if (!posted) bitmap?.recycle()
        }
    }

    private fun decodeProofBitmap(resolver: ContentResolver, uri: Uri, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val safeMaxDimension = maxDimension.coerceAtLeast(1)
        while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > safeMaxDimension) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun approveSubmission(submission: TaskSubmission) {
        if (taskStore.approve(submission.id) == null) {
            Toast.makeText(requireContext(), "Este comprovante já foi revisado", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(requireContext(), "Comprovante aprovado", Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun approveSubmissionsForDay(submissions: List<TaskSubmission>) {
        val approvedCount = submissions
            .filter { it.status == ReviewStatus.PENDING }
            .count { taskStore.approve(it.id) != null }
        if (approvedCount == 0) {
            Toast.makeText(requireContext(), "Não há tarefas pendentes neste dia", Toast.LENGTH_SHORT).show()
            return
        }
        val approvedLabel = if (approvedCount == 1) "1 tarefa do dia aprovada" else "$approvedCount tarefas do dia aprovadas"
        Toast.makeText(requireContext(), approvedLabel, Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun confirmApproveAllSubmissions(month: YearMonth) {
        val pendingCount = taskStore.pendingSubmissionsInMonth(month).size
        if (pendingCount == 0) return
        val pendingLabel = if (pendingCount == 1) "1 comprovante" else "$pendingCount comprovantes"
        val approvalVerb = if (pendingCount == 1) "Será aprovado" else "Serão aprovados"
        AlertDialog.Builder(requireContext())
            .setTitle("Aprovar todos os envios?")
            .setMessage("$approvalVerb $pendingLabel de ${formatMonth(month)}. Isso não fecha a revisão mensal.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Aprovar tudo") { _, _ ->
                val approved = taskStore.approvePendingSubmissions(month).size
                val approvedLabel = if (approved == 1) "1 comprovante aprovado" else "$approved comprovantes aprovados"
                Toast.makeText(requireContext(), approvedLabel, Toast.LENGTH_SHORT).show()
                renderDashboard()
            }
            .show()
    }

    private fun submissionDate(timestamp: Long): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun formatReviewDay(date: LocalDate): String = date
        .format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", Locale("pt", "BR")))
        .replaceFirstChar { it.titlecase(Locale("pt", "BR")) }

    private fun renderParentTasks(container: LinearLayout) {
        container.removeAllViews()
        taskStore.tasks().forEach { task ->
            val row = card()
            val content = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                addView(text(task.title, 16f, R.color.family_ink, true))
                if (task.description.isNotBlank()) {
                    addView(text(task.description, 13f, R.color.family_muted).apply {
                        setPadding(0, dp(4), 0, 0)
                    })
                }
                addView(text("+${task.rewardMinutes} min ao enviar · ${if (task.photoRequired) "Foto obrigatória" else "Foto opcional"} · revisão mensal", 13f, R.color.family_muted).apply {
                    setPadding(0, dp(4), 0, 0)
                })
                val actions = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                actions.addView(MaterialButton(requireContext()).apply {
                    text = "Editar"
                    isAllCaps = false
                    cornerRadius = dp(10)
                    backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
                    setTextColor(color(R.color.family_ink))
                    setOnClickListener { editTask(task) }
                }, LinearLayout.LayoutParams(0, dp(44), 1f))
                actions.addView(MaterialButton(requireContext()).apply {
                    text = "Remover"
                    isAllCaps = false
                    cornerRadius = dp(10)
                    backgroundTintList = ColorStateList.valueOf(color(R.color.family_surface))
                    strokeColor = ColorStateList.valueOf(color(R.color.family_border))
                    strokeWidth = dp(1)
                    setTextColor(color(R.color.family_ink))
                    setOnClickListener { confirmDeleteTask(task) }
                }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
                addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            row.addView(content)
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun renderParentApps(container: LinearLayout) {
        container.removeAllViews()
        val context = requireContext()
        val packageManager = context.packageManager
        val immediateBlockingEnabled = AppRestrictionAccessibilityService.isEnabled(context)
        container.addView(MaterialCardView(context).apply {
            radius = dp(12).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(color(R.color.family_surface))
            strokeColor = color(R.color.family_border)
            strokeWidth = dp(1)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                addView(text(
                    if (immediateBlockingEnabled) "Bloqueio instantâneo ativo" else "Ative o bloqueio instantâneo",
                    15f,
                    R.color.family_ink,
                    true,
                ))
                addView(text(
                    if (immediateBlockingEnabled) {
                        "O FamilyFlow interrompe a abertura dos apps bloqueados e pede o PIN."
                    } else {
                        "Sem este acesso, pode haver alguns segundos antes do PIN aparecer. Ative para bloquear Configurações e outros apps assim que forem abertos. O serviço identifica o app, sem ler o conteúdo da tela."
                    },
                    12f,
                    R.color.family_muted,
                ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                if (!immediateBlockingEnabled) {
                    addView(MaterialButton(context).apply {
                        text = "Ativar bloqueio instantâneo"
                        isAllCaps = false
                        cornerRadius = dp(9)
                        backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
                        setTextColor(android.graphics.Color.WHITE)
                        setOnClickListener {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { app ->
                app.packageName != context.packageName &&
                    runCatching { packageManager.getLaunchIntentForPackage(app.packageName) != null }.getOrDefault(false)
            }
            .sortedBy { app ->
                runCatching { packageManager.getApplicationLabel(app).toString() }
                    .getOrDefault(app.packageName)
                    .lowercase(Locale.getDefault())
            }
        if (apps.isEmpty()) {
            container.addView(text("Nenhum outro app com ícone de abertura foi encontrado.", 14f, R.color.family_muted))
            return
        }
        apps.forEach { app -> container.addView(createParentAppCard(app)) }
    }

    private fun createParentAppCard(app: ApplicationInfo): View {
        val context = requireContext()
        val packageManager = context.packageManager
        val packageName = app.packageName
        val label = runCatching { packageManager.getApplicationLabel(app).toString() }.getOrDefault(packageName)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val heading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        heading.addView(ImageView(context).apply {
            contentDescription = null
            setImageDrawable(runCatching { packageManager.getApplicationIcon(app) }.getOrNull())
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            addView(text(label, 15f, R.color.family_ink, true))
            addView(text(packageName, 10f, R.color.family_muted))
        }
        heading.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(heading)

        val blockedSwitch = CheckBox(context).apply {
            text = "Bloquear este app"
            textSize = 13f
            setTextColor(color(R.color.family_ink))
            isChecked = taskStore.isAppBlocked(packageName)
            setOnCheckedChangeListener { _, checked ->
                taskStore.setAppBlocked(packageName, checked)
                ScreenLockService.updateOverlayState(context)
            }
        }
        content.addView(blockedSwitch)

        val limitInput = EditText(context).apply {
            hint = "Minutos por dia (vazio = sem limite)"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(4))
            minHeight = dp(46)
            setPadding(dp(10), 0, dp(10), 0)
            setTextColor(color(R.color.family_ink))
            setHintTextColor(color(R.color.family_muted))
            taskStore.appDailyLimitMinutes(packageName)?.let { setText(it.toString()) }
        }
        content.addView(limitInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        content.addView(MaterialButton(context).apply {
            text = "Salvar limite deste app"
            isAllCaps = false
            cornerRadius = dp(9)
            backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
            setTextColor(android.graphics.Color.WHITE)
            setOnClickListener {
                val raw = limitInput.text?.toString()?.trim().orEmpty()
                val minutes = if (raw.isBlank()) null else raw.toIntOrNull()
                if (raw.isNotBlank() && (minutes == null || minutes !in 1..1_440)) {
                    Toast.makeText(context, "Use de 1 a 1.440 minutos ou deixe vazio", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                taskStore.setAppDailyLimitMinutes(packageName, minutes)
                ScreenLockService.updateOverlayState(context)
                Toast.makeText(context, if (minutes == null) "Limite removido para $label" else "Limite de $minutes min salvo para $label", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })

        return card().apply {
            addView(content)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
    }

    private fun renderParentGoals(container: LinearLayout, emptyView: TextView) {
        container.removeAllViews()
        val goals = taskStore.goals()
        emptyView.visibility = if (goals.isEmpty()) View.VISIBLE else View.GONE
        goals.forEach { goal -> container.addView(createParentGoalCard(goal)) }
    }

    private fun createParentGoalCard(goal: ChildGoal): View {
        val content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val active = taskStore.activeGoal()?.id == goal.id
        val fulfilled = goal.fulfillment != GoalFulfillment.NONE
        content.addView(text(goal.title, 16f, R.color.family_ink, true))
        content.addView(text(
            when {
                goal.fulfillment == GoalFulfillment.ITEM_DELIVERED -> "Entregue como item${goal.fulfilledAt.takeIf { it > 0L }?.let { " · ${formatDateTime(it)}"}.orEmpty()}"
                goal.fulfillment == GoalFulfillment.PAID_IN_CASH -> "Pago em dinheiro${goal.fulfilledAt.takeIf { it > 0L }?.let { " · ${formatDateTime(it)}"}.orEmpty()}"
                !goal.approved -> "Sugestão aguardando preço e aprovação"
                active -> "Aprovado · objetivo atual · ${formatBrl(goal.priceCents!!.toLong())}"
                else -> "Aprovado · ${formatBrl(goal.priceCents!!.toLong())}"
            },
            13f,
            if (active || fulfilled) R.color.family_green_dark else R.color.family_muted,
        ).apply { setPadding(0, dp(4), 0, 0) })
        val priceInput = EditText(requireContext()).apply {
            hint = "Preço do objetivo em reais"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            minHeight = dp(50)
            setPadding(dp(12), 0, dp(12), 0)
            setTextColor(color(R.color.family_ink))
            setHintTextColor(color(R.color.family_muted))
            goal.priceCents?.let { setText(BigDecimal.valueOf(it.toLong(), 2).toPlainString().replace('.', ',')) }
        }
        if (!fulfilled) content.addView(priceInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val actions = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        if (!fulfilled) {
            actions.addView(MaterialButton(requireContext()).apply {
                text = if (goal.approved) "Salvar preço" else "Definir preço e aprovar"
                isAllCaps = false
                cornerRadius = dp(10)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
                setTextColor(android.graphics.Color.WHITE)
                setOnClickListener { saveGoalPrice(goal, priceInput.text?.toString().orEmpty()) }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        actions.addView(MaterialButton(requireContext()).apply {
            text = "Remover"
            isAllCaps = false
            cornerRadius = dp(10)
            backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
            setTextColor(color(R.color.family_ink))
            setOnClickListener { confirmDeleteGoal(goal) }
        }, LinearLayout.LayoutParams(0, dp(48), if (fulfilled) 1f else 0.65f).apply {
            if (!fulfilled) marginStart = dp(8)
        })
        content.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        if (goal.approved && !fulfilled) {
            content.addView(text("Marque quando entregar o objetivo:", 13f, R.color.family_muted).apply {
                setPadding(0, dp(10), 0, dp(2))
            })
            content.addView(MaterialButton(requireContext()).apply {
                text = "Marcar como entregue"
                isAllCaps = false
                cornerRadius = dp(10)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
                setTextColor(color(R.color.family_ink))
                setOnClickListener { confirmGoalFulfillment(goal, GoalFulfillment.ITEM_DELIVERED) }
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(6) })
            content.addView(MaterialButton(requireContext()).apply {
                text = "Registrar pagamento em dinheiro"
                isAllCaps = false
                cornerRadius = dp(10)
                backgroundTintList = ColorStateList.valueOf(color(R.color.family_surface))
                strokeColor = ColorStateList.valueOf(color(R.color.family_border))
                strokeWidth = dp(1)
                setTextColor(color(R.color.family_ink))
                setOnClickListener { confirmGoalFulfillment(goal, GoalFulfillment.PAID_IN_CASH) }
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
        }

        return card().apply {
            addView(content)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
    }

    private fun saveGoalPrice(goal: ChildGoal, rawValue: String) {
        val price = runCatching {
            BigDecimal(rawValue.trim().replace(',', '.')).setScale(2, RoundingMode.HALF_UP)
        }.getOrNull()
        if (price == null || price <= BigDecimal.ZERO || price > BigDecimal("1000000.00")) {
            Toast.makeText(requireContext(), "Informe um preço entre R$ 0,01 e R$ 1.000.000,00", Toast.LENGTH_SHORT).show()
            return
        }
        if (taskStore.saveGoalPrice(goal.id, price.movePointRight(2).intValueExact()) == null) {
            Toast.makeText(requireContext(), "Não foi possível salvar o preço", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(requireContext(), if (goal.approved) "Preço atualizado" else "Objetivo aprovado", Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun confirmGoalFulfillment(goal: ChildGoal, fulfillment: GoalFulfillment) {
        val description = if (fulfillment == GoalFulfillment.ITEM_DELIVERED) {
            "entregue como item"
        } else {
            "pago em dinheiro"
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Concluir objetivo?")
            .setMessage("Confirma que “${goal.title}” foi $description?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Confirmar") { _, _ ->
                if (taskStore.fulfillGoal(goal.id, fulfillment) == null) {
                    Toast.makeText(requireContext(), "Não foi possível atualizar o objetivo", Toast.LENGTH_SHORT).show()
                } else {
                    val status = if (fulfillment == GoalFulfillment.ITEM_DELIVERED) "Objetivo marcado como entregue" else "Pagamento em dinheiro registrado"
                    Toast.makeText(requireContext(), status, Toast.LENGTH_SHORT).show()
                    renderDashboard()
                }
            }
            .show()
    }

    private fun confirmDeleteGoal(goal: ChildGoal) {
        AlertDialog.Builder(requireContext())
            .setTitle("Remover objetivo?")
            .setMessage("${goal.title} será removido da lista da criança.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Remover") { _, _ ->
                taskStore.deleteGoal(goal.id)
                renderDashboard()
            }
            .show()
    }

    private fun saveDailyLimit() {
        val minutes = binding?.dailyLimitInput?.text?.toString()?.toIntOrNull()
        if (minutes == null || minutes !in 0..1_440) {
            Toast.makeText(requireContext(), "Informe um limite entre 0 e 1.440 minutos", Toast.LENGTH_SHORT).show()
            return
        }
        taskStore.setDailyLimitMinutes(minutes)
        val app = ScreenTimeApplication.getFromContext(requireContext())
        app.getTodayCredit()?.let { credit ->
            credit.minutes = minutes.toLong() + taskStore.grantedMinutesToday()
            app.getTodayCreditPreferences().save(credit)
        }
        TimeManager.updateBlockedState(requireContext())
        Toast.makeText(requireContext(), "Limite de hoje e dos próximos dias atualizado", Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun saveChildName() {
        val name = binding?.childNameInput?.text?.toString().orEmpty()
        if (name.isBlank()) {
            Toast.makeText(requireContext(), "Digite o nome da criança", Toast.LENGTH_SHORT).show()
            return
        }
        taskStore.setChildName(name)
        Toast.makeText(requireContext(), "Nome atualizado", Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun addTask() {
        val viewBinding = binding ?: return
        val reward = viewBinding.newTaskReward.text?.toString()?.toIntOrNull()
        if (reward == null || reward !in 1..180) {
            Toast.makeText(requireContext(), "Informe uma recompensa entre 1 e 180 minutos", Toast.LENGTH_SHORT).show()
            return
        }
        val task = taskStore.addTask(
            viewBinding.newTaskTitle.text?.toString().orEmpty(),
            viewBinding.newTaskDescription.text?.toString().orEmpty(),
            reward,
            viewBinding.newTaskPhotoRequired.isChecked,
        )
        if (task == null) {
            Toast.makeText(requireContext(), "Digite um nome para a tarefa", Toast.LENGTH_SHORT).show()
            return
        }
        viewBinding.newTaskTitle.setText("")
        viewBinding.newTaskDescription.setText("")
        viewBinding.newTaskReward.setText("")
        viewBinding.newTaskPhotoRequired.isChecked = false
        Toast.makeText(requireContext(), "Tarefa adicionada", Toast.LENGTH_SHORT).show()
        renderDashboard()
    }

    private fun editTask(task: FamilyTask) {
        val context = requireContext()
        val titleInput = EditText(context).apply {
            hint = "Nome da tarefa"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(48))
            minHeight = dp(50)
            setText(task.title)
        }
        val descriptionInput = EditText(context).apply {
            hint = "Orientações para a criança (opcional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
            minLines = 2
            maxLines = 4
            setText(task.description)
        }
        val rewardInput = EditText(context).apply {
            hint = "Minutos liberados (1 a 180)"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(android.text.InputFilter.LengthFilter(3))
            minHeight = dp(50)
            setText(task.rewardMinutes.toString())
        }
        val photoRequiredInput = CheckBox(context).apply {
            text = "Exigir foto como comprovante"
            setTextColor(android.graphics.Color.WHITE)
            isChecked = task.photoRequired
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(2), dp(22), 0)
            addView(titleInput)
            addView(descriptionInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(rewardInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(photoRequiredInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        AlertDialog.Builder(context)
            .setTitle("Editar tarefa")
            .setView(scrollableDialogContent(content))
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar alterações", null)
            .create()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val reward = rewardInput.text?.toString()?.toIntOrNull()
                        if (titleInput.text?.toString().isNullOrBlank()) {
                            Toast.makeText(context, "Digite um nome para a tarefa", Toast.LENGTH_SHORT).show()
                        } else if (reward == null || reward !in 1..180) {
                            Toast.makeText(context, "Informe uma recompensa entre 1 e 180 minutos", Toast.LENGTH_SHORT).show()
                        } else if (taskStore.updateTask(
                                task.id,
                                titleInput.text?.toString().orEmpty(),
                                descriptionInput.text?.toString().orEmpty(),
                                reward,
                                photoRequiredInput.isChecked,
                            ) == null
                        ) {
                            Toast.makeText(context, "Não foi possível atualizar a tarefa", Toast.LENGTH_SHORT).show()
                        } else {
                            dialog.dismiss()
                            Toast.makeText(context, "Tarefa atualizada", Toast.LENGTH_SHORT).show()
                            renderDashboard()
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun confirmDeleteTask(task: FamilyTask) {
        AlertDialog.Builder(requireContext())
            .setTitle("Remover tarefa?")
            .setMessage("A tarefa “${task.title}” deixará de aparecer para a criança. Os comprovantes já enviados serão mantidos para a revisão mensal.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Remover") { _, _ ->
                if (taskStore.deleteTask(task.id)) {
                    Toast.makeText(requireContext(), "Tarefa removida", Toast.LENGTH_SHORT).show()
                    renderDashboard()
                }
            }
            .show()
    }

    private fun confirmHideReviewedMonth(month: YearMonth) {
        if (!taskStore.isMonthReviewed(month) || taskStore.pendingSubmissionsInMonth(month).isNotEmpty()) return
        val monthLabel = formatMonth(month)
        AlertDialog.Builder(requireContext())
            .setTitle("Excluir $monthLabel da lista?")
            .setMessage("Os comprovantes, pontos e demais dados deste mês serão mantidos.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Excluir mês") { _, _ ->
                if (taskStore.hideReviewedMonthFromHistory(month)) {
                    expandedReviewMonths.remove(month)
                    expandedReviewDays.removeAll { YearMonth.from(it) == month }
                    Toast.makeText(requireContext(), "$monthLabel removido da lista; os pontos foram mantidos", Toast.LENGTH_LONG).show()
                    renderDashboard()
                }
            }
            .show()
    }

    private fun finishMonthlyReview(month: YearMonth) {
        val pendingCount = taskStore.pendingSubmissionsInMonth(month).size
        val monthLabel = formatMonth(month)
        val message = if (pendingCount > 0) {
            val pendingLabel = if (pendingCount == 1) "o único comprovante pendente" else "os $pendingCount comprovantes pendentes"
            "Isso aprovará $pendingLabel de $monthLabel e concluirá a revisão. Os ajustes que você já pediu serão mantidos. O tempo já liberado não muda."
        } else {
            "Confirme que você revisou os comprovantes de $monthLabel. A criança poderá começar o novo mês depois desta etapa."
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Concluir revisão de $monthLabel?")
            .setMessage(message)
            .setNegativeButton("Voltar", null)
            .setPositiveButton(if (pendingCount > 0) "Aprovar e concluir" else "Concluir revisão") { _, _ ->
                taskStore.approvePendingSubmissions(month)
                if (!taskStore.completeMonthlyReview(month)) {
                    Toast.makeText(requireContext(), "Ainda há comprovantes pendentes nesta revisão", Toast.LENGTH_SHORT).show()
                } else {
                    val points = taskStore.approvedDaysIn(month).size
                    val pointLabel = if (points == 1) "1 ponto confirmado" else "$points pontos confirmados"
                    Toast.makeText(requireContext(), "Revisão de $monthLabel concluída · $pointLabel", Toast.LENGTH_LONG).show()
                }
                renderDashboard()
            }
            .show()
    }

    private fun requestChanges(submission: TaskSubmission) {
        val input = EditText(requireContext()).apply {
            hint = "Explique o que falta para concluir a tarefa"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Pedir um ajuste")
            .setView(scrollableDialogContent(input))
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Enviar orientação") { _, _ ->
                if (taskStore.requestChanges(submission.id, input.text.toString()) == null) {
                    Toast.makeText(requireContext(), "Escreva o que precisa ser ajustado", Toast.LENGTH_SHORT).show()
                } else {
                    renderDashboard()
                }
            }
            .show()
    }

    private fun showChangePinDialog() {
        val newPin = pinInput("Novo PIN (4 a 8 números)")
        val confirmPin = pinInput("Digite o PIN novamente")
        val content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(2), dp(22), 0)
            addView(newPin)
            addView(confirmPin, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Alterar PIN dos pais")
            .setView(scrollableDialogContent(content))
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar PIN", null)
            .create()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val pin = newPin.text.toString()
                        if (pin != confirmPin.text.toString()) {
                            Toast.makeText(requireContext(), "Os PINs não coincidem", Toast.LENGTH_SHORT).show()
                        } else if (!ParentPinStore(requireContext()).change(pin)) {
                            Toast.makeText(requireContext(), "Use de 4 a 8 números", Toast.LENGTH_SHORT).show()
                        } else {
                            dialog.dismiss()
                            Toast.makeText(requireContext(), "PIN atualizado", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                dialog.show()
            }
    }

    private fun pinInput(hintText: String) = EditText(requireContext()).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(android.text.InputFilter.LengthFilter(ParentPinStore.MAX_PIN_LENGTH))
        minHeight = dp(50)
    }

    private fun card() = MaterialCardView(requireContext()).apply {
        radius = dp(15).toFloat()
        cardElevation = dp(1).toFloat()
        strokeWidth = dp(1)
        strokeColor = color(R.color.family_border)
        setCardBackgroundColor(color(R.color.family_surface))
    }

    private fun text(value: String, size: Float, colorResource: Int, bold: Boolean = false) = TextView(requireContext()).apply {
        text = value
        textSize = size
        setTextColor(color(colorResource))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun formatDateTime(timestamp: Long): String = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(timestamp))
    private fun formatDate(timestamp: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(timestamp))
    private fun formatMonth(month: YearMonth): String =
        DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale("pt", "BR")).format(month.atDay(1))
            .replaceFirstChar { it.titlecase(Locale("pt", "BR")) }
    private fun formatBrl(cents: Long): String = NumberFormat.getCurrencyInstance(Locale("pt", "BR")).format(BigDecimal.valueOf(cents, 2))
    private fun color(resource: Int): Int = requireContext().getColor(resource)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun scrollableDialogContent(content: View): ScrollView = ScrollView(requireContext()).apply {
        isFillViewport = true
        clipToPadding = false
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onDestroyView() {
        super.onDestroyView()
        binding = null
    }
}
