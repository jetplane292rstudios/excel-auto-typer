package com.exceltyper.autotyper.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.exceltyper.autotyper.util.AccessibilityUtils

private val XLSX_MIME_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel",
    "application/octet-stream"
)

private val StatusGreen = Color(0xFF4CD964)
private val StatusAmber = Color(0xFFFFC107)

@Composable
fun MainScreen(viewModel: MainViewModel = viewModel()) {
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshAccessibility() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onFilePicked(uri)
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) {
                Text(
                    "Excel Auto Typer",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Types spreadsheet cells into any focused text field.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!ui.session.accessibilityEnabled) {
                AccessibilityCard(onOpenSettings = { AccessibilityUtils.openSettings(context) })
            }

            FileCard(
                fileName = ui.session.fileName,
                rowCountHint = ui.session.rowCountHint,
                loading = ui.session.isLoadingFile,
                onSelect = { picker.launch(XLSX_MIME_TYPES) }
            )

            SettingsCard(ui.form, viewModel)

            StatusCard(ui)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = viewModel::onStart,
                    enabled = !ui.session.armed && !ui.session.isLoadingFile,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Start Service", style = MaterialTheme.typography.titleMedium)
                }
                FilledTonalButton(
                    onClick = viewModel::onStop,
                    enabled = ui.session.armed,
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp)
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Stop Service", style = MaterialTheme.typography.titleMedium)
                }
            }

            HelpCard()
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun AccessibilityCard(onOpenSettings: () -> Unit) {
    SectionCard(title = "Accessibility service required", containerColor = MaterialTheme.colorScheme.errorContainer) {
        Text(
            "Turn on “Excel Auto Typer” in Accessibility settings so the app can type into other apps and " +
                "receive your USB keyboard shortcuts. On Android 13+ you may first need to allow restricted " +
                "settings: App info → ⋮ → Allow restricted settings.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
        OutlinedButton(
            onClick = onOpenSettings,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Text("Open Accessibility settings", color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
private fun FileCard(fileName: String?, rowCountHint: Int?, loading: Boolean, onSelect: () -> Unit) {
    SectionCard("Spreadsheet") {
        Button(
            onClick = onSelect,
            enabled = !loading,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Text("Select XLSX file", style = MaterialTheme.typography.titleMedium)
        }
        if (loading) {
            LinearProgressIndicator(modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape))
        }
        Text(
            text = fileName ?: "No file selected",
            style = MaterialTheme.typography.bodyLarge,
            color = if (fileName == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (fileName != null && rowCountHint != null) {
            Text(
                "Rows: up to $rowCountHint (first worksheet)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsCard(form: FormState, vm: MainViewModel) {
    SectionCard("Typing settings") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.startRow,
                onValueChange = vm::onStartRowChange,
                label = { Text("Starting row") },
                singleLine = true,
                isError = form.startRowValue == null,
                supportingText = { if (form.startRowValue == null) Text("1 – 1048576") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = form.startColumn,
                onValueChange = vm::onStartColumnChange,
                label = { Text("Starting column") },
                singleLine = true,
                isError = form.startColumnIndex == null,
                supportingText = { if (form.startColumnIndex == null) Text("A – XFD") },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.wpm,
                onValueChange = vm::onWpmChange,
                label = { Text("Speed (WPM)") },
                singleLine = true,
                isError = form.wpmValue == null,
                supportingText = { if (form.wpmValue == null) Text("1 – 500") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = form.tabDelayMs,
                onValueChange = vm::onTabDelayChange,
                label = { Text("Delay before auto-TAB (ms)") },
                singleLine = true,
                isError = form.tabDelayValue == null,
                supportingText = { if (form.tabDelayValue == null) Text("0 – 10000") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun StatusCard(ui: MainUiState) {
    val s = ui.session
    val colors = MaterialTheme.colorScheme
    val (statusText, statusColor) = when {
        !s.armed -> "Stopped" to colors.outline
        s.typing -> "Typing…" to colors.primary
        !s.keyboardConnected -> "Running · no USB keyboard" to StatusAmber
        else -> "Running · waiting for hotkey" to StatusGreen
    }

    SectionCard("Status") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(Modifier.width(10.dp))
            Text(statusText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }

        InfoRow("Current row", if (s.currentRow > 0) s.currentRow.toString() else "—")
        InfoRow("Current column", s.currentColumn.ifEmpty { "—" })
        InfoRow("Imported file", s.fileName ?: "—")
        InfoRow(
            "USB keyboard",
            if (s.keyboardConnected) "Connected" else "Not detected"
        )

        if (s.typing && s.totalChars > 0) {
            Text(
                "Typing ${s.typedChars} / ${s.totalChars} characters",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            LinearProgressIndicator(
                progress = { s.typedChars.toFloat() / s.totalChars },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
            )
        }

        val total = s.rowCountHint
        if (s.armed && total != null && total > 0 && s.currentRow > 0) {
            Text(
                "Sheet progress: row ${s.currentRow} of ~$total",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            LinearProgressIndicator(
                progress = { (s.currentRow.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
            )
        }

        s.message?.let { msg ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (msg.isError) colors.errorContainer else colors.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    msg.text,
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (msg.isError) colors.onErrorContainer else colors.onSurface
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun HelpCard() {
    SectionCard("USB keyboard hotkeys") {
        Text(
            "1. Select a workbook and press Start Service.\n" +
                "2. In any app, click the first field to fill.\n" +
                "3. CTRL+1 types the current cell, then automatically TABs and types every column up to the last filled column.\n" +
                "4. When the row is finished the phone beeps continuously until you press CTRL+1 (redo row) or CTRL+2.\n" +
                "5. CTRL+2 jumps to the next row and fills it the same way, then beeps again.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
