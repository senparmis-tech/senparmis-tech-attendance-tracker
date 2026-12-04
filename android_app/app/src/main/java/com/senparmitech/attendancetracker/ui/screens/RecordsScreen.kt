package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.RecordDate
import com.senparmitech.attendancetracker.data.api.models.RecordRow
import com.senparmitech.attendancetracker.data.api.models.RecordsResponse
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.components.AttendanceCodeBadge
import com.senparmitech.attendancetracker.ui.components.ChipRow
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

private enum class RecordsViewMode { GRID, CARDS }

@Composable
fun RecordsScreen(
    initialSubject: String? = null,
    initialSection: String? = null,
    isTabRoot: Boolean = false,
    onNavigateBack: () -> Unit
) {
    val repository = AttendanceApp.instance.repository
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()

    var subject by remember { mutableStateOf(initialSubject ?: "") }
    var section by remember { mutableStateOf(initialSection ?: "") }
    var recordsData by remember { mutableStateOf<RecordsResponse?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var viewMode by remember { mutableStateOf(RecordsViewMode.GRID) }
    var onlyLowRate by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    fun loadRecords(targetSub: String = subject, targetSec: String = section) {
        isLoading = true
        errorMessage = null
        scope.launch {
            val res = repository.getRecords(targetSub, targetSec.ifBlank { null })
            isLoading = false
            if (res.isSuccess) {
                val body = res.getOrNull()
                recordsData = body
                if (body != null) {
                    subject = body.subject
                    section = body.section
                }
            } else {
                errorMessage = res.exceptionOrNull()?.message ?: "Failed to load records."
            }
        }
    }

    LaunchedEffect(Unit) {
        loadRecords(subject, section)
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Attendance Records",
                subtitle = if (subject.isNotBlank()) "$subject · $section" else "Class Attendance Sheet",
                showBrandCrest = isTabRoot,
                actions = {
                    IconButton(onClick = { loadRecords() }, modifier = Modifier.size(44.dp)) {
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
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = errorMessage!!, color = colors.absentFg, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { loadRecords() },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                        shape = RoundedCornerShape(ControlRadius)
                    ) {
                        Text("Retry", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            val data = recordsData ?: return@Scaffold
            val lowCount = data.rows.count { it.rate != null && it.rate < 0.80 }
            val filteredRows = data.rows.filter { r ->
                val matchesSearch = searchQuery.isBlank() ||
                    r.name.contains(searchQuery, ignoreCase = true) ||
                    (r.student_no ?: "").contains(searchQuery, ignoreCase = true)
                val matchesLow = !onlyLowRate || (r.rate != null && r.rate < 0.80)
                matchesSearch && matchesLow
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Subject & Section Filter Bar (works for Teacher, Monitor, and Student)
                if (isTabRoot && (data.subjects.size > 1 || data.sections.size > 1)) {
                    Surface(color = colors.surface, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (data.subjects.size > 1) {
                                ChipRow(data.subjects, subject) { pickedSub ->
                                    subject = pickedSub
                                    section = ""
                                    loadRecords(pickedSub, "")
                                }
                            }
                            if (data.sections.size > 1) {
                                ChipRow(data.sections, section) { pickedSec ->
                                    section = pickedSec
                                    loadRecords(subject, pickedSec)
                                }
                            }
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
                                text = "Archived Subject · Historical records (Read-Only)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.excusedFg
                            )
                        }
                    }
                }

                // Summary Strip + View Mode Toggle (Sticky Sheet Grid vs Student Cards)
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface, RoundedCornerShape(PanelRadius))
                            .border(1.dp, colors.border, RoundedCornerShape(PanelRadius))
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        SummaryStat("${data.rows.size}", "Students", colors.textPrimary)
                        SummaryStat("${data.dates.size}", "Sessions", colors.textPrimary)
                        SummaryStat("${data.rows.sumOf { it.p }}", "Present", colors.presentFg)
                        SummaryStat("${data.rows.sumOf { it.x }}", "Absent", colors.absentFg)
                        SummaryStat("$lowCount", "<80% Rate", if (lowCount > 0) colors.absentFg else colors.textMuted)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Filter student...", fontSize = 12.5.sp, color = colors.textMuted) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp)) },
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
                            modifier = Modifier.weight(1f)
                        )

                        // <80% quick filter toggle
                        Box(
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(ControlRadius))
                                .background(if (onlyLowRate) colors.absentBg else colors.surface)
                                .border(
                                    1.dp,
                                    if (onlyLowRate) colors.absentFg else colors.border,
                                    RoundedCornerShape(ControlRadius)
                                )
                                .clickable { onlyLowRate = !onlyLowRate }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "<80%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (onlyLowRate) colors.absentFg else colors.textSecondary
                            )
                        }

                        // Sheet Grid vs Cards toggle
                        IconButton(
                            onClick = {
                                viewMode = if (viewMode == RecordsViewMode.GRID) RecordsViewMode.CARDS else RecordsViewMode.GRID
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(ControlRadius))
                                .background(colors.surface)
                                .border(1.dp, colors.border, RoundedCornerShape(ControlRadius))
                        ) {
                            Icon(
                                imageVector = if (viewMode == RecordsViewMode.GRID) Icons.Default.ViewAgenda else Icons.Default.GridOn,
                                contentDescription = if (viewMode == RecordsViewMode.GRID) "Switch to cards" else "Switch to grid",
                                tint = colors.link
                            )
                        }
                    }
                }

                if (filteredRows.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (onlyLowRate) "No students below 80% attendance." else "No matching student records.",
                            color = colors.textMuted,
                            fontSize = 13.5.sp
                        )
                    }
                } else if (viewMode == RecordsViewMode.GRID) {
                    StickyRecordsGrid(
                        dates = data.dates,
                        rows = filteredRows,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(filteredRows, key = { it.row }) { row ->
                            StudentRecordCard(row = row)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(value: String, label: String, valueColor: Color) {
    val colors = AppTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.ExtraBold, color = valueColor, fontSize = 15.sp)
        Text(label, fontSize = 10.sp, color = colors.textMuted, fontWeight = FontWeight.Medium)
    }
}

/**
 * Sticky-name-column attendance matrix for phones & tablets.
 * Student Name + Rate stay pinned on the left while session dates scroll smoothly horizontally.
 */
@Composable
private fun StickyRecordsGrid(
    dates: List<RecordDate>,
    rows: List<RecordRow>,
    modifier: Modifier = Modifier
) {
    val colors = AppTheme.colors
    val hScroll = rememberScrollState()

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius),
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Sticky Table Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceSubtle)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Student",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textSecondary,
                    modifier = Modifier
                        .width(136.dp)
                        .padding(start = 12.dp, end = 6.dp)
                )
                Text(
                    text = "Rate",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textSecondary,
                    modifier = Modifier.width(52.dp)
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll)
                        .padding(end = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    dates.forEach { d ->
                        Box(
                            modifier = Modifier.width(44.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = d.label,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textMuted,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.borderStrong, thickness = 1.dp)

            // Student Matrix Rows
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(rows, key = { it.row }) { row ->
                    val pct = row.rate?.let { (it * 100).toInt() }
                    val isLow = pct != null && pct < 80

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isLow) colors.absentBg.copy(alpha = 0.28f) else Color.Transparent)
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Sticky Student Name Column
                        Column(
                            modifier = Modifier
                                .width(136.dp)
                                .padding(start = 12.dp, end = 6.dp)
                        ) {
                            Text(
                                text = row.name,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLow) colors.absentFg else colors.textPrimary,
                                maxLines = 2,
                                lineHeight = 15.sp,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!row.student_no.isNullOrBlank()) {
                                Text(
                                    text = row.student_no,
                                    fontSize = 10.sp,
                                    color = colors.textMuted,
                                    maxLines = 1
                                )
                            }
                        }

                        // Sticky Rate Column
                        Box(
                            modifier = Modifier.width(52.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (pct != null) {
                                Box(
                                    modifier = Modifier
                                        .background(
                                            if (isLow) colors.absentBg else colors.presentBg,
                                            RoundedCornerShape(6.dp)
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "$pct%",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isLow) colors.absentFg else colors.presentFg
                                    )
                                }
                            } else {
                                Text("—", fontSize = 11.sp, color = colors.textMuted)
                            }
                        }

                        // Horizontally Synced Session Marks
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(hScroll)
                                .padding(end = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            dates.indices.forEach { i ->
                                val code = row.codes.getOrNull(i).orEmpty()
                                Box(
                                    modifier = Modifier.width(44.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AttendanceCodeBadge(code = code)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                }
            }
        }
    }
}

