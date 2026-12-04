package com.senparmitech.attendancetracker.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.ArchivedSubjectItem
import com.senparmitech.attendancetracker.data.api.models.SubjectItem
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun SubjectsScreen(
    onNavigateToMark: (subject: String, section: String, dateIso: String) -> Unit,
    onNavigateToRecords: (subject: String, section: String) -> Unit,
    onNavigateToGrades: (subject: String, section: String) -> Unit,
    onNavigateBack: (() -> Unit)? = null
) {
    val repository = AttendanceApp.instance.repository
    val sessionManager = AttendanceApp.instance.sessionManager
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()

    var subjects by remember { mutableStateOf<List<SubjectItem>>(emptyList()) }
    var archivedSubjects by remember { mutableStateOf<List<ArchivedSubjectItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showArchived by remember { mutableStateOf(false) }

    val isMonitor = sessionManager.isMonitor()
    val canArchive = sessionManager.getUserRole() == "teacher" && !isMonitor
    val context = LocalContext.current
    var archiveTarget by remember { mutableStateOf<SubjectItem?>(null) }
    var restoreTarget by remember { mutableStateOf<ArchivedSubjectItem?>(null) }
    var archiveNote by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }

    val todayIso = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }

    fun loadData() {
        isLoading = true
        errorMessage = null
        scope.launch {
            val result = repository.getSubjects()
            isLoading = false
            if (result.isSuccess) {
                val data = result.getOrNull()
                subjects = data?.subjects ?: emptyList()
                archivedSubjects = data?.archived_subjects ?: emptyList()
            } else {
                errorMessage = result.exceptionOrNull()?.message ?: "Failed to load subjects."
            }
        }
    }

    LaunchedEffect(Unit) { loadData() }

    archiveTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!working) archiveTarget = null },
            containerColor = colors.surface,
            shape = RoundedCornerShape(PanelRadius),
            title = { Text("Archive ${target.name}?", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "It will be hidden from roll call and the dashboard. Attendance and grades remain preserved, and you can restore it anytime.",
                        color = colors.textSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = archiveNote,
                        onValueChange = { archiveNote = it.take(200) },
                        label = { Text("Note (optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(ControlRadius),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !working,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                    shape = RoundedCornerShape(ControlRadius),
                    onClick = {
                        working = true
                        scope.launch {
                            val err = repository.archiveSubject(target.name, archiveNote.trim())
                            working = false
                            if (err == null) {
                                archiveTarget = null
                                archiveNote = ""
                                Toast.makeText(context, "Archived ${target.name}", Toast.LENGTH_SHORT).show()
                                loadData()
                            } else {
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) { Text("Archive", color = Color.White, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !working, onClick = { archiveTarget = null }) {
                    Text("Cancel", color = colors.textMuted)
                }
            }
        )
    }

    restoreTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!working) restoreTarget = null },
            containerColor = colors.surface,
            shape = RoundedCornerShape(PanelRadius),
            title = { Text("Restore ${target.name}?", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "It returns to your active subjects list so roll call can be recorded again.",
                    color = colors.textSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    enabled = !working,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                    shape = RoundedCornerShape(ControlRadius),
                    onClick = {
                        working = true
                        scope.launch {
                            val err = repository.unarchiveSubject(target.name)
                            working = false
                            if (err == null) {
                                restoreTarget = null
                                Toast.makeText(context, "Restored ${target.name}", Toast.LENGTH_SHORT).show()
                                loadData()
                            } else {
                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) { Text("Restore", color = Color.White, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(enabled = !working, onClick = { restoreTarget = null }) {
                    Text("Cancel", color = colors.textMuted)
                }
            }
        )
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Subjects",
                subtitle = "${subjects.size} active · ${archivedSubjects.size} archived",
                showBrandCrest = onNavigateBack == null,
                actions = {
                    IconButton(onClick = { loadData() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = colors.textMuted)
                    }
                    if (onNavigateBack != null) {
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
            Box(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(errorMessage!!, color = colors.absentFg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { loadData() },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        shape = RoundedCornerShape(ControlRadius)
                    ) { Text("Retry", color = Color.White, fontWeight = FontWeight.Bold) }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 14.dp),
                contentPadding = PaddingValues(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Book, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "ACTIVE SUBJECTS (${subjects.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (subjects.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surface, RoundedCornerShape(PanelRadius))
                                .border(1.dp, colors.border, RoundedCornerShape(PanelRadius))
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("No active subjects found.", color = colors.textMuted, fontSize = 13.sp)
                        }
                    }
                }

                items(subjects) { subject ->
                    ActiveSubjectCard(
                        subject = subject,
                        showGradesButton = !isMonitor,
                        onMark = { section -> onNavigateToMark(subject.name, section, todayIso) },
                        onRecords = { section -> onNavigateToRecords(subject.name, section) },
                        onGrades = { section -> onNavigateToGrades(subject.name, section) },
                        canArchive = canArchive,
                        onArchive = {
                            archiveNote = ""
                            archiveTarget = subject
                        }
                    )
                }

                if (archivedSubjects.isNotEmpty()) {
                    item {
                        Card(
                            onClick = { showArchived = !showArchived },
                            colors = CardDefaults.cardColors(containerColor = colors.surface),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                            shape = RoundedCornerShape(PanelRadius),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Archive, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text("Archived subjects", fontWeight = FontWeight.Bold, color = colors.textPrimary, fontSize = 13.5.sp)
                                        Text("${archivedSubjects.size} subjects · records preserved", fontSize = 11.5.sp, color = colors.textMuted)
                                    }
                                }
                                Icon(
                                    if (showArchived) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    if (showArchived) {
                        items(archivedSubjects) { archived ->
                            ArchivedSubjectCard(
                                archived = archived,
                                showGradesButton = !isMonitor,
                                onRecords = { onNavigateToRecords(archived.name, "") },
                                onGrades = { onNavigateToGrades(archived.name, "") },
                                canRestore = canArchive,
                                onRestore = { restoreTarget = archived }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveSubjectCard(
    subject: SubjectItem,
    showGradesButton: Boolean,
    onMark: (section: String) -> Unit,
    onRecords: (section: String) -> Unit,
    onGrades: (section: String) -> Unit,
    canArchive: Boolean,
    onArchive: () -> Unit
) {
    val colors = AppTheme.colors
    var expanded by remember { mutableStateOf(subject.sections.size == 1) }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = subject.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${subject.sections.size} section(s) · ${subject.n_students} students",
                        fontSize = 11.5.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                if (subject.sections.size > 1) {
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(40.dp)) {
                        Icon(
                            if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = colors.textMuted
                        )
                    }
                }
            }

            if (expanded || subject.sections.size == 1) {
                Spacer(modifier = Modifier.height(10.dp))
                subject.sections.forEach { section ->
                    SectionRow(
                        section = section,
                        showGradesButton = showGradesButton,
                        onMark = { onMark(section) },
                        onRecords = { onRecords(section) },
                        onGrades = { onGrades(section) }
                    )
                    if (section != subject.sections.last()) {
                        HorizontalDivider(color = colors.border, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            } else if (subject.sections.size > 1) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    subject.sections.take(5).forEach { section ->
                        Box(
                            modifier = Modifier
                                .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
                                .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(text = section, fontSize = 11.sp, color = colors.brandAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                TextButton(onClick = { expanded = true }) {
                    Text("Expand sections", fontSize = 11.5.sp, color = colors.link, fontWeight = FontWeight.SemiBold)
                }
            }

            if (canArchive) {
                TextButton(onClick = onArchive, modifier = Modifier.align(Alignment.End)) {
                    Text("Archive subject", fontSize = 12.sp, color = colors.textMuted)
                }
            }
        }
    }
}

@Composable
private fun SectionRow(
    section: String,
    showGradesButton: Boolean,
    onMark: () -> Unit,
    onRecords: () -> Unit,
    onGrades: () -> Unit
) {
    val colors = AppTheme.colors
    Column {
        Box(
            modifier = Modifier
                .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
                .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(text = section, fontSize = 11.5.sp, color = colors.brandAccent, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onMark,
                shape = RoundedCornerShape(ControlRadius),
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                modifier = Modifier
                    .weight(1.3f)
                    .heightIn(min = 44.dp)
            ) {
                Text("Mark now", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
            }
            OutlinedButton(
                onClick = onRecords,
                shape = RoundedCornerShape(ControlRadius),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
            ) {
                Text("Records", fontSize = 12.sp, color = colors.textSecondary, fontWeight = FontWeight.SemiBold)
            }
            if (showGradesButton) {
                OutlinedButton(
                    onClick = onGrades,
                    shape = RoundedCornerShape(ControlRadius),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                ) {
                    Text("Grades", fontSize = 12.sp, color = colors.textSecondary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ArchivedSubjectCard(
    archived: ArchivedSubjectItem,
    showGradesButton: Boolean,
    onRecords: () -> Unit,
    onGrades: () -> Unit,
    canRestore: Boolean,
    onRestore: () -> Unit
) {
    val colors = AppTheme.colors
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(archived.name, fontWeight = FontWeight.Bold, color = colors.textPrimary, fontSize = 14.5.sp)
                    if (archived.archived_at != null) {
                        Text("Archived ${archived.archived_at.take(10)}", fontSize = 10.5.sp, color = colors.textMuted)
                    }
                    if (!archived.archive_note.isNullOrBlank()) {
                        Text(archived.archive_note, fontSize = 11.5.sp, color = colors.textSecondary, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                Box(
                    modifier = Modifier
                        .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
                        .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("Archived", fontSize = 10.5.sp, color = colors.textMuted, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onRecords,
                    shape = RoundedCornerShape(ControlRadius),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                ) {
                    Text("Records", fontSize = 12.sp, color = colors.textSecondary)
                }
                if (showGradesButton) {
                    OutlinedButton(
                        onClick = onGrades,
                        shape = RoundedCornerShape(ControlRadius),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                    ) {
                        Text("Grades", fontSize = 12.sp, color = colors.textSecondary)
                    }
                }
                if (canRestore) {
                    Button(
                        onClick = onRestore,
                        shape = RoundedCornerShape(ControlRadius),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                    ) {
                        Text("Restore", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
