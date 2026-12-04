package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.StudentLookupProfile
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun LookupScreen(
    isTabRoot: Boolean = false,
    onNavigateBack: () -> Unit
) {
    val repository = AttendanceApp.instance.repository
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StudentLookupProfile>>(emptyList()) }
    var totalMatches by remember { mutableStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }

    fun doSearch(q: String) {
        isLoading = true
        scope.launch {
            val res = repository.searchStudents(q)
            isLoading = false
            if (res.isSuccess) {
                results = res.getOrNull()?.results ?: emptyList()
                totalMatches = res.getOrNull()?.total_matches ?: 0
            }
        }
    }

    LaunchedEffect(Unit) {
        doSearch("")
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Student Lookup",
                subtitle = "Academic Profile & Guardian Contacts",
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
        containerColor = colors.page
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        doSearch(it)
                    },
                    placeholder = { Text("Search by student name or ID...", fontSize = 13.sp, color = colors.textMuted) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = colors.textMuted) },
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
            }

            Text(
                text = "FOUND $totalMatches ENROLLED STUDENTS",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )

            if (isLoading) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.primary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(results) { p ->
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
                                        Text(p.name, fontWeight = FontWeight.Bold, color = colors.textPrimary, fontSize = 15.sp)
                                        if (!p.student_no.isNullOrBlank()) {
                                            Text("ID: ${p.student_no}", fontSize = 11.5.sp, color = colors.link, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    if (p.sections.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
                                                .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                        ) {
                                            Text(p.sections.joinToString(", "), fontSize = 11.sp, color = colors.brandAccent, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                if (!p.guardian_name.isNullOrBlank() || !p.guardian_phone.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Phone, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(13.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Guardian: ${p.guardian_name.orEmpty()} ${p.guardian_phone?.takeIf { it.isNotBlank() }?.let { "($it)" }.orEmpty()}",
                                            fontSize = 12.sp,
                                            color = colors.textSecondary
                                        )
                                    }
                                }

                                if (p.subjects.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = colors.border, thickness = 1.dp)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("ENROLLMENTS & STANDING", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.textMuted)
                                    Spacer(modifier = Modifier.height(4.dp))

                                    p.subjects.forEach { s ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 3.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("${s.subject} (${s.section})", fontSize = 12.5.sp, color = colors.textSecondary)
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (s.rate != null) {
                                                    val pct = (s.rate * 100).toInt()
                                                    Text(
                                                        "Att: $pct%",
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (s.rate < 0.8) colors.absentFg else colors.presentFg
                                                    )
                                                }
                                                if (s.scale != null && s.final_pct != null) {
                                                    Text(
                                                        "%.1f%% (%s)".format(s.final_pct, s.scale),
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = colors.link
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