@Composable
private fun StudentRecordCard(row: RecordRow) {
    val colors = AppTheme.colors
    val pct = row.rate?.let { (it * 100).toInt() }
    val isLow = pct != null && pct < 80

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isLow) colors.absentFg.copy(alpha = 0.45f) else colors.border
        ),
        shape = RoundedCornerShape(PanelRadius),
        modifier = Modifier.fillMaxWidth()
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
                if (pct != null) {
                    Box(
                        modifier = Modifier
                            .background(
                                if (isLow) colors.absentBg else colors.presentBg,
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (isLow) "$pct% · Low" else "$pct%",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 11.sp,
                            color = if (isLow) colors.absentFg else colors.presentFg
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("P ${row.p}", fontSize = 11.5.sp, color = colors.presentFg, fontWeight = FontWeight.Bold)
                Text("X ${row.x}", fontSize = 11.5.sp, color = colors.absentFg, fontWeight = FontWeight.Bold)
                Text("L ${row.l}", fontSize = 11.5.sp, color = colors.lateFg, fontWeight = FontWeight.Bold)
                Text("E ${row.e}", fontSize = 11.5.sp, color = colors.excusedFg, fontWeight = FontWeight.Bold)
                Text("R ${row.r}", fontSize = 11.5.sp, color = colors.recitedFg, fontWeight = FontWeight.Bold)
            }

            if (row.codes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    row.codes.forEach { code ->
                        if (code.isNotBlank()) {
                            AttendanceCodeBadge(code)
                        }
                    }
                }
            }
        }
    }
}
