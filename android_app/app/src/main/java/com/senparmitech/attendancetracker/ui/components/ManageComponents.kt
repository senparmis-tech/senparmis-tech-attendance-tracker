package com.senparmitech.attendancetracker.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.senparmitech.attendancetracker.data.api.models.SubjectItem
import com.senparmitech.attendancetracker.ui.theme.*

@Composable
fun SmallLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = AppTheme.colors.textMuted,
        modifier = modifier
    )
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = AppTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surface, RoundedCornerShape(PanelRadius))
            .border(1.dp, colors.border, RoundedCornerShape(PanelRadius))
            .padding(14.dp),
        content = content
    )
}

@Composable
fun Tag(text: String, color: Color? = null) {
    val colors = AppTheme.colors
    val fg = color ?: colors.link
    Box(
        modifier = Modifier
            .background(colors.surfaceSubtle, RoundedCornerShape(6.dp))
            .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, fontSize = 11.sp, color = fg, fontWeight = FontWeight.Bold)
    }
}

/** A row of tappable choices with 44dp touch targets that scrolls sideways. */
@Composable
fun ChipRow(items: List<String>, selected: String, onSelect: (String) -> Unit) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { item ->
            val on = item.equals(selected, ignoreCase = true)
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(RoundedCornerShape(ControlRadius))
                    .background(if (on) colors.primary else colors.surface)
                    .border(1.dp, if (on) colors.primary else colors.borderStrong, RoundedCornerShape(ControlRadius))
                    .clickable { onSelect(item) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item,
                    fontSize = 12.5.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (on) colors.onPrimary else colors.textSecondary
                )
            }
        }
    }
}

/** Subject tabs with section tabs under them, like the tabs at the top of the website pages. */
@Composable
fun SubjectSectionPicker(
    subjects: List<SubjectItem>,
    subject: String,
    section: String,
    onChange: (subject: String, section: String) -> Unit
) {
    if (subjects.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChipRow(subjects.map { it.name }, subject) { name ->
            val sections = subjects.firstOrNull { it.name == name }?.sections.orEmpty()
            onChange(name, sections.firstOrNull() ?: "")
        }
        val sections = subjects.firstOrNull { it.name == subject }?.sections.orEmpty()
        if (sections.size > 1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallLabel("SECTION")
                ChipRow(sections, section) { onChange(subject, it) }
            }
        }
    }
}

@Composable
fun FormDialog(
    title: String,
    labels: List<String>,
    initial: List<String> = labels.map { "" },
    confirm: String = "Save",
    busy: Boolean = false,
    error: String? = null,
    note: String? = null,
    multiline: Set<Int> = emptySet(),
    password: Set<Int> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    val colors = AppTheme.colors
    val values = remember { mutableStateListOf<String>().also { it.addAll(initial) } }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surface,
        shape = RoundedCornerShape(PanelRadius),
        title = { Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (note != null) {
                    Text(note, color = colors.textSecondary, fontSize = 12.5.sp)
                    Spacer(Modifier.height(6.dp))
                }
                labels.forEachIndexed { i, label ->
                    OutlinedTextField(
                        value = values[i],
                        onValueChange = { values[i] = it },
                        label = { Text(label) },
                        singleLine = i !in multiline,
                        minLines = if (i in multiline) 4 else 1,
                        shape = RoundedCornerShape(ControlRadius),
                        visualTransformation = if (i in password) PasswordVisualTransformation() else VisualTransformation.None,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(error, color = colors.absentFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = { onConfirm(values.toList()) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                shape = RoundedCornerShape(ControlRadius)
            ) {
                Text(confirm, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text("Cancel", color = colors.textMuted)
            }
        }
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    busy: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val colors = AppTheme.colors
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surface,
        shape = RoundedCornerShape(PanelRadius),
        title = { Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = { Text(text, color = colors.textSecondary, fontSize = 13.sp) },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = colors.absentFg),
                shape = RoundedCornerShape(ControlRadius)
            ) {
                Text(confirm, color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text("Cancel", color = colors.textMuted)
            }
        }
    )
}

@Composable
fun CenterMessage(text: String, color: Color? = null, onRetry: (() -> Unit)? = null) {
    val colors = AppTheme.colors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, color = color ?: colors.textMuted, fontSize = 14.sp)
            if (onRetry != null) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary),
                    shape = RoundedCornerShape(ControlRadius)
                ) {
                    Text("Retry", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
