package io.github.childscreentime.ui.fragments

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import android.content.res.ColorStateList
import androidx.core.content.FileProvider
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.navigation.fragment.findNavController
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import io.github.childscreentime.R
import io.github.childscreentime.core.ScreenTimeApplication
import io.github.childscreentime.core.TimeManager
import io.github.childscreentime.databinding.FragmentStatusBinding
import io.github.childscreentime.model.FamilyTask
import io.github.childscreentime.model.FamilyTaskStore
import io.github.childscreentime.model.ChildGoal
import io.github.childscreentime.model.GoalFulfillment
import io.github.childscreentime.model.ReviewStatus
import io.github.childscreentime.model.TaskSubmission
import io.github.childscreentime.service.ScreenLockService
import java.math.BigDecimal
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Child-facing home: available time, today's tasks, and review status. */
class StatusFragment : Fragment() {
    private var binding: FragmentStatusBinding? = null
    private lateinit var taskStore: FamilyTaskStore
    private var proofTask: FamilyTask? = null
    private var proofNote = ""
    private var proofPhotoFile: File? = null
    private var proofPhotoUri: Uri? = null
    private var proofCameraApp: ScreenTimeApplication? = null

    private val proofCamera = registerForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
        val task = proofTask
        val note = proofNote
        val photoFile = proofPhotoFile
        val photoUri = proofPhotoUri
        val cameraApp = proofCameraApp
        proofTask = null
        proofNote = ""
        proofPhotoFile = null
        proofPhotoUri = null
        proofCameraApp = null
        cameraApp?.clearProofCameraAccess()
        context?.let { ScreenLockService.updateOverlayState(it) }

