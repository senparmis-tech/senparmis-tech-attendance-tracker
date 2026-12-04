package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.DashboardCard
import com.senparmitech.attendancetracker.data.api.models.DashboardResponse
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.components.StatMetricCard
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(
    onNavigateToMark: (subject: String, section: String, dateIso: String) -> Unit,
    onNavigateToRecords: (subject: String, section: String) -> Unit,
    onNavigateToGrades: (subject: String, section: String) -> Unit
) {
    val repository = AttendanceApp.instance.repository
    val sessionManager = AttendanceApp.instance.sessionManager
    val isMonitor = sessionManager.isMonitor()
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()

    var dashboardData by remember { mutableStateOf<DashboardResponse?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun loadData() {
        isLoading = true
        errorMessage = null
        scope.launch {
            val result = repository.getDashboard()
            isLoading = false
            if (result.isSuccess) {
                dashboardData = result.getOrNull()
            } else {
                errorMessage = result.exceptionOrNull()?.message ?: "Failed to load dashboard."
            }
        }
    }

    LaunchedEffect(Unit) {
        loadData()
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Dashboard",
                subtitle = dashboardData?.today_label ?: "Eclaro Academy · Soaring Eagles",
                showBrandCrest = true,
                actions = {
                    IconButton(onClick = { loadData() }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = colors.textMuted)
                    }
                }
            )
        },
        containerColor = colors.page
    ) { padding ->
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = colors.primary)
            }
        } else if (errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = errorMessage!!, color = colors.absentFg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { loadData() },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        shape = RoundedCornerShape(ControlRadius)
                    ) {
                        Text("Retry", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            val data = dashboardData ?: return@Scaffold
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 14.dp),
                contentPadding = PaddingValues(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Low-attendance (<80%) alert banner
                if (data.overview.low_attendance_count > 0) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = colors.absentBg),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.absentFg.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(PanelRadius),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = colors.absentFg,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "${data.overview.low_attendance_count} student(s) below 80% attendance",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = colors.absentFg
                                        )
                                        Text(
                                            text = "Flagged for early academic intervention",
                                            fontSize = 11.5.sp,
                                            color = colors.absentFg.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                                val firstCard = data.cards.firstOrNull { it.watch_count > 0 } ?: data.cards.firstOrNull()
                                if (firstCard != null) {
                                    TextButton(onClick = { onNavigateToRecords(firstCard.subject, firstCard.section) }) {
                                        Text("View", color = colors.absentFg, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "TODAY'S CLASSES",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            fontWeight = FontWeight.Bold
                        )
                        val doneCount = data.cards.count { it.today_recorded }
                        if (data.cards.isNotEmpty()) {
                            Text(
                                text = "$doneCount / ${data.cards.size} recorded",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (doneCount == data.cards.size) colors.presentFg else colors.lateFg
                            )
                        }
                    }
                }

                items(data.cards) { card ->
                    SubjectSectionCard(
                        card = card,
                        showGradesButton = !isMonitor,
                        onMark = { onNavigateToMark(card.subject, card.section, data.today_iso) },
                        onRecords = { onNavigateToRecords(card.subject, card.section) },
                        onGrades = { onNavigateToGrades(card.subject, card.section) }
                    )
                }

                if (data.cards.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = colors.surface),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                            shape = RoundedCornerShape(PanelRadius),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "No classes assigned yet",
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    "Open More → Students & Subjects to add a subject and class roster.",
                                    color = colors.textMuted,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = "ACADEMIC OVERVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatMetricCard(
                                label = "Total Students",
                                value = data.overview.total_students.toString(),
                                subText = "Active enrollments",
                                modifier = Modifier.weight(1f)
                            )
                            StatMetricCard(
                                label = "Total Subjects",
                                value = data.overview.total_subjects.toString(),
                                subText = "Curriculum courses",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatMetricCard(
                                label = "Class Sections",
                                value = data.overview.total_sections.toString(),
                                subText = "Monitored sections",
                                modifier = Modifier.weight(1f)
                            )
                            StatMetricCard(
                                label = "Completed",
                                value = data.overview.completed_sessions.toString(),
                                subText = "Recorded sessions",
                                accentColor = colors.presentFg,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatMetricCard(
                                label = "Pending Today",
                                value = data.overview.pending_rollcalls.toString(),
                                subText = if (data.overview.pending_rollcalls > 0) "Roll calls needed" else "All sections done",
                                accentColor = if (data.overview.pending_rollcalls > 0) colors.lateFg else colors.presentFg,
                                modifier = Modifier.weight(1f)
                            )
                            StatMetricCard(
                                label = "Below 80%",
                                value = data.overview.low_attendance_count.toString(),
                                subText = "Needing intervention",
                                accentColor = if (data.overview.low_attendance_count > 0) colors.absentFg else null,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SubjectSectionCard(
    card: DashboardCard,
    showGradesButton: Boolean,
    onMark: () -> Unit,
    onRecords: () -> Unit,
    onGrades: () -> Unit
) {
    val colors = AppTheme.colors

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = card.subject,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
                            .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = card.section,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.brandAccent
                        )
                    }
                }

                if (card.today_recorded) {
                    Box(
                        modifier = Modifier
                            .background(colors.presentBg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.presentFg, modifier = Modifier.size(12.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Recorded", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = colors.presentFg)
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .background(colors.lateBg, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PendingActions, contentDescription = null, tint = colors.lateFg, modifier = Modifier.size(12.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pending", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = colors.lateFg)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val avgPct = card.avg?.let { (it * 100).toInt() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${card.n_students} students · ${card.held} sessions",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    fontSize = 12.5.sp
                )
                if (avgPct != null) {
                    Text(
                        text = " · avg $avgPct%",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (avgPct < 80) colors.absentFg else colors.presentFg
                    )
                }
                if (card.watch_count > 0) {
                    Text(
                        text = " · ${card.watch_count} <80%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.absentFg
                    )
                }
            }

            if (card.today_recorded && card.today_counts != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CountPill("P ${card.today_counts.p}", colors.presentBg, colors.presentFg)
                    CountPill("X ${card.today_counts.x}", colors.absentBg, colors.absentFg)
                    CountPill("L ${card.today_counts.l}", colors.lateBg, colors.lateFg)
                    CountPill("E ${card.today_counts.e}", colors.excusedBg, colors.excusedFg)
                    CountPill("R ${card.today_counts.r}", colors.recitedBg, colors.recitedFg)
                }
            }

            if (card.today_recorded && card.absent_today.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Absent: ", fontSize = 11.sp, color = colors.textMuted, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        card.absent_today.take(3).forEach { name ->
                            Box(
                                modifier = Modifier
                                    .background(colors.absentBg, RoundedCornerShape(5.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(name, fontSize = 10.5.sp, color = colors.absentFg, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (card.absent_today.size > 3) {
                            Text("+${card.absent_today.size - 3} more", fontSize = 10.5.sp, color = colors.textMuted)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onMark,
                    shape = RoundedCornerShape(ControlRadius),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (card.today_recorded) colors.surfaceSubtle else colors.primary
                    ),
                    border = if (card.today_recorded) androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = if (card.today_recorded) "Update attendance" else "Mark now",
                        color = if (card.today_recorded) colors.textPrimary else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onRecords,
                        shape = RoundedCornerShape(ControlRadius),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                    ) {
                        Text("Records", fontSize = 13.sp, color = colors.textSecondary, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
                            Text("Grades", fontSize = 13.sp, color = colors.textSecondary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CountPill(text: String, bg: Color, textCol: Color) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .border(1.dp, textCol.copy(alpha = 0.25f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text = text, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = textCol)
    }
}
