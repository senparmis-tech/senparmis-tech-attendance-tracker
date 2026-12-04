package com.senparmitech.attendancetracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.R
import com.senparmitech.attendancetracker.data.api.ApiClient
import com.senparmitech.attendancetracker.data.api.SessionManager
import com.senparmitech.attendancetracker.ui.components.AcademicTopBar
import com.senparmitech.attendancetracker.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    isTabRoot: Boolean = false,
    onNavigateBack: () -> Unit,
    onNavigateSubjects: () -> Unit = {},
    onNavigateLookup: () -> Unit = {},
    onManageStudents: () -> Unit,
    onManageTerms: () -> Unit,
    onManageActivity: () -> Unit,
    onManageAccounts: () -> Unit,
    onManageGrades: () -> Unit,
    onLogout: () -> Unit
) {
    val sessionManager = AttendanceApp.instance.sessionManager
    val repository = AttendanceApp.instance.repository
    val colors = AppTheme.colors
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val isLoggedIn = sessionManager.isLoggedIn()
    val storedRole = sessionManager.getUserRole()
    val isMonitor = sessionManager.isMonitor()
    val isDark by sessionManager.darkThemeState.collectAsState()

    var serverUrl by remember { mutableStateOf(sessionManager.getServerUrl()) }
    var urlSaved by remember { mutableStateOf(false) }
    var urlError by remember { mutableStateOf<String?>(null) }

    var userProfile by remember { mutableStateOf<String?>(sessionManager.getDisplayName().ifBlank { null }) }
    var userRoleLabel by remember { mutableStateOf<String?>(null) }

    var logoutDialogOpen by remember { mutableStateOf(false) }
    var isLoggingOut by remember { mutableStateOf(false) }

    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) return@LaunchedEffect
        val profile = repository.getMe()
        if (profile.isSuccess) {
            val p = profile.getOrNull()
            userProfile = p?.display_name ?: sessionManager.getDisplayName().ifBlank { "Student" }
            userRoleLabel = when {
                p?.is_admin == true -> "Administrator"
                p?.is_monitor == true -> "Section Monitor${p.monitor_section_name?.let { " · $it" } ?: ""}"
                p?.role == "student" -> "Student (Read-Only)"
                else -> "Faculty Teacher"
            }
        }
    }

    if (logoutDialogOpen) {
        AlertDialog(
            onDismissRequest = { logoutDialogOpen = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(PanelRadius),
            title = { Text("Sign Out", color = colors.textPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("Are you sure you want to sign out of this device?", color = colors.textSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        logoutDialogOpen = false
                        isLoggingOut = true
                        scope.launch {
                            repository.logout()
                            sessionManager.clearSession()
                            onLogout()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.absentFg),
                    shape = RoundedCornerShape(ControlRadius),
                    enabled = !isLoggingOut
                ) {
                    Text("Sign Out", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { logoutDialogOpen = false }) {
                    Text("Cancel", color = colors.textMuted)
                }
            }
        )
    }

    Scaffold(
        topBar = {
            AcademicTopBar(
                title = if (isTabRoot) "More & Workspace" else "Server & Settings",
                subtitle = "Eclaro Academy · Senparmis Tech",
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isLoggedIn) {
                // Account Card with DUTY Crest
                Card(
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                    shape = RoundedCornerShape(PanelRadius),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.app_logo_duty),
                            contentDescription = "DUTY Crest",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(CrestRadius))
                                .border(1.dp, colors.borderStrong, RoundedCornerShape(CrestRadius))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = userProfile ?: "Signed in",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = userRoleLabel ?: storedRole.replaceFirstChar { it.uppercase() },
                                fontSize = 12.sp,
                                color = colors.brandAccent,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Eclaro Academy · Soaring Eagles",
                                fontSize = 11.sp,
                                color = colors.textMuted
                            )
                        }
                    }
                }

                // Role-filtered Workspace Tools (Hidden for Read-Only Students)
                if (storedRole == "teacher") {
                    SectionHeader(icon = Icons.Default.Apps, title = "ACADEMIC TOOLS")

                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                        shape = RoundedCornerShape(PanelRadius),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            MenuTile(
                                icon = Icons.Default.MenuBook,
                                title = "Subjects & Archive",
                                subtitle = "Browse active courses and archived terms",
                                onClick = onNavigateSubjects
                            )
                            HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                            MenuTile(
                                icon = Icons.Default.Search,
                                title = "Student Lookup",
                                subtitle = "Search profiles, guardian contacts, and standing",
                                onClick = onNavigateLookup
                            )
                            HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                            MenuTile(
                                icon = Icons.Default.Groups,
                                title = "Students & Roster",
                                subtitle = if (isMonitor) "View and update section roster" else "Manage subjects, sections, and student profiles",
                                onClick = onManageStudents
                            )
                            if (!isMonitor) {
                                HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                                MenuTile(
                                    icon = Icons.Default.Tune,
                                    title = "Grade Setup & Score Roll Call",
                                    subtitle = "Configure category weights, exams, quizzes, and activities",
                                    onClick = onManageGrades
                                )
                                HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                                MenuTile(
                                    icon = Icons.Default.EventNote,
                                    title = "Academic Terms",
                                    subtitle = "Lock completed terms or inspect past periods",
                                    onClick = onManageTerms
                                )
                                HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                                MenuTile(
                                    icon = Icons.Default.AdminPanelSettings,
                                    title = "Accounts & Access",
                                    subtitle = "Change password or manage faculty accounts",
                                    onClick = onManageAccounts
                                )
                            }
                            HorizontalDivider(color = colors.border, thickness = 0.7.dp)
                            MenuTile(
                                icon = Icons.Default.History,
                                title = "Activity Audit Log",
                                subtitle = "Recent attendance saves and account events",
                                onClick = onManageActivity
                            )
                        }
                    }
                }
            }

            // Appearance Card (Light / Dark Mode)
            SectionHeader(icon = Icons.Default.Palette, title = "APPEARANCE")

            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(PanelRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isDark) "Dark Navy Theme" else "Light Institutional Theme",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Switch between Eclaro dark (#08111F) and light (#F4F7FB) surfaces",
                            fontSize = 11.5.sp,
                            color = colors.textMuted
                        )
                    }
                    Switch(
                        checked = isDark,
                        onCheckedChange = { sessionManager.setDarkTheme(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = colors.primary
                        )
                    )
                }
            }

            // Server Configuration
            SectionHeader(icon = Icons.Default.Dns, title = "SERVER CONNECTION")

            Card(
                colors = CardDefaults.cardColors(containerColor = colors.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(PanelRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Flask Backend URL",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Use your PC's Wi-Fi IP (e.g. http://192.168.1.x:5000) when testing on your phone on the same Wi-Fi, or your PythonAnywhere URL.",
                        fontSize = 11.5.sp,
                        color = colors.textMuted
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = {
                            serverUrl = it
                            urlSaved = false
                            urlError = null
                        },
                        label = { Text("Server URL") },
                        placeholder = { Text("https://tevtev.pythonanywhere.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(ControlRadius),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        modifier = Modifier.fillMaxWidth(),
                        isError = urlError != null,
                        supportingText = urlError?.let { { Text(it, color = colors.absentFg, fontSize = 11.sp) } }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val trimmed = serverUrl.trim()
                                if (trimmed.isEmpty()) {
                                    urlError = "URL cannot be empty."
                                    return@Button
                                }
                                sessionManager.setServerUrl(trimmed)
                                serverUrl = sessionManager.getServerUrl()
                                ApiClient.resetClient()
                                urlSaved = true
                                urlError = null
                                focusManager.clearFocus()
                            },
                            shape = RoundedCornerShape(ControlRadius),
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                        ) {
                            Icon(
                                if (urlSaved) Icons.Default.Check else Icons.Default.Save,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (urlSaved) "Saved!" else "Save URL",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val defaultUrl = SessionManager.DEFAULT_URL
                                serverUrl = defaultUrl
                                sessionManager.setServerUrl(defaultUrl)
                                ApiClient.resetClient()
                                urlSaved = true
                                urlError = null
                            },
                            shape = RoundedCornerShape(ControlRadius),
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier.heightIn(min = 44.dp)
                        ) {
                            Text("Cloud Default", color = colors.textSecondary, fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // One-tap presets for quick testing
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PresetChip("Emulator (10.0.2.2)") {
                            serverUrl = "http://10.0.2.2:5000"
                            urlSaved = false
                        }
                        PresetChip("LAN Wi-Fi template") {
                            serverUrl = "http://192.168.1.100:5000"
                            urlSaved = false
                        }
                    }
                }
            }

            if (isLoggedIn) {
                Button(
                    onClick = { logoutDialogOpen = true },
                    shape = RoundedCornerShape(ControlRadius),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.absentBg),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.absentFg.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Logout, contentDescription = null, tint = colors.absentFg, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sign Out", color = colors.absentFg, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun MenuTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(colors.surfaceSubtle, RoundedCornerShape(9.dp))
                .border(1.dp, colors.border, RoundedCornerShape(9.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = colors.link, modifier = Modifier.size(18.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = colors.textPrimary)
            Text(subtitle, fontSize = 11.5.sp, color = colors.textMuted)
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PresetChip(label: String, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceSubtle)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, fontSize = 11.sp, color = colors.link, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    val colors = AppTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp
        )
    }
}