        if (!captured || task == null || photoUri == null || photoFile?.length()?.let { it > 0L } != true) {
            photoFile?.delete()
            if (!captured && task != null) {
                context?.let { currentContext ->
                    Toast.makeText(currentContext, "Foto cancelada; a tarefa não foi enviada.", Toast.LENGTH_SHORT).show()
                }
            }
            return@registerForActivityResult
        }
        submitTask(task, note, photoUri.toString())
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val viewBinding = FragmentStatusBinding.inflate(inflater, container, false)
        binding = viewBinding
        taskStore = FamilyTaskStore(requireContext())
        return viewBinding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().let { activity ->
            (activity as MenuHost).addMenuProvider(object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.menu_main, menu)
                    menu.findItem(R.id.action_settings)?.title = "Área dos pais"
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    if (menuItem.itemId != R.id.action_settings) return false
                    openParentArea()
                    return true
                }
            }, viewLifecycleOwner, Lifecycle.State.RESUMED)
        }
        binding?.parentControlButton?.setOnClickListener { openParentArea() }
        binding?.addGoalButton?.setOnClickListener { addChildGoal() }
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun openParentArea() {
        findNavController().navigate(R.id.action_StatusFragment_to_SecondFragment)
    }

    private fun refreshStatus() {
        val currentContext = context ?: return
        val viewBinding = binding ?: return
        val app = ScreenTimeApplication.getFromContext(currentContext)
        TimeManager.updateBlockedState(currentContext)
        val credit = app.getTodayCredit()
        val totalMinutes = credit?.minutes?.coerceAtLeast(0) ?: 0
        val usedMinutes = app.getDuration().coerceAtLeast(0)
        val remainingMinutes = (totalMinutes - usedMinutes).coerceAtLeast(0)
        val unlockedToday = taskStore.isTodayUnlocked
        val releasedTaskMinutes = taskStore.grantedMinutesToday()
        val pendingCount = taskStore.pendingSubmissions().size
        val currentMonth = YearMonth.now()
        val taskLockMonth = taskStore.taskSubmissionLockMonth()

        viewBinding.childGreeting.text = "Oi, ${taskStore.childName}!"
        viewBinding.timeRemaining.text = if (unlockedToday) "Dia liberado 🎉" else "$remainingMinutes min disponíveis"
        viewBinding.timeUsage.text = if (unlockedToday) {
            "O acesso fica liberado até o fim de hoje."
        } else {
            "$usedMinutes min usados de $totalMinutes min"
        }
        viewBinding.usageProgress.visibility = if (unlockedToday) View.GONE else View.VISIBLE
        viewBinding.earnedTime.text = "Tempo liberado por tarefas hoje: +$releasedTaskMinutes min"
        viewBinding.usageProgress.progress = if (totalMinutes == 0L) {
            if (usedMinutes > 0) 100 else 0
        } else {
            ((usedMinutes * 100) / totalMinutes).toInt().coerceIn(0, 100)
        }
        viewBinding.reviewStatus.visibility = if (pendingCount > 0 || taskLockMonth != null) View.VISIBLE else View.GONE
        viewBinding.reviewStatus.text = when {
            taskLockMonth != null && taskLockMonth < currentMonth ->
                "As tarefas deste mês estão pausadas até seus responsáveis concluírem a revisão de ${formatMonth(taskLockMonth)}. O tempo já liberado continua valendo."
            taskLockMonth == currentMonth && taskStore.monthForParentReview() != null ->
                "Hoje é dia de revisão de ${formatMonth(currentMonth)}. As tarefas voltam depois que seus responsáveis concluírem a revisão."
            taskLockMonth == currentMonth ->
                "Hoje é dia de revisão mensal. As tarefas voltam no próximo mês."
            pendingCount == 1 -> "1 comprovante guardado para a revisão mensal."
            pendingCount > 1 -> "$pendingCount comprovantes guardados para a revisão mensal."
            else -> ""
        }
        viewBinding.taskFooter.text = if (taskLockMonth == null) {
            "Cada tarefa enviada libera seu tempo na hora, uma vez por dia. Os comprovantes ficam para revisão mensal; cada dia aprovado vale 1 ponto."
        } else {
            "O tempo já liberado continua disponível. Os envios de tarefas serão retomados depois da revisão mensal."
        }
        renderCalendar()
        renderGoals()
        renderTasks(viewBinding.taskList, taskLockMonth)
    }

    private fun renderCalendar() {
        val viewBinding = binding ?: return
        val month = YearMonth.now()
        val locale = Locale("pt", "BR")
        val days = taskStore.completedDaysIn(month)
        val streak = taskStore.currentStreak(LocalDate.now())
        val monthName = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", locale).format(month.atDay(1))
            .replaceFirstChar { it.titlecase(locale) }
        viewBinding.calendarMonth.text = monthName
        viewBinding.calendarStreak.text = if (streak == 1) "🔥 1 dia seguido" else "🔥 $streak dias seguidos"

        val allowanceCents = taskStore.projectedAllowanceCents(month)
        val approvedPoints = taskStore.approvedDaysIn(month).size
        val accumulatedPointsLabel = if (days.size == 1) "1 ponto acumulado" else "${days.size} pontos acumulados"
        val approvedPointsLabel = if (approvedPoints == 1) "1 ponto confirmado" else "$approvedPoints pontos confirmados"
        viewBinding.monthlyPointsSummary.text = if (allowanceCents == null) {
            "$accumulatedPointsLabel · $approvedPointsLabel · mesada ainda não configurada"
        } else {
            "$accumulatedPointsLabel · $approvedPointsLabel · estimativa ${formatBrl(allowanceCents)} após revisão"
        }
        val pointValue = taskStore.pointValueCents
        viewBinding.pointValueSummary.text = if (pointValue == null) {
            "Cada dia enviado acumula 1 ponto, confirmado pelos pais no fechamento mensal. Peça para definir o valor."
        } else {
            "Cada dia enviado acumula 1 ponto · ${formatBrl(pointValue.toLong())} por ponto após revisão mensal."
        }

        val grid = viewBinding.pointCalendarGrid
        grid.removeAllViews()
        val weekdayLabels = listOf("D", "S", "T", "Q", "Q", "S", "S")
        val weekdayNames = listOf("domingo", "segunda-feira", "terça-feira", "quarta-feira", "quinta-feira", "sexta-feira", "sábado")
        weekdayLabels.forEachIndexed { column, label ->
            grid.addView(TextView(requireContext()).apply {
                text = label
                gravity = android.view.Gravity.CENTER
                textSize = 11f
                setTextColor(color(R.color.family_muted))
                contentDescription = weekdayNames[column]
            }, GridLayout.LayoutParams(GridLayout.spec(0), GridLayout.spec(column, 1f)).apply {
                width = 0
                height = dp(24)
            })
        }

        val firstColumn = month.atDay(1).dayOfWeek.value % 7
        grid.rowCount = 1 + (firstColumn + month.lengthOfMonth() + 6) / 7
        grid.columnCount = 7
        val today = LocalDate.now()
        for (dayNumber in 1..month.lengthOfMonth()) {
            val date = month.atDay(dayNumber)
            val column = (firstColumn + dayNumber - 1) % 7
            val row = 1 + (firstColumn + dayNumber - 1) / 7
            val completed = date in days
            val isToday = date == today
            val cell = FrameLayout(requireContext()).apply {
                contentDescription = when {
                    completed -> "$dayNumber de $monthName, concluído, 1 ponto"
                    isToday -> "$dayNumber de $monthName, hoje"
                    else -> "$dayNumber de $monthName"
                }

                addView(TextView(requireContext()).apply {
                    text = dayNumber.toString()
                    gravity = android.view.Gravity.CENTER
                    maxLines = 1
                    textSize = 13f
                    setTypeface(typeface, if (completed || isToday) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    setTextColor(if (completed) Color.WHITE else color(R.color.family_ink))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (completed) color(R.color.family_green) else color(R.color.family_surface))
                        setStroke(dp(if (isToday) 2 else 1), if (isToday) color(R.color.family_green_dark) else color(R.color.family_border))
                    }
                }, FrameLayout.LayoutParams(dp(38), dp(38), android.view.Gravity.CENTER))

                if (completed) {
                    addView(TextView(requireContext()).apply {
                        text = "🔥"
                        textSize = 8f
                        includeFontPadding = false
                        gravity = android.view.Gravity.CENTER
                        contentDescription = null
                    }, FrameLayout.LayoutParams(dp(14), dp(14), android.view.Gravity.BOTTOM or android.view.Gravity.END))
                }
            }
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(row), GridLayout.spec(column, 1f)).apply {
                width = 0
                height = dp(42)
                setMargins(dp(2), dp(2), dp(2), dp(2))
            })
        }
    }

    private fun renderGoals() {
        val viewBinding = binding ?: return
        val goals = taskStore.goals()
        val activeGoal = taskStore.activeGoal()
        val latestFulfilledGoal = goals
            .filter { it.fulfillment != GoalFulfillment.NONE }
            .maxByOrNull { it.fulfilledAt }
        viewBinding.activeGoalSummary.text = when {
            activeGoal != null -> "⭐ Seu objetivo atual: ${activeGoal.title} · ${formatBrl(activeGoal.priceCents!!.toLong())}"
            latestFulfilledGoal?.fulfillment == GoalFulfillment.ITEM_DELIVERED ->
                "🎉 ${latestFulfilledGoal.title} foi entregue. Escolha outro objetivo quando quiser."
            latestFulfilledGoal?.fulfillment == GoalFulfillment.PAID_IN_CASH ->
                "🎉 ${latestFulfilledGoal.title} foi pago em dinheiro. Escolha outro objetivo quando quiser."
            else -> "Sugira um objetivo e escolha um depois que os pais definirem o preço."
        }
        viewBinding.childGoalEmpty.visibility = if (goals.isEmpty()) View.VISIBLE else View.GONE
        viewBinding.childGoalList.removeAllViews()
        goals.forEach { goal -> viewBinding.childGoalList.addView(createChildGoalCard(goal, activeGoal?.id)) }
    }

    private fun createChildGoalCard(goal: ChildGoal, activeGoalId: String?): View {
        val content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        content.addView(TextView(requireContext()).apply {
            text = goal.title
            setTextColor(color(R.color.family_ink))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val isActive = goal.id == activeGoalId
        content.addView(TextView(requireContext()).apply {
            text = when {
                goal.fulfillment == GoalFulfillment.ITEM_DELIVERED -> "Objetivo entregue como item 🎁"
                goal.fulfillment == GoalFulfillment.PAID_IN_CASH -> "Objetivo pago em dinheiro 💵"
                !goal.approved -> "Aguardando o responsável definir o preço"
                isActive -> "Seu objetivo atual · ${formatBrl(goal.priceCents!!.toLong())}"
                else -> "Preço definido · ${formatBrl(goal.priceCents!!.toLong())}"
            }
            setTextColor(if (isActive) color(R.color.family_green_dark) else color(R.color.family_muted))
            textSize = 13f
            setPadding(0, dp(4), 0, 0)
        })
        if (goal.approved && goal.fulfillment == GoalFulfillment.NONE) {
            content.addView(MaterialButton(requireContext()).apply {
                text = if (isActive) "Objetivo atual" else "Escolher objetivo atual"
                isAllCaps = false
                cornerRadius = dp(10)
                isEnabled = !isActive
                backgroundTintList = ColorStateList.valueOf(color(if (isActive) R.color.family_mint else R.color.family_green))
                setTextColor(color(if (isActive) R.color.family_green_dark else R.color.white))
                setOnClickListener {
                    if (taskStore.setActiveGoal(goal.id)) {
                        Toast.makeText(requireContext(), "${goal.title} é seu objetivo atual", Toast.LENGTH_SHORT).show()
                        refreshStatus()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        }
        return MaterialCardView(requireContext()).apply {
            radius = dp(15).toFloat()
            cardElevation = dp(1).toFloat()
            strokeWidth = dp(1)
            strokeColor = color(R.color.family_border)
            setCardBackgroundColor(color(R.color.family_surface))
            addView(content)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
    }

    private fun addChildGoal() {
        val input = binding?.goalTitleInput ?: return
        val title = input.text?.toString().orEmpty()
        if (title.isBlank()) {
            Toast.makeText(requireContext(), "Escreva o nome do objetivo", Toast.LENGTH_SHORT).show()
            return
        }
        if (taskStore.addGoal(title) == null) {
            Toast.makeText(requireContext(), "Esse objetivo já existe ou a lista está cheia", Toast.LENGTH_SHORT).show()
            return
        }
        input.setText("")
        Toast.makeText(requireContext(), "Sugestão enviada para os pais definirem o preço", Toast.LENGTH_LONG).show()
        refreshStatus()
    }

    private fun renderTasks(container: LinearLayout, taskLockMonth: YearMonth?) {
        container.removeAllViews()
        taskStore.tasks().forEach { task ->
            val latest = taskStore.latestTodaySubmission(task.id)
            container.addView(createTaskCard(task, latest, taskLockMonth))
        }
        if (taskStore.tasks().isEmpty()) {
            container.addView(TextView(requireContext()).apply {
                text = "Ainda não há tarefas. Peça a um responsável para adicionar algumas."
                setTextColor(color(R.color.family_muted))
                textSize = 14f
                setPadding(dp(4), dp(12), dp(4), dp(12))
            })
        }
    }

    private fun createTaskCard(task: FamilyTask, submission: TaskSubmission?, taskLockMonth: YearMonth?): View {
        val context = requireContext()
        val card = MaterialCardView(context).apply {
            radius = dp(16).toFloat()
            cardElevation = dp(1).toFloat()
            strokeWidth = dp(1)
            strokeColor = color(R.color.family_border)
            setCardBackgroundColor(color(R.color.family_surface))
            useCompatPadding = false
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        content.addView(TextView(context).apply {
            text = task.title
            setTextColor(color(R.color.family_ink))
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        content.addView(TextView(context).apply {
            text = task.description
            setTextColor(color(R.color.family_muted))
            textSize = 13f
            setPadding(0, dp(4), 0, 0)
        })
        content.addView(TextView(context).apply {
            text = "+${task.rewardMinutes} min liberados ao enviar · 1 envio por dia" +
                (if (task.photoRequired) " · foto necessária" else "")
            setTextColor(color(R.color.family_green))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(8), 0, 0)
        })

        val status = TextView(context).apply {
            textSize = 13f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundResource(R.drawable.family_status_pill)
        }
        val action = MaterialButton(context).apply {
            isAllCaps = false
            cornerRadius = dp(11)
            backgroundTintList = ColorStateList.valueOf(color(R.color.family_green))
            setTextColor(android.graphics.Color.WHITE)
            setOnClickListener { showSubmitDialog(task) }
        }
        when (submission?.status) {
            ReviewStatus.PENDING -> {
                if (submission.rewardGranted) {
                    status.text = "Enviada · +${submission.rewardMinutes} min liberados · revisão mensal pendente"
                    status.setTextColor(color(R.color.family_pending_ink))
                    action.text = "Concluída por hoje"
                    action.isEnabled = false
                    action.backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
                    action.setTextColor(color(R.color.family_green_dark))
                } else {
                    status.text = "Comprovante enviado · falta liberar o tempo"
                    status.setTextColor(color(R.color.family_pending_ink))
                    action.text = "Tentar liberar tempo"
                    action.setOnClickListener { releaseTaskReward(submission) }
                }
            }
            ReviewStatus.APPROVED -> {
                status.text = "Aprovada no fechamento · +${submission.rewardMinutes} min liberados"
                status.setTextColor(color(R.color.family_green_dark))
                status.setBackgroundColor(color(R.color.family_mint))
                action.text = "Concluída por hoje"
                action.isEnabled = false
                action.backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
                action.setTextColor(color(R.color.family_green_dark))
            }
            ReviewStatus.NEEDS_CHANGES -> {
                status.text = "Ajuste para pontuar: ${submission.feedback}"
                status.setTextColor(color(R.color.family_rejected_ink))
                status.setBackgroundColor(color(R.color.family_rejected))
                action.text = "Tentar novamente amanhã"
                action.isEnabled = false
                action.backgroundTintList = ColorStateList.valueOf(color(R.color.family_border))
                action.setTextColor(color(R.color.family_muted))
            }
            null -> {
                status.text = "Ainda não enviada"
                status.setTextColor(color(R.color.family_muted))
                status.setBackgroundColor(color(R.color.family_background))
                action.text = "Marcar como feita"
            }
        }
        if (submission == null && taskLockMonth != null) {
            status.text = "Envios pausados para revisão mensal"
            status.setTextColor(color(R.color.family_pending_ink))
            action.text = "Aguardando revisão mensal"
            action.isEnabled = false
            action.backgroundTintList = ColorStateList.valueOf(color(R.color.family_mint))
            action.setTextColor(color(R.color.family_green_dark))
        }
        status.contentDescription = status.text
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(action, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        card.addView(content)
        return card.apply {
            val params = LinearLayout.LayoutParams(-1, -2)
            params.bottomMargin = dp(10)
            layoutParams = params
        }
    }

    private fun showSubmitDialog(task: FamilyTask) {
        val context = requireContext()
        val noteInput = EditText(context).apply {
            hint = "Observação para os pais (opcional)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(TextView(context).apply {
                text = (if (task.photoRequired) "Anexe uma foto como comprovante. " else "Você pode anexar uma foto como comprovante. ") +
                    "Ao enviar, os minutos são liberados na hora; os pais revisam no fechamento mensal."
                setTextColor(color(R.color.family_muted))
                textSize = 14f
                setPadding(0, 0, 0, dp(8))
            })
            addView(noteInput)
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle(task.title)
            .setView(scrollableDialogContent(content))
            .setPositiveButton("Enviar e liberar tempo", null)
            .setNeutralButton("Tirar foto", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (task.photoRequired) {
                    Toast.makeText(context, "Tire uma foto antes de enviar", Toast.LENGTH_SHORT).show()
                } else {
                    dialog.dismiss()
                    submitTask(task, noteInput.text.toString(), null)
                }
            }
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                launchProofCamera(task, noteInput.text.toString())
            }
        }
        dialog.show()
    }

    private fun launchProofCamera(task: FamilyTask, note: String) {
        val currentContext = context ?: return
        val captureIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val cameraPackages = currentContext.packageManager
            .queryIntentActivities(captureIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .toMutableSet()
        currentContext.packageManager.resolveActivity(captureIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
            ?.let(cameraPackages::add)
        if (cameraPackages.isEmpty()) {
            Toast.makeText(currentContext, "Nenhum app de câmera disponível", Toast.LENGTH_SHORT).show()
            return
        }

        val proofDirectory = File(currentContext.filesDir, "task_proofs")
        if (!proofDirectory.exists() && !proofDirectory.mkdirs()) {
            Toast.makeText(currentContext, "Não foi possível preparar a câmera", Toast.LENGTH_SHORT).show()
            return
        }

        val photoFile = File(proofDirectory, "proof_${UUID.randomUUID()}.jpg")
        val photoUri = runCatching {
            FileProvider.getUriForFile(currentContext, "${currentContext.packageName}.fileprovider", photoFile)
        }.getOrElse {
            Toast.makeText(currentContext, "Não foi possível abrir a câmera", Toast.LENGTH_SHORT).show()
            return
        }

        proofTask = task
        proofNote = note
        proofPhotoFile = photoFile
        proofPhotoUri = photoUri
        val cameraApp = ScreenTimeApplication.getFromContext(currentContext)
        if (!cameraApp.allowProofCameraPackages(cameraPackages)) {
            proofTask = null
            proofNote = ""
            proofPhotoFile = null
            proofPhotoUri = null
            photoFile.delete()
            Toast.makeText(currentContext, "Não foi possível liberar a câmera para o comprovante", Toast.LENGTH_SHORT).show()
            return
        }
        proofCameraApp = cameraApp
        runCatching { proofCamera.launch(photoUri) }
            .onFailure {
                cameraApp.clearProofCameraAccess()
                proofCameraApp = null
                proofTask = null
                proofNote = ""
                proofPhotoFile = null
                proofPhotoUri = null
                photoFile.delete()
                ScreenLockService.updateOverlayState(currentContext)
                Toast.makeText(currentContext, "Nenhum app de câmera disponível", Toast.LENGTH_SHORT).show()
            }
    }

    private fun submitTask(task: FamilyTask, note: String, photoUri: String?) {
        if (taskStore.taskSubmissionLockMonth() != null) {
            Toast.makeText(requireContext(), "Os envios estão pausados até a revisão mensal", Toast.LENGTH_LONG).show()
            refreshStatus()
            return
        }
        val submission = taskStore.submit(task, note, photoUri)
        if (submission == null) {
            Toast.makeText(requireContext(), "Esta tarefa já foi enviada hoje ou falta a foto obrigatória", Toast.LENGTH_SHORT).show()
            return
        }
        releaseTaskReward(submission)
    }

    private fun releaseTaskReward(submission: TaskSubmission) {
        val granted = TimeManager.grantApprovedMinutes(requireContext(), submission.rewardMinutes, submission.id)
        if (!granted) {
            Toast.makeText(requireContext(), "Envio salvo; não consegui liberar o tempo. Toque para tentar de novo.", Toast.LENGTH_LONG).show()
            refreshStatus()
            return
        }
        taskStore.markRewardGranted(submission.id)
        Toast.makeText(requireContext(), "+${submission.rewardMinutes} minutos liberados. O comprovante fica para a revisão mensal.", Toast.LENGTH_LONG).show()
        refreshStatus()
    }

    private fun color(resource: Int): Int = requireContext().getColor(resource)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun formatBrl(cents: Long): String = NumberFormat.getCurrencyInstance(Locale("pt", "BR")).format(BigDecimal.valueOf(cents, 2))
    private fun formatMonth(month: YearMonth): String =
        DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale("pt", "BR")).format(month.atDay(1))
            .replaceFirstChar { it.titlecase(Locale("pt", "BR")) }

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
