package com.jodx.videomusic.ui.report
import com.jodx.videomusic.ui.components.GlassTopScaffold
import com.jodx.videomusic.ui.theme.liquidGlass
import com.jodx.videomusic.ui.components.DismissibleSnackbarHost
import androidx.compose.ui.res.stringResource
import com.jodx.videomusic.R

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Troubleshoot
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jodx.videomusic.BuildConfig
import com.jodx.videomusic.data.CrashReporter
import com.jodx.videomusic.data.DiagnosticsCollector
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.ui.settings.SettingsCard
import com.jodx.videomusic.ui.settings.SettingsDivider
import com.jodx.videomusic.ui.settings.SettingsSection
import com.jodx.videomusic.ui.settings.SettingsToggleRow
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.launch

/**
 * The bug reporter: one screen that builds the whole report in front of the
 * user, shows exactly what will be copied, and hands it off to wherever they
 * want to take it.
 *
 * Nothing leaves the device by itself. Every section has a visible switch,
 * the preview below is byte-for-byte what lands on the clipboard, and the
 * three actions all copy first and only then open email or GitHub - so the
 * report survives even when neither app is installed or the paste fails.
 */
private const val BUG_EMAIL = "sauravbhowmik734@gmail.com"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReportBugScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { ThemePreferences(context) }

    val diagnostics = remember { DiagnosticsCollector.collect(context) }
    val logEntries = remember { KLog.snapshot() }
    val crashText = remember { CrashReporter.readPendingCrash(context) }

    var description by remember { mutableStateOf("") }
    var includeDiagnostics by remember { mutableStateOf(true) }
    var includeCrash by remember { mutableStateOf(crashText != null) }
    var logFilter by remember {
        mutableStateOf(
            if (prefs.getReportVerboseLogs()) LogLevelFilter.ALL else LogLevelFilter.WARNINGS
        )
    }
    // The crash file is deleted the moment its content has been copied into a
    // report - reporting it twice would read as two crashes.
    var crashConsumed by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun filteredEntries(): List<KLog.Entry> = logEntries.filter { entry ->
        when (logFilter) {
            LogLevelFilter.ERRORS -> entry.level == KLog.Level.ERROR
            LogLevelFilter.WARNINGS -> entry.level != KLog.Level.DEBUG
            LogLevelFilter.ALL -> true
        }
    }

    fun buildReport(): String = buildString {
        appendLine("JODX bug report")
        appendLine()
        appendLine("What happened:")
        appendLine(description.ifBlank { "(not described)" })
        if (includeDiagnostics) {
            appendLine()
            append(diagnostics.trimEnd())
            appendLine()
        }
        if (includeCrash && crashText != null && !crashConsumed) {
            appendLine()
            appendLine("[Last crash]")
            append(crashText.trimEnd())
            appendLine()
        }
        appendLine()
        append(KLog.render(filteredEntries(), header = "[Recent logs (${filteredEntries().size})]"))
    }

    fun copyAnd(reportText: String, then: (() -> Unit)? = null) {
        val clipboard =
            context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("JODX bug report", reportText))
        if (includeCrash && crashText != null && !crashConsumed) {
            CrashReporter.clearPendingCrash(context)
            crashConsumed = true
        }
        then?.invoke()
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.rb_copied))
        }
    }

    GlassTopScaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { DismissibleSnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.sp_report_bug), fontWeight = FontWeight.Bold)
                        Text(
                            text = "${logEntries.size} log lines recorded this session",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = androidx.compose.ui.graphics.Color.Transparent),
    modifier = Modifier.liquidGlass(androidx.compose.ui.graphics.RectangleShape, 0.8f)
)
        }
    ) { scaffoldPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                // A form reads best at a phone-ish measure; on a tablet or a
                // desktop window it is centred rather than stretched until the
                // text field is a metre wide.
                .align(Alignment.TopCenter)
                .widthIn(max = 760.dp)
                .fillMaxHeight(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = scaffoldPadding.calculateTopPadding() + 8.dp, bottom = scaffoldPadding.calculateBottomPadding() + 48.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "description") {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    modifier = (Modifier.fillMaxWidth()).liquidGlass(RoundedCornerShape(16.dp), 0.8f),
                    label = { Text(stringResource(R.string.rb_what_happened)) },
                    placeholder = { Text(stringResource(R.string.rb_placeholder)) },
                    minLines = 3,
                    shape = RoundedCornerShape(16.dp)
                )
            }

            if (crashText != null) {
                item(key = "crash") {
                    SettingsSection(title = stringResource(R.string.rb_last_crash)) {
                        SettingsCard {
                            SettingsToggleRow(
                                icon = Icons.Rounded.BugReport,
                                title = stringResource(R.string.rb_attach_crash),
                                subtitle = crashPreviewLine(crashText),
                                enabled = includeCrash,
                                onToggle = { includeCrash = it }
                            )
                            if (includeCrash && !crashConsumed) {
                                SettingsDivider()
                                MonospaceBlock(text = crashText.lines().take(12).joinToString("\n"))
                            }
                        }
                    }
                }
            }

            item(key = "diagnostics") {
                SettingsSection(title = stringResource(R.string.rb_device_info)) {
                    SettingsCard {
                        SettingsToggleRow(
                            icon = Icons.Rounded.Troubleshoot,
                            title = stringResource(R.string.rb_attach_device),
                            subtitle = stringResource(R.string.rb_attach_device_sub),
                            enabled = includeDiagnostics,
                            onToggle = { includeDiagnostics = it }
                        )
                        if (includeDiagnostics) {
                            SettingsDivider()
                            MonospaceBlock(text = diagnostics.trimEnd())
                        }
                    }
                }
            }

            item(key = "log-level") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.rb_log_detail),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(
                            ButtonGroupDefaults.ConnectedSpaceBetween
                        )
                    ) {
                        LogLevelFilter.entries.forEachIndexed { index, filter ->
                            val selected = logFilter == filter
                            ToggleButton(
                                checked = selected,
                                onCheckedChange = {
                                    logFilter = filter
                                    prefs.setReportVerboseLogs(filter == LogLevelFilter.ALL)
                                },
                                modifier = (Modifier.weight(1f)).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f),
                                shapes = when (index) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    LogLevelFilter.entries.lastIndex ->
                                        ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                },
                                colors = ToggleButtonDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                                    checkedContainerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    checkedContentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Text(
                                    text = when (filter) {
                                        LogLevelFilter.ERRORS -> stringResource(R.string.rb_errors)
                                        LogLevelFilter.WARNINGS -> stringResource(R.string.rb_warnings)
                                        LogLevelFilter.ALL -> stringResource(R.string.rb_everything)
                                    },
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            item(key = "logs") {
                val filtered = filteredEntries()
                SettingsSection(title = stringResource(R.string.rb_recent_logs)) {
                    SettingsCard {
                        if (filtered.isEmpty()) {
                            Text(
                                text = if (logEntries.isEmpty()) {
                                    stringResource(R.string.rb_nothing_logged)
                                } else {
                                    stringResource(R.string.rb_no_entries)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        } else {
                            MonospaceBlock(
                                text = KLog.render(filtered, header = "").trimEnd(),
                                modifier = Modifier.height(240.dp),
                                newestFirst = false
                            )
                        }
                    }
                }
            }

            item(key = "preview") {
                SettingsSection(title = stringResource(R.string.rb_preview)) {
                    SettingsCard {
                        Text(
                            text = stringResource(R.string.rb_preview_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                        MonospaceBlock(
                            text = buildReport(),
                            modifier = Modifier.height(200.dp)
                        )
                    }
                }
            }

            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val report = buildReport()
                    Button(
                        onClick = { copyAnd(report) },
                        modifier = (Modifier.fillMaxWidth()).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.rb_copy_report))
                    }
                    FilledTonalButton(
                        onClick = {
                            copyAnd(report) {
                                val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$BUG_EMAIL"))
                                    .putExtra(Intent.EXTRA_EMAIL, arrayOf(BUG_EMAIL))
                                    .putExtra(Intent.EXTRA_SUBJECT, "JODX bug report")
                                    // Very long logs can fail to pass between apps; the
                                    // full report is on the clipboard as well.
                                    .putExtra(Intent.EXTRA_TEXT, report.take(50_000))
                                runCatching { context.startActivity(mail) }
                            }
                        },
                        modifier = (Modifier.fillMaxWidth()).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Send to email")
                    }
                    FilledTonalButton(
                        onClick = {
                            copyAnd(report) {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://github.com/${com.jodx.videomusic.ui.settings.UPDATE_REPO}/issues/new")
                                        )
                                    )
                                }
                            }
                        },
                        modifier = (Modifier.fillMaxWidth()).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.rb_open_github))
                    }
                    Text(
                        text = stringResource(R.string.rb_privacy_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
        }
    }
}

/** First meaningful line of the crash file, for the toggle's subtitle. */
@Composable
private fun crashPreviewLine(crashText: String): String =
    crashText.lineSequence().firstOrNull { it.startsWith("Version:") }
        ?.let { version -> "$version - stack trace and recent logs" }
        ?: stringResource(R.string.rb_default_attachment)

/**
 * A monospace log/report text block that scrolls internally.
 *
 * `heightIn(max = ...)` is load-bearing, not cosmetic: several call sites
 * hand this no height of its own, and a vertically scrollable Text measured
 * with unbounded max height crashes outright ("infinity maximum height
 * constraints") - the exact failure mode documented in ROADMAP's notes on
 * sheets and nested scrollers. Callers may still pin an exact height; the
 * cap then simply passes through.
 */
@Composable
private fun MonospaceBlock(
    text: String,
    modifier: Modifier = Modifier,
    newestFirst: Boolean = true
) {
    val scrollState = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(text, newestFirst) {
        if (newestFirst) scrollState.scrollTo(scrollState.maxValue)
    }
    Text(
        text = text,
        fontFamily = FontFamily.Monospace,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 260.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .verticalScroll(scrollState)
    )
}

private enum class LogLevelFilter { ERRORS, WARNINGS, ALL }
