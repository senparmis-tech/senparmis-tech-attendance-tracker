package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.GradeItem
import com.senparmitech.attendancetracker.data.api.models.GradebookResponse
import com.senparmitech.attendancetracker.data.api.models.GradebookStudentRow
import com.senparmitech.attendancetracker.data.api.models.SubjectItem
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.components.SubjectSectionPicker
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun GradebookScreen(
    initialSubject: String? = null,
    initialSection: String? = null,
    isTabRoot: Boolean = false,
    onNavigateBack: () -> Unit
) {
    val repository = AttendanceApp.instance.repository
    val sessionManager = AttendanceApp.instance.sessionManager
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()

    var allSubjects by remember { mutableStateOf<List<SubjectItem>>(emptyList()) }
    var subject by remember { mutableStateOf(initialSubject ?: "") }
    var section by remember { mutableStateOf(initialSection ?: "") }
    var gradebookData by remember { mutableStateOf<GradebookResponse?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var editRow by remember { mutableStateOf<GradebookStudentRow?>(null) }

    val isTeacher = sessionManager.getUserRole() == "teacher" && !sessionManager.isMonitor()

    fun loadGrades(targetSub: String = subject, targetSec: String = section) {
        if (targetSub.isBlank()) {
            isLoading = false
            return
        }
        isLoading = true
        errorMessage = null
        scope.launch {
            val res = repository.getGrades(targetSub, targetSec.ifBlank { null })
            isLoading = false
            if (res.isSuccess) {
                val body = res.getOrNull()
                gradebookData = body
                if (body != null) {
                    subject = body.subject
                    section = body.section
                }
            } else {
                errorMessage = res.exceptionOrNull()?.message ?: "Failed to load gradebook."
            }
        }
    }

    LaunchedEffect(Unit) {
        val subsRes = repository.getSubjects()
        if (subsRes.isSuccess) {
            allSubjects = subsRes.getOrNull()?.subjects.orEmpty()
            if (subject.isBlank() && allSubjects.isNotEmpty()) {
                val first = allSubjects.first()
                subject = first.name
                section = first.sections.firstOrNull() ?: "BSCS-1A"
            }
        }
        if (subject.isNotBlank()) {
            loadGrades(subject, section)
        } else {
            isLoading = false
        }
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Grades",
                subtitle = if (subject.isNotBlank()) "$subject · $section" else "Philippine Scale (1.00 – 5.00)",
                showBrandCrest = isTabRoot,
                actions = {
                    IconButton(onClick = { loadGrades() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = colors.textMuted)
                    }
                    if (!isTabRoot) {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = colors.textMuted)
                        }
                    }
                }
            )
        },
        containerColor = colors.page
    ) { padding ->
        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.primary)
            }
        } else if (errorMessage != null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp), contentAlignment = Alignment.Center) {
                Text(text = errorMessage!!, color = colors.absentFg, fontWeight = FontWeight.SemiBold)
            }
        } else if (subject.isBlank()) {
            Box(modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text("No active subjects yet.", color = colors.textMuted)
            }
        } else {
            val data = gradebookData ?: return@Scaffold
            val canEdit = isTeacher && !data.is_archived

            editRow?.let { target ->
                ScoreEntryDialog(
                    row = target,
                    items = data.items,
                    onDismiss = { editRow = null },
                    onSave = { changes ->
                        val err = repository.saveScores(subject, section.ifBlank { null }, target.enrollment_id, changes)
                        if (err == null) {
                            editRow = null
                            loadGrades()
                        }
                        err
                    }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                if (isTabRoot && allSubjects.size > 1) {
                    Surface(color = colors.surface, modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            SubjectSectionPicker(
                                subjects = allSubjects,
                                subject = subject,
                                section = section,
                                onChange = { s, sec ->
                                    subject = s
                                    section = sec
                                    loadGrades(s, sec)
                                }
                            )
                        }
                    }
                    HorizontalDivider(color = colors.border, thickness = 1.dp)
                }

                if (data.is_archived) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.excusedBg)
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Archive, contentDescription = null, tint = colors.excusedFg, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Archived subject · Grades preserved (Read-Only)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.excusedFg
                            )
                        }
                    }
                }

                // Weights strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .background(colors.surface, RoundedCornerShape(PanelRadius))
                        .border(1.dp, colors.border, RoundedCornerShape(PanelRadius))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Exam ${data.weights.exam.toInt()}% · Quiz ${data.weights.quiz.toInt()}% · Activity ${data.weights.activity.toInt()}%",
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${data.items.size} items",
                        fontSize = 11.5.sp,
                        color = colors.link,
                        fontWeight = FontWeight.Bold
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(data.rows, key = { it.enrollment_id }) { row ->
                        StudentGradeCard(row = row, items = data.items, canEdit = canEdit, onEdit = { editRow = row })
                    }
                }
            }
        }
    }
}

