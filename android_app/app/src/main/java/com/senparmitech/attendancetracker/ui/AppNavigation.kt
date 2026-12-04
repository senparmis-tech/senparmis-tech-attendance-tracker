package com.senparmitech.attendancetracker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.ui.screens.*
import com.senparmitech.attendancetracker.ui.theme.*
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

// ─── Route definitions ───────────────────────────────────────────────────────

sealed class Screen(val route: String) {
    object Login       : Screen("login")
    object Dashboard   : Screen("dashboard")
    object MarkTab     : Screen("mark_tab")
    object RecordsTab  : Screen("records_tab")
    object GradesTab   : Screen("grades_tab")
    object Subjects    : Screen("subjects")
    object Lookup      : Screen("lookup")
    object Settings    : Screen("settings")
    object Students    : Screen("manage/students")
    object Terms       : Screen("manage/terms")
    object ActivityLog : Screen("manage/activity")
    object Accounts    : Screen("manage/accounts")
    object GradeSetupPicker : Screen("manage/grade-setup")
    object GradeSetup  : Screen("manage/grade-setup/{subject}/{section}") {
        fun route(subject: String, section: String) =
            "manage/grade-setup/${URLEncoder.encode(subject, "UTF-8")}/${URLEncoder.encode(section, "UTF-8")}"
    }
    object ScoreRollCall : Screen("manage/score-roll-call/{subject}/{section}/{itemId}") {
        fun route(subject: String, section: String, itemId: Int) =
            "manage/score-roll-call/${URLEncoder.encode(subject, "UTF-8")}/${URLEncoder.encode(section, "UTF-8")}/$itemId"
    }
    object Mark        : Screen("mark/{subject}/{section}/{date}") {
        fun route(subject: String, section: String, date: String): String {
            val encS = URLEncoder.encode(subject, StandardCharsets.UTF_8.toString())
            val encSec = URLEncoder.encode(section, StandardCharsets.UTF_8.toString())
            val encD = URLEncoder.encode(date, StandardCharsets.UTF_8.toString())
            return "mark/$encS/$encSec/$encD"
        }
    }
    object Records     : Screen("records/{subject}/{section}") {
        fun route(subject: String, section: String): String {
            val encS = URLEncoder.encode(subject, StandardCharsets.UTF_8.toString())
            val encSec = URLEncoder.encode(section, StandardCharsets.UTF_8.toString())
            return "records/$encS/$encSec"
        }
    }
    object Grades      : Screen("grades/{subject}/{section}") {
        fun route(subject: String, section: String): String {
            val encS = URLEncoder.encode(subject, StandardCharsets.UTF_8.toString())
            val encSec = URLEncoder.encode(section, StandardCharsets.UTF_8.toString())
            return "grades/$encS/$encSec"
        }
    }
}

// ─── Role-filtered Bottom Navigation items (Home · Mark · Records · Grades · More) ───

data class BottomNavItem(
    val label: String,
    val icon: ImageVector,
    val screen: Screen
)

private fun bottomNavItemsForRole(role: String, isMonitor: Boolean): List<BottomNavItem> {
    if (role == "student") {
        return listOf(
            BottomNavItem("Records", Icons.Default.TableChart, Screen.RecordsTab),
            BottomNavItem("More",    Icons.Default.Menu,       Screen.Settings)
        )
    }
    if (isMonitor) {
        return listOf(
            BottomNavItem("Home",    Icons.Default.Dashboard,  Screen.Dashboard),
            BottomNavItem("Mark",    Icons.Default.FactCheck,  Screen.MarkTab),
            BottomNavItem("Records", Icons.Default.TableChart, Screen.RecordsTab),
            BottomNavItem("Lookup",  Icons.Default.Search,     Screen.Lookup),
            BottomNavItem("More",    Icons.Default.Menu,       Screen.Settings)
        )
    }
    return listOf(
        BottomNavItem("Home",    Icons.Default.Dashboard,  Screen.Dashboard),
        BottomNavItem("Mark",    Icons.Default.FactCheck,  Screen.MarkTab),
        BottomNavItem("Records", Icons.Default.TableChart, Screen.RecordsTab),
        BottomNavItem("Grades",  Icons.Default.Grade,      Screen.GradesTab),
        BottomNavItem("More",    Icons.Default.Menu,       Screen.Settings)
    )
}

// ─── Root composable ──────────────────────────────────────────────────────────

