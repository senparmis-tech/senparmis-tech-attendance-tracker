package com.senparmitech.attendancetracker.ui.screens

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.MarkSubmissionItem
import com.senparmitech.attendancetracker.data.api.models.StudentRosterItem
import com.senparmitech.attendancetracker.data.api.models.SubjectItem
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.components.OfflineStatusPill
import com.senparmitech.attendancetracker.ui.components.SubjectSectionPicker
import com.senparmitech.attendancetracker.ui.components.rememberIsOnline
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class AttendanceMode {
    LIST,
    ROLL_CALL
}

@Composable
fun MarkAttendanceScreen(
    initialSubject: String? = null,
    initialSection: String? = null,
    initialDate: String? = null,
    isTabRoot: Boolean = false,
    onNavigateBack: () -> Unit
) {
    val repository = AttendanceApp.instance.repository
    val colors = AppTheme.colors
    val isOnline by rememberIsOnline()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var allSubjects by remember { mutableStateOf<List<SubjectItem>>(emptyList()) }
    var subject by remember { mutableStateOf(initialSubject ?: "") }
    var section by remember { mutableStateOf(initialSection ?: "") }
    var dateIso by remember { mutableStateOf(initialDate ?: LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)) }
    var dateLabel by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var students by remember { mutableStateOf<List<StudentRosterItem>>(emptyList()) }
    var undoSnapshot by remember { mutableStateOf<Map<Int, String>?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var filterCode by remember { mutableStateOf<String?>(null) }

    var mode by remember { mutableStateOf(AttendanceMode.LIST) }
    var rollIndex by remember { mutableStateOf(0) }
    var isRollCallDone by remember { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var hasUnsavedChanges by remember { mutableStateOf(false) }
    var savedOfflineBadge by remember { mutableStateOf(false) }

    val todayIso = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }

    fun loadRoster(targetSub: String = subject, targetSec: String = section, targetDate: String = dateIso) {
        if (targetSub.isBlank()) {
            isLoading = false
            return
        }
        isLoading = true
        scope.launch {
            val result = repository.getAttendanceRoster(targetSub, targetSec.ifBlank { null }, targetDate.ifBlank { null })
            isLoading = false
            if (result.isSuccess) {
                val data = result.getOrNull()!!
                subject = data.subject
                section = data.section
                dateIso = data.date_iso
                dateLabel = data.date_label
                topic = data.topic ?: ""
                students = data.students
                undoSnapshot = null
                rollIndex = 0
                isRollCallDone = false
                hasUnsavedChanges = false
            } else {
                Toast.makeText(context, result.exceptionOrNull()?.message ?: "Error loading roster", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        val subResult = repository.getSubjects()
        if (subResult.isSuccess) {
            allSubjects = subResult.getOrNull()?.subjects.orEmpty()
            if (subject.isBlank() && allSubjects.isNotEmpty()) {
                val firstSub = allSubjects.first()
                subject = firstSub.name
                section = firstSub.sections.firstOrNull() ?: ""
            }
        }
        if (subject.isNotBlank()) {
            loadRoster(subject, section, dateIso)
        } else {
            isLoading = false
        }
    }

    fun persistDraftNow(updated: List<StudentRosterItem>, curTopic: String = topic) {
        savedOfflineBadge = true
        scope.launch {
            val marks = updated.map { MarkSubmissionItem(it.row, it.name, it.code) }
            repository.saveDraftLocally(subject, section, dateIso, curTopic, marks)
        }
    }

    fun updateStudentCode(row: Int, code: String) {
        val updated = students.map { if (it.row == row) it.copy(code = code) else it }
        students = updated
        undoSnapshot = null
        hasUnsavedChanges = true
        persistDraftNow(updated)
    }

    fun markAllPresent() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        undoSnapshot = students.associate { it.row to it.code }
        val updated = students.map { it.copy(code = "p") }
        students = updated
        hasUnsavedChanges = true
        persistDraftNow(updated)
    }

    fun undoMarkAllPresent() {
        val snap = undoSnapshot ?: return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val restored = students.map { s -> s.copy(code = snap[s.row] ?: s.code) }
        students = restored
        undoSnapshot = null
        hasUnsavedChanges = true
        persistDraftNow(restored)
    }

    fun resetAllMarks() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        undoSnapshot = students.associate { it.row to it.code }
        val updated = students.map { it.copy(code = "") }
        students = updated
        hasUnsavedChanges = true
        persistDraftNow(updated)
    }

    fun saveAttendance() {
        if (isSaving || subject.isBlank()) return
        isSaving = true
        scope.launch {
            val marks = students.map { MarkSubmissionItem(it.row, it.name, it.code) }
            val result = repository.submitAttendance(subject, section, dateIso, topic, marks)
            isSaving = false
            if (result.isSuccess) {
                hasUnsavedChanges = false
                savedOfflineBadge = false
                undoSnapshot = null
                Toast.makeText(context, "Saved to school records!", Toast.LENGTH_SHORT).show()
            } else {
                savedOfflineBadge = true
                Toast.makeText(
                    context,
                    "Saved on this phone (offline draft). Will sync when connected.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun changeDay(offset: Long) {
        try {
            val cur = LocalDate.parse(dateIso)
            val next = cur.plusDays(offset).format(DateTimeFormatter.ISO_LOCAL_DATE)
            dateIso = next
            loadRoster(subject, section, next)
        } catch (_: Exception) {}
    }

    // Live counts
    val countP = students.count { it.code.lowercase() == "p" }
    val countX = students.count { it.code.lowercase() == "x" }
    val countL = students.count { it.code.lowercase() == "l" }
    val countE = students.count { it.code.lowercase() == "e" }
    val countR = students.count { it.code.lowercase() == "r" }
    val countUnmarked = students.count { it.code.isBlank() }
    val markedCount = students.size - countUnmarked
    val markedProgress = if (students.isNotEmpty()) markedCount.toFloat() / students.size else 0f

    // Filtered list
    val filteredStudents = students.filter { s ->
        val matchesSearch = searchQuery.isBlank() || s.name.contains(searchQuery, ignoreCase = true)
        val matchesCode = when (filterCode) {
            null -> true
            "unmarked" -> s.code.isBlank()
            else -> s.code.lowercase() == filterCode!!.lowercase()
        }
        matchesSearch && matchesCode
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Mark Attendance",
                subtitle = if (subject.isNotBlank()) "$subject · $section" else "Daily Roll Call",
                showBrandCrest = isTabRoot,
                actions = {
                    if (!isTabRoot) {
                        IconButton(onClick = onNavigateBack, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = colors.textMuted)
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (students.isNotEmpty()) {
                Surface(
                    color = colors.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        HorizontalDivider(color = colors.border, thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                CountBadge("P $countP", colors.presentBg, colors.presentFg)
                                CountBadge("X $countX", colors.absentBg, colors.absentFg)
                                CountBadge("L $countL", colors.lateBg, colors.lateFg)
                                CountBadge("E $countE", colors.excusedBg, colors.excusedFg)
                                CountBadge("R $countR", colors.recitedBg, colors.recitedFg)
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Button(
                                onClick = { saveAttendance() },
                                enabled = !isSaving,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primary
                                ),
                                shape = RoundedCornerShape(ControlRadius),
                                modifier = Modifier.height(44.dp)
                            ) {
                                if (isSaving) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(
                                                    if (hasUnsavedChanges) Color(0xFFFBBF24) else Color(0xFF4ADE80),
                                                    CircleShape
                                                )
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (hasUnsavedChanges) "Save" else "Saved",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.5.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        containerColor = colors.page
    ) { padding ->
        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.primary)
            }
        } else if (subject.isBlank()) {
            Box(modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "No active subjects found. Add a subject in More → Students & Subjects.",
                    color = colors.textMuted,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Sticky Header: Subject Switcher (on Tab) + Date + Progress Counter ("18/32 marked") + Offline Pill
                Surface(
                    color = colors.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        if (isTabRoot && allSubjects.size > 1) {
                            SubjectSectionPicker(
                                subjects = allSubjects,
                                subject = subject,
                                section = section,
                                onChange = { newSub, newSec ->
                                    subject = newSub
                                    section = newSec
                                    loadRoster(newSub, newSec, dateIso)
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Date row + Offline / Draft status badge
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { changeDay(-1) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous day", tint = colors.textSecondary)
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.CalendarToday, contentDescription = null, tint = colors.link, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = dateLabel.ifBlank { dateIso },
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp,
                                        color = colors.textPrimary
                                    )
                                    if (dateIso != todayIso) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.primary.copy(alpha = 0.14f))
                                                .border(1.dp, colors.primary, RoundedCornerShape(6.dp))
                                                .clickable {
                                                    dateIso = todayIso
                                                    loadRoster(subject, section, todayIso)
                                                }
                                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                        ) {
                                            Text("Today", fontSize = 10.5.sp, color = colors.link, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                IconButton(
                                    onClick = { changeDay(1) },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(Icons.Default.ChevronRight, contentDescription = "Next day", tint = colors.textSecondary)
                                }
                            }

                            OfflineStatusPill(isOnline = isOnline, hasPendingDraft = savedOfflineBadge && hasUnsavedChanges)
                        }

                        // Live Progress Counter ("18/32 marked") + Bar
                        if (students.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$markedCount / ${students.size} marked",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (markedCount == students.size) colors.presentFg else colors.textSecondary
                                )
                                Text(
                                    text = if (countUnmarked == 0) "Ready to save" else "$countUnmarked unmarked",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (countUnmarked == 0) colors.presentFg else colors.textMuted
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { markedProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = if (markedCount == students.size) colors.presentFg else colors.primary,
                                trackColor = colors.surfaceSubtle
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Segmented Mode Switcher (Roster List vs Roll-Call Flashcards)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surfaceSubtle, RoundedCornerShape(ControlRadius))
                                .border(1.dp, colors.border, RoundedCornerShape(ControlRadius))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ModeTabButton(
                                title = "Roster List",
                                icon = Icons.Default.FormatListBulleted,
                                isSelected = mode == AttendanceMode.LIST,
                                modifier = Modifier.weight(1f)
                            ) {
                                mode = AttendanceMode.LIST
                            }
                            ModeTabButton(
                                title = "Roll-Call Cards",
                                icon = Icons.Default.TouchApp,
                                isSelected = mode == AttendanceMode.ROLL_CALL,
                                modifier = Modifier.weight(1f)
                            ) {
                                mode = AttendanceMode.ROLL_CALL
                                if (isRollCallDone && students.isNotEmpty()) {
                                    rollIndex = 0
                                    isRollCallDone = false
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.border, thickness = 1.dp)

                AnimatedContent(
                    targetState = mode,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                    label = "attendance_mode"
                ) { currentMode ->
                    when (currentMode) {
                        AttendanceMode.LIST -> {
                            ListModeView(
                                topic = topic,
                                onTopicChange = {
                                    topic = it
                                    hasUnsavedChanges = true
                                    persistDraftNow(students, it)
                                },
                                searchQuery = searchQuery,
                                onSearchQueryChange = { searchQuery = it },
                                filterCode = filterCode,
                                onFilterCodeChange = { filterCode = it },
                                countAll = students.size,
                                countUnmarked = countUnmarked,
                                countP = countP,
                                countX = countX,
                                countL = countL,
                                countE = countE,
                                countR = countR,
                                filteredStudents = filteredStudents,
                                canUndoAllPresent = undoSnapshot != null,
                                onMarkAllPresent = { markAllPresent() },
                                onUndoAllPresent = { undoMarkAllPresent() },
                                onResetAll = { resetAllMarks() },
                                onCodeSelected = { row, code ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    updateStudentCode(row, code)
                                }
                            )
                        }
                        AttendanceMode.ROLL_CALL -> {
                            RollCallModeView(
                                students = students,
                                currentIndex = rollIndex,
                                isDone = isRollCallDone,
                                onSelectCode = { code ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (rollIndex in students.indices) {
                                        updateStudentCode(students[rollIndex].row, code)
                                        if (rollIndex < students.size - 1) {
                                            rollIndex++
                                        } else {
                                            isRollCallDone = true
                                        }
                                    }
                                },
                                onPrev = { if (rollIndex > 0) rollIndex-- },
                                onSkip = {
                                    if (rollIndex < students.size - 1) rollIndex++ else isRollCallDone = true
                                },
                                onSwitchToList = { mode = AttendanceMode.LIST },
                                onRestart = {
                                    rollIndex = 0
                                    isRollCallDone = false
                                },
                                onSave = { saveAttendance() },
                                countP = countP,
                                countX = countX,
                                countL = countL,
                                countE = countE,
                                countR = countR
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeTabButton(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = AppTheme.colors
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (isSelected) colors.primary else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (isSelected) Color.White else colors.textMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = title,
                color = if (isSelected) Color.White else colors.textSecondary,
                fontSize = 12.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun ListModeView(
    topic: String,
    onTopicChange: (String) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    filterCode: String?,
    onFilterCodeChange: (String?) -> Unit,
    countAll: Int,
    countUnmarked: Int,
    countP: Int,
    countX: Int,
    countL: Int,
    countE: Int,
    countR: Int,
    filteredStudents: List<StudentRosterItem>,
    canUndoAllPresent: Boolean,
    onMarkAllPresent: () -> Unit,
    onUndoAllPresent: () -> Unit,
    onResetAll: () -> Unit,
    onCodeSelected: (row: Int, code: String) -> Unit
) {
    val colors = AppTheme.colors

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Fast Actions + Lesson Topic Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(PanelRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onMarkAllPresent,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.presentBg),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.presentFg.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(ControlRadius),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Icon(Icons.Default.DoneAll, contentDescription = null, tint = colors.presentFg, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Mark all present", fontSize = 12.5.sp, color = colors.presentFg, fontWeight = FontWeight.Bold)
                        }

                        if (canUndoAllPresent) {
                            OutlinedButton(
                                onClick = onUndoAllPresent,
                                shape = RoundedCornerShape(ControlRadius),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Text("Undo", fontSize = 12.sp, color = colors.link, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            OutlinedButton(
                                onClick = onResetAll,
                                shape = RoundedCornerShape(ControlRadius),
                                border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                                modifier = Modifier.heightIn(min = 44.dp)
                            ) {
                                Text("Clear", fontSize = 12.sp, color = colors.textMuted)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = topic,
                        onValueChange = onTopicChange,
                        placeholder = { Text("Lesson topic or note (optional)", fontSize = 12.5.sp, color = colors.textMuted) },
                        singleLine = true,
                        shape = RoundedCornerShape(ControlRadius),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.primary,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.textPrimary,
                            unfocusedTextColor = colors.textPrimary,
                            focusedContainerColor = colors.surfaceSubtle.copy(alpha = 0.5f),
                            unfocusedContainerColor = colors.surfaceSubtle.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Search + Filter Chips
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Search student name...", fontSize = 13.sp, color = colors.textMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (searchQuery.isNotBlank()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", tint = colors.textMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(ControlRadius),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.primary,
                    unfocusedBorderColor = colors.border,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedContainerColor = colors.surface,
                    unfocusedContainerColor = colors.surface
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CountFilterPill("All", countAll, filterCode == null, colors.primary) { onFilterCodeChange(null) }
                if (countUnmarked > 0) {
                    CountFilterPill("Unmarked", countUnmarked, filterCode == "unmarked", colors.textMuted) { onFilterCodeChange("unmarked") }
                }
                CountFilterPill("P", countP, filterCode == "p", colors.presentFg) { onFilterCodeChange("p") }
                CountFilterPill("X", countX, filterCode == "x", colors.absentFg) { onFilterCodeChange("x") }
                CountFilterPill("L", countL, filterCode == "l", colors.lateFg) { onFilterCodeChange("l") }
                CountFilterPill("E", countE, filterCode == "e", colors.excusedFg) { onFilterCodeChange("e") }
                CountFilterPill("R", countR, filterCode == "r", colors.recitedFg) { onFilterCodeChange("r") }
            }
        }

        if (filteredStudents.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) "No students matching \"$searchQuery\"" else "No students in this filter.",
                        color = colors.textMuted,
                        fontSize = 13.5.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            itemsIndexed(filteredStudents, key = { _, it -> it.row }) { idx, s ->
                StudentMarkRow(
                    index = idx + 1,
                    student = s,
                    onCodeSelected = { code -> onCodeSelected(s.row, code) }
                )
            }
        }
    }
}

@Composable
private fun RollCallModeView(
    students: List<StudentRosterItem>,
    currentIndex: Int,
    isDone: Boolean,
    onSelectCode: (code: String) -> Unit,
    onPrev: () -> Unit,
    onSkip: () -> Unit,
    onSwitchToList: () -> Unit,
    onRestart: () -> Unit,
    onSave: () -> Unit,
    countP: Int,
    countX: Int,
    countL: Int,
    countE: Int,
    countR: Int
) {
    val colors = AppTheme.colors

    if (students.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("No students enrolled in this section.", color = colors.textMuted, fontSize = 14.sp)
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!isDone && currentIndex in students.indices) {
            val student = students[currentIndex]
            val progress = (currentIndex + 1).toFloat() / students.size

            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(PanelRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Student ${currentIndex + 1} of ${students.size}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "${(progress * 100).toInt()}%",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.link
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = colors.primary,
                        trackColor = colors.surfaceSubtle
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                shape = RoundedCornerShape(PanelRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
                            .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "STUDENT #${currentIndex + 1}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.textMuted
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = student.name,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    val (statusBg, statusFg, statusText) = when (student.code.lowercase()) {
                        "p" -> Triple(colors.presentBg, colors.presentFg, "Currently: Present (P)")
                        "x" -> Triple(colors.absentBg, colors.absentFg, "Currently: Absent (X)")
                        "l" -> Triple(colors.lateBg, colors.lateFg, "Currently: Late (L)")
                        "e" -> Triple(colors.excusedBg, colors.excusedFg, "Currently: Excused (E)")
                        "r" -> Triple(colors.recitedBg, colors.recitedFg, "Currently: Recited (R)")
                        else -> Triple(colors.surfaceSubtle, colors.textMuted, "Not Marked Yet")
                    }

                    Box(
                        modifier = Modifier
                            .background(statusBg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = statusText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = statusFg
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    RollCallBigButton(
                        code = "P",
                        label = "Present",
                        bgColor = colors.presentBg,
                        textColor = colors.presentFg,
                        isSelected = student.code.lowercase() == "p",
                        onClick = { onSelectCode("p") }
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    RollCallBigButton(
                        code = "X",
                        label = "Absent",
                        bgColor = colors.absentBg,
                        textColor = colors.absentFg,
                        isSelected = student.code.lowercase() == "x",
                        onClick = { onSelectCode("x") }
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RollCallMediumButton(
                            code = "L · Late",
                            bgColor = colors.lateBg,
                            textColor = colors.lateFg,
                            isSelected = student.code.lowercase() == "l",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectCode("l") }
                        )
                        RollCallMediumButton(
                            code = "E · Excused",
                            bgColor = colors.excusedBg,
                            textColor = colors.excusedFg,
                            isSelected = student.code.lowercase() == "e",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectCode("e") }
                        )
                        RollCallMediumButton(
                            code = "R · Recited",
                            bgColor = colors.recitedBg,
                            textColor = colors.recitedFg,
                            isSelected = student.code.lowercase() == "r",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectCode("r") }
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onPrev,
                            enabled = currentIndex > 0,
                            shape = RoundedCornerShape(ControlRadius),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text("‹ Prev", fontSize = 12.sp, color = if (currentIndex > 0) colors.textSecondary else colors.textMuted)
                        }

                        TextButton(onClick = onSwitchToList, modifier = Modifier.heightIn(min = 44.dp)) {
                            Text("List view", fontSize = 12.5.sp, color = colors.link, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = onSkip,
                            shape = RoundedCornerShape(ControlRadius),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text("Skip ›", fontSize = 12.sp, color = colors.textSecondary)
                        }
                    }
                }
            }
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.presentFg.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(PanelRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .background(colors.presentBg, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.presentFg, modifier = Modifier.size(34.dp))
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = "Roll-Call Complete",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "All ${students.size} students reviewed.",
                        fontSize = 13.sp,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CountBadge("P $countP", colors.presentBg, colors.presentFg)
                        CountBadge("X $countX", colors.absentBg, colors.absentFg)
                        CountBadge("L $countL", colors.lateBg, colors.lateFg)
                        CountBadge("E $countE", colors.excusedBg, colors.excusedFg)
                        CountBadge("R $countR", colors.recitedBg, colors.recitedFg)
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Button(
                        onClick = onSave,
                        shape = RoundedCornerShape(ControlRadius),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save Attendance", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onSwitchToList,
                            shape = RoundedCornerShape(ControlRadius),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Text("Review List", color = colors.textSecondary)
                        }
                        OutlinedButton(
                            onClick = onRestart,
                            shape = RoundedCornerShape(ControlRadius),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Text("Restart", color = colors.textMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RollCallBigButton(
    code: String,
    label: String,
    bgColor: Color,
    textColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = if (isSelected) textColor else bgColor,
        border = androidx.compose.foundation.BorderStroke(1.5.dp, textColor),
        shape = RoundedCornerShape(ControlRadius),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = code,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isSelected) Color.White else textColor
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) Color.White else textColor
            )
        }
    }
}

@Composable
private fun RollCallMediumButton(
    code: String,
    bgColor: Color,
    textColor: Color,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = if (isSelected) textColor else bgColor,
        border = androidx.compose.foundation.BorderStroke(1.5.dp, textColor),
        shape = RoundedCornerShape(ControlRadius),
        modifier = modifier.height(46.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = code,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) Color.White else textColor
            )
        }
    }
}

@Composable
fun StudentMarkRow(
    index: Int,
    student: StudentRosterItem,
    onCodeSelected: (String) -> Unit
) {
    val colors = AppTheme.colors

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .background(colors.surfaceSubtle, RoundedCornerShape(5.dp))
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("#$index", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = colors.textMuted)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = student.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        color = colors.textPrimary
                    )
                }

                val (chipBg, chipFg, chipText) = when (student.code.lowercase()) {
                    "p" -> Triple(colors.presentBg, colors.presentFg, "P · Present")
                    "x" -> Triple(colors.absentBg, colors.absentFg, "X · Absent")
                    "l" -> Triple(colors.lateBg, colors.lateFg, "L · Late")
                    "e" -> Triple(colors.excusedBg, colors.excusedFg, "E · Excused")
                    "r" -> Triple(colors.recitedBg, colors.recitedFg, "R · Recited")
                    else -> Triple(colors.surfaceSubtle, colors.textMuted, "Unmarked")
                }
                Box(
                    modifier = Modifier
                        .background(chipBg, RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(chipText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = chipFg)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 5 accessible 44dp thumb buttons (P, X, L, E, R)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CodeButton("P", student.code.lowercase() == "p", colors.presentBg, colors.presentFg, Modifier.weight(1f)) { onCodeSelected("p") }
                CodeButton("X", student.code.lowercase() == "x", colors.absentBg, colors.absentFg, Modifier.weight(1f)) { onCodeSelected("x") }
                CodeButton("L", student.code.lowercase() == "l", colors.lateBg, colors.lateFg, Modifier.weight(1f)) { onCodeSelected("l") }
                CodeButton("E", student.code.lowercase() == "e", colors.excusedBg, colors.excusedFg, Modifier.weight(1f)) { onCodeSelected("e") }
                CodeButton("R", student.code.lowercase() == "r", colors.recitedBg, colors.recitedFg, Modifier.weight(1f)) { onCodeSelected("r") }
            }
        }
    }
}

@Composable
fun CodeButton(
    letter: String,
    isSelected: Boolean,
    bgActive: Color,
    fgActive: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = AppTheme.colors
    Surface(
        onClick = onClick,
        color = if (isSelected) fgActive else colors.surfaceSubtle,
        border = androidx.compose.foundation.BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) fgActive else colors.borderStrong
        ),
        shape = RoundedCornerShape(ControlRadius),
        modifier = modifier.height(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = letter,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isSelected) Color.White else colors.textSecondary
            )
        }
    }
}

@Composable
private fun CountFilterPill(
    label: String,
    count: Int,
    isSelected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val colors = AppTheme.colors
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (isSelected) colors.surface else colors.surfaceSubtle)
            .border(1.5.dp, if (isSelected) accentColor else colors.border, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) colors.textPrimary else colors.textSecondary
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "$count",
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isSelected) accentColor else colors.textMuted
            )
        }
    }
}

@Composable
private fun CountBadge(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .border(1.dp, fg.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        Text(text = text, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = fg)
    }
}