@Composable
fun StudentGradeCard(
    row: GradebookStudentRow,
    items: List<GradeItem>,
    canEdit: Boolean = false,
    onEdit: () -> Unit = {}
) {
    val colors = AppTheme.colors
    var isExpanded by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { isExpanded = !isExpanded }
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(row.name, fontWeight = FontWeight.Bold, color = colors.textPrimary, fontSize = 14.5.sp)
                    if (!row.student_no.isNullOrBlank()) {
                        Text(row.student_no, fontSize = 11.sp, color = colors.textMuted)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (row.final_pct != null) {
                        Box(
                            modifier = Modifier
                                .background(
                                    if (row.passing == false) colors.absentBg else colors.presentBg,
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "%.1f%%".format(row.final_pct),
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (row.passing == false) colors.absentFg else colors.presentFg
                            )
                        }
                    }

                    if (row.scale != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = row.scale,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp,
                            color = if (row.passing == false) colors.absentFg else colors.presentFg
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    HorizontalDivider(color = colors.border, thickness = 1.dp)
                    Spacer(modifier = Modifier.height(10.dp))

                    if (canEdit && items.isNotEmpty()) {
                        Button(
                            onClick = onEdit,
                            shape = RoundedCornerShape(ControlRadius),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 42.dp)
                        ) {
                            Text("Enter scores", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Text("CATEGORY BREAKDOWN", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.textMuted)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val examPct = row.cat_pct["exam"]
                        val quizPct = row.cat_pct["quiz"]
                        val actPct = row.cat_pct["activity"]
                        Text("Exam: ${if (examPct != null) "%.1f%%".format(examPct) else "—"}", fontSize = 12.sp, color = colors.textSecondary)
                        Text("Quiz: ${if (quizPct != null) "%.1f%%".format(quizPct) else "—"}", fontSize = 12.sp, color = colors.textSecondary)
                        Text("Activity: ${if (actPct != null) "%.1f%%".format(actPct) else "—"}", fontSize = 12.sp, color = colors.textSecondary)
                    }

                    if (items.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("SCORES", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.textMuted)
                        Spacer(modifier = Modifier.height(4.dp))

                        items.forEach { it ->
                            val score = row.scores[it.id.toString()]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${it.label}: ${it.title} (/${it.max_score.toInt()})", fontSize = 11.5.sp, color = colors.textMuted)
                                Text(
                                    text = if (score != null) score.toString() else "—",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fmtScore(d: Double): String = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()

@Composable
fun ScoreEntryDialog(
    row: GradebookStudentRow,
    items: List<GradeItem>,
    onDismiss: () -> Unit,
    onSave: suspend (changes: List<Pair<Int, Double?>>) -> String?
) {
    val colors = AppTheme.colors
    val inputs = remember {
        mutableStateMapOf<Int, String>().also { m ->
            items.forEach { m[it.id] = row.scores[it.id.toString()]?.let(::fmtScore) ?: "" }
        }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit() {
        val changes = mutableListOf<Pair<Int, Double?>>()
        for (item in items) {
            val text = (inputs[item.id] ?: "").trim()
            val old = row.scores[item.id.toString()]
            val value: Double? = if (text.isEmpty()) null else text.toDoubleOrNull()
            if (text.isNotEmpty() && value == null) {
                error = "${item.title}: enter a number."
                return
            }
            if (value != null && (value < 0 || value > item.max_score)) {
                error = "${item.title}: use 0 to ${fmtScore(item.max_score)}."
                return
            }
            if (value != old) changes.add(item.id to value)
        }
        if (changes.isEmpty()) {
            onDismiss()
            return
        }
        saving = true
        error = null
        scope.launch {
            val err = onSave(changes)
            saving = false
            if (err != null) error = err
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = colors.surface,
        shape = RoundedCornerShape(PanelRadius),
        title = { Text(row.name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { item ->
                    OutlinedTextField(
                        value = inputs[item.id] ?: "",
                        onValueChange = { v -> inputs[item.id] = v.filter { c -> c.isDigit() || c == '.' }.take(7) },
                        label = { Text("${item.label}: ${item.title} (max ${fmtScore(item.max_score)})") },
                        singleLine = true,
                        shape = RoundedCornerShape(ControlRadius),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
                if (error != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(error!!, color = colors.absentFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !saving,
                onClick = { submit() },
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                shape = RoundedCornerShape(ControlRadius)
            ) {
                Text("Save", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel", color = colors.textMuted)
            }
        }
    )
}
