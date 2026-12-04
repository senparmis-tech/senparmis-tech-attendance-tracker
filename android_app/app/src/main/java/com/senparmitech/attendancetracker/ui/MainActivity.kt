package com.senparmitech.attendancetracker.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.ui.theme.AppTheme
import com.senparmitech.attendancetracker.ui.theme.AttendanceTrackerTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val isDark by AttendanceApp.instance.sessionManager.darkThemeState.collectAsState()
            AttendanceTrackerTheme(darkTheme = isDark) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = AppTheme.colors.page
                ) {
                    AppNavigation()
                }
            }
        }
    }
}
