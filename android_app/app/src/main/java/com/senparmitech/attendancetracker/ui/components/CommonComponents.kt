package com.senparmitech.attendancetracker.ui.components

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.AttendanceApp
import com.senparmitech.attendancetracker.R
import com.senparmitech.attendancetracker.ui.theme.*

@Composable
fun rememberIsOnline(): State<Boolean> {
    val context = LocalContext.current
    return produceState(initialValue = checkOnlineNow(context), context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            value = true
            return@produceState
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                value = checkOnlineNow(context)
            }
            override fun onLost(network: Network) {
                value = checkOnlineNow(context)
            }
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                value = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (_: Exception) {
            value = true
        }
        awaitDispose {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {}
        }
    }
}

private fun checkOnlineNow(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }
}

@Composable
fun AcademicTopBar(
    title: String,
    subtitle: String? = "Eclaro Academy · Senparmis Tech",
    showBrandCrest: Boolean = true,
    showThemeToggle: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = AppTheme.colors
    val sessionManager = AttendanceApp.instance.sessionManager
    val isOnline by rememberIsOnline()

    Surface(
        color = colors.surface,
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showBrandCrest) {
                        Image(
                            painter = painterResource(R.drawable.app_logo_duty),
                            contentDescription = "DUTY · Eclaro Academy",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(CrestRadius))
                                .border(1.dp, colors.borderStrong, RoundedCornerShape(CrestRadius))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (!isOnline) {
                        OfflineStatusPill(isOnline = false)
                    }
                    if (showThemeToggle) {
                        IconButton(
                            onClick = { sessionManager.toggleDarkTheme() },
                            modifier = Modifier.size(44.dp)
                        ) {
                            Icon(
                                imageVector = if (colors.isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = if (colors.isDark) "Switch to light mode" else "Switch to dark mode",
                                tint = colors.textMuted,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    actions()
                }
            }
            HorizontalDivider(color = colors.border, thickness = 1.dp)
        }
    }
}

@Composable
fun OfflineStatusPill(isOnline: Boolean, hasPendingDraft: Boolean = false) {
    val colors = AppTheme.colors
    val (bg, fg, label) = when {
        !isOnline && hasPendingDraft -> Triple(colors.lateBg, colors.lateFg, "Offline · Draft saved")
        !isOnline -> Triple(colors.lateBg, colors.lateFg, "Offline")
        hasPendingDraft -> Triple(colors.excusedBg, colors.excusedFg, "Draft queued")
        else -> Triple(colors.presentBg, colors.presentFg, "Online")
    }
    Row(
        modifier = Modifier
            .background(bg, RoundedCornerShape(999.dp))
            .border(1.dp, fg.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(fg, CircleShape)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            color = fg
        )
    }
}

@Composable
fun StatMetricCard(
    label: String,
    value: String,
    subText: String,
    modifier: Modifier = Modifier,
    accentColor: Color? = null
) {
    val colors = AppTheme.colors
    val barColor = accentColor ?: colors.brandAccent

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.border),
        shape = RoundedCornerShape(PanelRadius)
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(barColor, CircleShape)
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                color = accentColor ?: colors.textPrimary,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subText,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                fontSize = 10.5.sp
            )
        }
    }
}

@Composable
fun AttendanceCodeBadge(code: String, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val (bgColor, textColor, label) = when (code.lowercase()) {
        "p" -> Triple(colors.presentBg, colors.presentFg, "P")
        "x" -> Triple(colors.absentBg, colors.absentFg, "X")
        "l" -> Triple(colors.lateBg, colors.lateFg, "L")
        "e" -> Triple(colors.excusedBg, colors.excusedFg, "E")
        "r" -> Triple(colors.recitedBg, colors.recitedFg, "R")
        else -> Triple(colors.surfaceSubtle, colors.textMuted, "—")
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 28.dp, minHeight = 24.dp)
            .background(bgColor, RoundedCornerShape(6.dp))
            .border(1.dp, textColor.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 11.sp
        )
    }
}
