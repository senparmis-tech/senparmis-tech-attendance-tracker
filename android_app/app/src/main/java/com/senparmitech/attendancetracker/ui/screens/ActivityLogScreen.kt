package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.data.api.models.LogEntry
import com.senparmitech.attendancetracker.ui.components.*
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun ActivityLogScreen(onBack: () -> Unit) {
    val app = AttendanceApp.instance
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<LogEntry>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() {
        loading = true
        scope.launch {
            val r = app.manage.log()
            loading = false
            if (r.isSuccess) {
                entries = r.getOrNull()?.entries.orEmpty()
                error = null
            } else error = r.exceptionOrNull()?.message
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            AcademicTopBar(title = "Activity Log", subtitle = "Recent changes & audit trail", showBrandCrest = false) {
                IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = colors.textMuted)
                }
            }
        },
        containerColor = colors.page
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${entries.size} entries", color = colors.textMuted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = ::load) { Text("Refresh", color = colors.link, fontWeight = FontWeight.Bold) }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.primary)
            error?.let { Text(it, color = colors.absentFg) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries) { e ->
                    Panel {
                        Text(e.action, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        val meta = listOf(e.subject, e.whenText).filter { it.isNotBlank() }.joinToString(" · ")
                        if (meta.isNotBlank()) Text(meta, color = colors.link, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        if (e.detail.isNotBlank()) Text(e.detail, color = colors.textSecondary, fontSize = 12.5.sp, modifier = Modifier.padding(top = 2.dp))
                        if (e.who.isNotBlank()) Text("By ${e.who}", color = colors.textMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}
