package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.*
import com.senparmitech.attendancetracker.ui.components.*
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun TermsScreen(onBack: () -> Unit) {
    val app = AttendanceApp.instance
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    var subjects by remember { mutableStateOf<List<SubjectItem>>(emptyList()) }
    var subject by remember { mutableStateOf("") }
    var section by remember { mutableStateOf("") }
    var data by remember { mutableStateOf<PeriodsResponse?>(null) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<PeriodItem?>(null) }

    fun load() {
        if (subject.isBlank()) { loading = false; return }
        loading = true
        scope.launch {
            val r = app.manage.periods(subject, section.ifBlank { null })
            loading = false
            if (r.isSuccess) { data = r.getOrNull(); err = null } else err = r.exceptionOrNull()?.message
        }
    }

    LaunchedEffect(Unit) {
        val r = app.repository.getSubjects()
        if (r.isSuccess) {
            subjects = r.getOrNull()?.subjects.orEmpty()
            subject = subjects.firstOrNull()?.name.orEmpty()
            section = subjects.firstOrNull()?.sections?.firstOrNull().orEmpty()
            load()
        } else {
            loading = false
            err = r.exceptionOrNull()?.message
        }
    }

    fun action(path: String, fields: Map<String, Any?>) {
        scope.launch {
            val e = app.manage.act(path, *fields.entries.map { it.key to it.value }.toTypedArray())
            if (e == null) load() else err = e
        }
    }

    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = colors.surface,
            shape = RoundedCornerShape(PanelRadius),
            title = { Text("Lock ${p.label}?", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("This closes the term as read-only and opens ${data?.next_semester} ${data?.next_term}.", color = colors.textSecondary) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                    shape = RoundedCornerShape(ControlRadius),
                    onClick = {
                        confirm = null
                        action("/api/period_lock", mapOf(
                            "subject" to subject, "section" to section,
                            "semester" to p.semester, "term" to p.term,
                            "next_semester" to data?.next_semester, "next_term" to data?.next_term
                        ))
                    }
                ) { Text("Lock term", color = Color.White, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = colors.textMuted) } }
        )
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = "Academic Terms",
                subtitle = subject.ifBlank { "Manage academic periods" },
                showBrandCrest = false
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = colors.textMuted)
                }
            }
        },
        containerColor = colors.page
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SubjectSectionPicker(subjects, subject, section) { s, c -> subject = s; section = c; load() }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary)
            err?.let { Text(it, color = colors.absentFg) }
            data?.let { d ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(d.periods) { p ->
                        Panel {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.label, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                    Text("${p.n_dates} attendance dates · ${p.n_items} grade items", color = colors.textSecondary, fontSize = 12.sp)
                                    Text(
                                        if (p.locked) "Locked ${p.locked_at.orEmpty()}" else "Current active term",
                                        color = if (p.locked) colors.textMuted else colors.brandAccent,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (!p.locked) TextButton(onClick = { confirm = p }) { Text("Lock", color = colors.link, fontWeight = FontWeight.Bold) }
                                if (p.locked && d.is_admin) TextButton(onClick = {
                                    action("/api/period_unlock", mapOf("subject" to subject, "section" to section, "period_id" to p.id))
                                }) { Text("Reopen", color = colors.link) }
                            }
                        }
                    }
                }
            }
        }
    }
}