@Composable
fun AppNavigation() {
    val sessionManager = AttendanceApp.instance.sessionManager
    val navController: NavHostController = rememberNavController()
    val colors = AppTheme.colors

    val loggedIn by sessionManager.isLoggedInState.collectAsState()
    val userRole = remember(loggedIn) { sessionManager.getUserRole() }
    val isMonitor = remember(loggedIn) { sessionManager.isMonitor() }

    val homeRoute = if (userRole == "student") Screen.RecordsTab.route else Screen.Dashboard.route
    val startDest = if (sessionManager.isLoggedIn()) homeRoute else Screen.Login.route

    val navItems = remember(userRole, isMonitor) { bottomNavItemsForRole(userRole, isMonitor) }
    val bottomRoutes = remember(navItems) { navItems.map { it.screen.route }.toSet() }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = loggedIn && currentRoute in bottomRoutes

    LaunchedEffect(loggedIn) {
        if (!loggedIn && navController.currentDestination?.route != Screen.Login.route) {
            navController.navigate(Screen.Login.route) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    Scaffold(
        containerColor = colors.page,
        bottomBar = {
            if (showBottomBar) {
                BottomNavigationBar(navController = navController, items = navItems)
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDest,
            modifier = Modifier.padding(innerPadding)
        ) {
            // ── Login ─────────────────────────────────────────────────────────
            composable(Screen.Login.route) {
                LoginScreen(
                    onLoginSuccess = {
                        val roleNow = sessionManager.getUserRole()
                        val target = if (roleNow == "student") Screen.RecordsTab.route else Screen.Dashboard.route
                        navController.navigate(target) {
                            popUpTo(Screen.Login.route) { inclusive = true }
                        }
                    },
                    onNavigateToSettings = {
                        navController.navigate(Screen.Settings.route)
                    }
                )
            }

            // ── Dashboard (Home) ──────────────────────────────────────────────
            composable(Screen.Dashboard.route) {
                DashboardScreen(
                    onNavigateToMark = { subject, section, date ->
                        navController.navigate(Screen.Mark.route(subject, section, date))
                    },
                    onNavigateToRecords = { subject, section ->
                        navController.navigate(Screen.Records.route(subject, section))
                    },
                    onNavigateToGrades = { subject, section ->
                        navController.navigate(Screen.Grades.route(subject, section))
                    }
                )
            }

            // ── Bottom-tab Mark Attendance ────────────────────────────────────
            composable(Screen.MarkTab.route) {
                MarkAttendanceScreen(
                    initialSubject = null,
                    initialSection = null,
                    initialDate = null,
                    isTabRoot = true,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Bottom-tab Records ────────────────────────────────────────────
            composable(Screen.RecordsTab.route) {
                RecordsScreen(
                    initialSubject = null,
                    initialSection = null,
                    isTabRoot = true,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Bottom-tab Grades ─────────────────────────────────────────────
            composable(Screen.GradesTab.route) {
                GradebookScreen(
                    initialSubject = null,
                    initialSection = null,
                    isTabRoot = true,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Subjects ──────────────────────────────────────────────────────
            composable(Screen.Subjects.route) {
                SubjectsScreen(
                    onNavigateToMark = { subject, section, date ->
                        navController.navigate(Screen.Mark.route(subject, section, date))
                    },
                    onNavigateToRecords = { subject, section ->
                        navController.navigate(Screen.Records.route(subject, section))
                    },
                    onNavigateToGrades = { subject, section ->
                        navController.navigate(Screen.Grades.route(subject, section))
                    },
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Lookup ────────────────────────────────────────────────────────
            composable(Screen.Lookup.route) {
                LookupScreen(
                    isTabRoot = isMonitor,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── More / Settings ───────────────────────────────────────────────
            composable(Screen.Settings.route) {
                SettingsScreen(
                    isTabRoot = loggedIn,
                    onNavigateBack = { navController.popBackStack() },
                    onNavigateSubjects = { navController.navigate(Screen.Subjects.route) },
                    onNavigateLookup = { navController.navigate(Screen.Lookup.route) },
                    onManageStudents = { navController.navigate(Screen.Students.route) },
                    onManageTerms = { navController.navigate(Screen.Terms.route) },
                    onManageActivity = { navController.navigate(Screen.ActivityLog.route) },
                    onManageAccounts = { navController.navigate(Screen.Accounts.route) },
                    onManageGrades = { navController.navigate(Screen.GradeSetupPicker.route) },
                    onLogout = {
                        navController.navigate(Screen.Login.route) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                )
            }

            composable(Screen.Students.route) {
                StudentsScreen(onNavigateBack = { navController.popBackStack() })
            }
            composable(Screen.Terms.route) {
                TermsScreen(onBack = { navController.popBackStack() })
            }
            composable(Screen.ActivityLog.route) {
                ActivityLogScreen(onBack = { navController.popBackStack() })
            }
            composable(Screen.Accounts.route) {
                AccountsScreen(onBack = { navController.popBackStack() })
            }
            composable(Screen.GradeSetupPicker.route) {
                GradeSetupPickerScreen(
                    onBack = { navController.popBackStack() },
                    onPick = { s, sec -> navController.navigate(Screen.GradeSetup.route(s, sec)) }
                )
            }
            composable(
                Screen.GradeSetup.route,
                arguments = listOf(
                    navArgument("subject") { type = NavType.StringType },
                    navArgument("section") { type = NavType.StringType }
                )
            ) { entry ->
                val s = URLDecoder.decode(entry.arguments?.getString("subject") ?: "", "UTF-8")
                val sec = URLDecoder.decode(entry.arguments?.getString("section") ?: "", "UTF-8")
                GradeSetupScreen(
                    subject = s,
                    section = sec,
                    onNavigateBack = { navController.popBackStack() },
                    onRollCall = { id -> navController.navigate(Screen.ScoreRollCall.route(s, sec, id)) }
                )
            }
            composable(
                Screen.ScoreRollCall.route,
                arguments = listOf(
                    navArgument("subject") { type = NavType.StringType },
                    navArgument("section") { type = NavType.StringType },
                    navArgument("itemId") { type = NavType.IntType }
                )
            ) { entry ->
                val s = URLDecoder.decode(entry.arguments?.getString("subject") ?: "", "UTF-8")
                val sec = URLDecoder.decode(entry.arguments?.getString("section") ?: "", "UTF-8")
                ScoreRollCallScreen(
                    subject = s,
                    section = sec,
                    itemId = entry.arguments?.getInt("itemId") ?: 0,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Drilled-in Mark Attendance ────────────────────────────────────
            composable(
                route = Screen.Mark.route,
                arguments = listOf(
                    navArgument("subject") { type = NavType.StringType },
                    navArgument("section") { type = NavType.StringType },
                    navArgument("date")    { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val subject = URLDecoder.decode(backStackEntry.arguments?.getString("subject") ?: "", "UTF-8")
                val section = URLDecoder.decode(backStackEntry.arguments?.getString("section") ?: "", "UTF-8")
                val date    = URLDecoder.decode(backStackEntry.arguments?.getString("date") ?: "", "UTF-8")
                MarkAttendanceScreen(
                    initialSubject = subject,
                    initialSection = section,
                    initialDate = date,
                    isTabRoot = false,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Drilled-in Records ────────────────────────────────────────────
            composable(
                route = Screen.Records.route,
                arguments = listOf(
                    navArgument("subject") { type = NavType.StringType },
                    navArgument("section") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val subject = URLDecoder.decode(backStackEntry.arguments?.getString("subject") ?: "", "UTF-8")
                val section = URLDecoder.decode(backStackEntry.arguments?.getString("section") ?: "", "UTF-8")
                RecordsScreen(
                    initialSubject = subject,
                    initialSection = section,
                    isTabRoot = false,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            // ── Drilled-in Gradebook ──────────────────────────────────────────
            composable(
                route = Screen.Grades.route,
                arguments = listOf(
                    navArgument("subject") { type = NavType.StringType },
                    navArgument("section") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val subject = URLDecoder.decode(backStackEntry.arguments?.getString("subject") ?: "", "UTF-8")
                val section = URLDecoder.decode(backStackEntry.arguments?.getString("section") ?: "", "UTF-8")
                GradebookScreen(
                    initialSubject = subject,
                    initialSection = section,
                    isTabRoot = false,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
        }
    }
}

// ─── Bottom Navigation Bar ────────────────────────────────────────────────────

@Composable
fun BottomNavigationBar(navController: NavHostController, items: List<BottomNavItem>) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val colors = AppTheme.colors

    Column {
        HorizontalDivider(color = colors.border, thickness = 1.dp)
        NavigationBar(
            containerColor = colors.surface,
            contentColor = colors.textMuted,
            tonalElevation = 0.dp
        ) {
            items.forEach { item ->
                val selected = currentDestination?.hierarchy?.any { it.route == item.screen.route } == true
                NavigationBarItem(
                    selected = selected,
                    onClick = {
                        if (!selected) {
                            navController.navigate(item.screen.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    icon = {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (selected) colors.link else colors.textMuted
                        )
                    },
                    label = {
                        Text(
                            text = item.label,
                            fontSize = 10.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) colors.link else colors.textMuted
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.link,
                        selectedTextColor = colors.link,
                        unselectedIconColor = colors.textMuted,
                        unselectedTextColor = colors.textMuted,
                        indicatorColor = colors.surfaceSubtle
                    )
                )
            }
        }
    }
}
