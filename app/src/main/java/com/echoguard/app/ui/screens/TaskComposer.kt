package com.echoguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.domain.ExtractedTaskCandidate
import com.echoguard.app.core.domain.HotwordSemanticParser
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoIcon
import com.echoguard.app.ui.components.Motif
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.components.echoFieldShape
import com.echoguard.app.ui.theme.EchoTheme

internal val TaskCategory.shortLabel: String
    get() = when (this) {
        TaskCategory.QUEUE_NUMBER -> "排号"
        TaskCategory.STATION_GATE -> "车站"
        TaskCategory.PERSONAL_NAME -> "姓名"
        TaskCategory.CUSTOM -> "自定义"
    }

internal val TaskCategory.motif
    get() = when (this) {
        TaskCategory.QUEUE_NUMBER -> Motif.Ticket
        TaskCategory.STATION_GATE -> Motif.Train
        TaskCategory.PERSONAL_NAME -> Motif.Person
        TaskCategory.CUSTOM -> Motif.Brush
    }

private val TaskCategory.hint: String
    get() = when (this) {
        TaskCategory.QUEUE_NUMBER -> "排号，如 A38"
        TaskCategory.STATION_GATE -> "站名或检票口"
        TaskCategory.PERSONAL_NAME -> "输入要听的姓名"
        TaskCategory.CUSTOM -> "输入关键词"
    }

internal class TaskDraft(keyword: String, val category: TaskCategory, minutes: String) {
    val word = when (category) {
        TaskCategory.QUEUE_NUMBER, TaskCategory.STATION_GATE -> HotwordSemanticParser.halfWidthCode(keyword.trim())
        else -> keyword.trim()
    }
    val permanent = category == TaskCategory.PERSONAL_NAME
    val ttl = if (permanent) null else minutes.toIntOrNull()?.takeIf { it in 1..1440 }
    val valid = word.isNotBlank() && (permanent || ttl != null)

    fun save(
        primary: Boolean,
        onSave: (String, TaskCategory, Int?) -> Unit,
        onContinue: ((String, TaskCategory, Int?) -> Unit)? = null,
        onStart: (() -> Unit)? = null
    ) {
        if (!valid) return
        if (!primary && onContinue != null) {
            onContinue(word, category, ttl)
            return
        }
        onSave(word, category, ttl)
        if (primary) onStart?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val c = EchoTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.cardBg
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "取消") }
            }
            content()
        }
    }
}

/** 首页、编辑和识票共用同一套输入规则。多项识票只保留未确认的候选项。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskComposer(
    state: EchoGuardRepository.UiState,
    initial: WatchTask? = null,
    defaultCategory: TaskCategory = TaskCategory.QUEUE_NUMBER,
    candidates: List<ExtractedTaskCandidate> = emptyList(),
    rawText: String = "",
    inline: Boolean = false,
    focusOnOpen: Boolean = false,
    onRequestStart: () -> Unit,
    onSaveAndContinue: ((String, TaskCategory, Int?) -> Unit)? = null,
    onSave: (String, TaskCategory, Int?) -> Unit
) {
    val c = EchoTheme.colors
    val controlShape = echoControlShape()
    val fieldShape = echoFieldShape()
    val first = candidates.firstOrNull()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var done by rememberSaveable { mutableStateOf(intArrayOf()) }
    val remaining = candidates.indices.filterNot { it in done }
    var keyword by rememberSaveable { mutableStateOf(initial?.keyword ?: first?.keyword.orEmpty()) }
    var category by rememberSaveable {
        mutableStateOf(initial?.category ?: first?.category ?: defaultCategory)
    }
    var minutes by rememberSaveable {
        mutableStateOf((initial?.expiresAtMs?.let { remainingMinutesForEditor(it, System.currentTimeMillis()) }
            ?: first?.suggestedTtlMinutes ?: category.defaultTtlMinutes ?: 60).toString())
    }
    var customTime by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showRaw by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val input = remember { FocusRequester() }
    LaunchedEffect(focusOnOpen) { if (focusOnOpen) input.requestFocus() }

    fun select(index: Int) {
        val candidate = candidates[index]
        selected = index
        keyword = candidate.keyword
        category = candidate.category
        minutes = candidate.suggestedTtlMinutes.toString()
        customTime = false
    }

    // IME may commit the last character and send Done before the next recomposition.
    fun currentDraft() = TaskDraft(keyword, category, minutes)
    val draft = currentDraft()
    val ttl = draft.ttl
    val word = draft.word
    val valid = draft.valid
    val allowed = state.scenarioControl.allows(category)
    val duplicate = state.tasks.any { it.id != initial?.id && it.keyword.equals(word, true) }
    val start = initial == null && !state.isMonitoring && state.areModelsReady && allowed
    fun submit(primary: Boolean = false) {
        val current = currentDraft()
        if (!current.valid) return
        focus.clearFocus()
        val next = candidates.indices.firstOrNull { it != selected && it !in done }
        current.save(
            primary = primary,
            onSave = { value, type, duration ->
                onSave(value, type, duration)
                if (inline) keyword = ""
            },
            onContinue = if (next == null || onSaveAndContinue == null) null else {
                { value, type, duration ->
                    onSaveAndContinue(value, type, duration)
                    done = done + selected
                    select(next)
                }
            },
            onStart = if (start && state.scenarioControl.allows(current.category)) onRequestStart else null
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (remaining.size > 1) {
            Text("选中要监听的内容，再核对下方信息", color = c.textSecondary, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                remaining.forEach { index ->
                    FilterChip(selected = selected == index, onClick = { select(index) },
                        label = { Text(candidates[index].keyword) })
                }
            }
        } else if (candidates.isEmpty() && rawText.isNotBlank()) {
            Text("没找到号码，可以直接输入。", color = c.textSecondary)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < (184 * LocalDensity.current.fontScale + 12).dp) 2 else 4
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TaskCategory.entries.chunked(columns).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        group.forEach { option ->
                            val chosen = category == option
                            Surface(
                                selected = chosen,
                                onClick = {
                                    if (!chosen) {
                                        category = option
                                        if (initial == null && option.defaultTtlMinutes != null) {
                                            minutes = option.defaultTtlMinutes.toString()
                                            customTime = false
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                shape = fieldShape,
                                color = if (chosen) c.brand else c.cardBgSoft,
                                border = if (chosen) BorderStroke(1.dp, c.brand) else null
                            ) {
                                Column(Modifier.padding(vertical = if (columns == 2) 3.dp else 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                                    val ink = if (chosen) c.onBrand else c.textSecondary
                                    if (columns == 4) EchoIcon(option.motif, ink, Modifier.size(21.dp))
                                    Text(option.shortLabel, color = ink, fontSize = 14.sp,
                                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                }
            }
        }
        OutlinedTextField(
            value = keyword,
            onValueChange = { keyword = it.take(40) },
            modifier = Modifier.fillMaxWidth().focusRequester(input),
            label = { Text(category.hint) },
            textStyle = TextStyle(fontSize = if (keyword.length <= 8) 27.sp else 18.sp,
                fontWeight = FontWeight.SemiBold, color = c.textPrimary),
            singleLine = true,
            trailingIcon = if (keyword.isEmpty()) null else {
                { IconButton(onClick = { keyword = "" }) { Icon(Icons.Rounded.Clear, "清空输入") } }
            },
            keyboardOptions = KeyboardOptions(
                capitalization = if (category == TaskCategory.QUEUE_NUMBER) KeyboardCapitalization.Characters
                    else KeyboardCapitalization.None,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            shape = fieldShape
        )
        if (draft.permanent) {
            Text("姓名会一直保留，直到手动结束。", fontSize = 14.sp, color = c.textSecondary)
        } else {
            val presets = category.quickDurations()
            val other = customTime || ttl !in presets
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth < (230 * LocalDensity.current.fontScale + 16).dp) 2 else 4
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (presets + 0).chunked(columns).forEach { group ->
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            group.forEach { preset ->
                                val more = preset == 0
                                val selectedTime = if (more) other else !other && preset == ttl
                                Box(Modifier.weight(1f)) {
                                    Surface(
                                        selected = selectedTime, shape = fieldShape,
                                        onClick = {
                                            if (more) showMenu = true
                                            else {
                                                minutes = preset.toString()
                                                customTime = false
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        color = if (selectedTime) c.accent.copy(alpha = .10f) else c.cardBg,
                                        border = BorderStroke(1.dp, if (selectedTime) c.accent else c.cardBorder)
                                    ) {
                                        val label = when {
                                            !more -> "$preset 分钟"
                                            customTime -> "自定义"
                                            other && ttl != null -> "$ttl 分钟"
                                            else -> "更多"
                                        }
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(label, fontSize = 14.sp,
                                                fontWeight = if (selectedTime) FontWeight.Bold else FontWeight.Normal,
                                                color = if (selectedTime) c.accent else c.textSecondary)
                                        }
                                    }
                                    if (more) DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                        (listOf(15, 30, 60, 120, 180) - presets.toSet()).forEach { value ->
                                            DropdownMenuItem(text = { Text("$value 分钟") }, onClick = {
                                                minutes = value.toString()
                                                customTime = false
                                                showMenu = false
                                            })
                                        }
                                        DropdownMenuItem(text = { Text("自定义时长") }, onClick = {
                                            customTime = true
                                            showMenu = false
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (customTime) OutlinedTextField(
                value = minutes, onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
                label = { Text("分钟数（1–1440）") }, isError = ttl == null, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth(),
                shape = fieldShape
            )
        }
        if (category == TaskCategory.QUEUE_NUMBER) {
            HotwordSemanticParser.prefixCaution(word)?.let { Text(it, color = c.textSecondary, fontSize = 14.sp) }
        }
        if (duplicate) Text("已有相同内容，保存会合并任务并更新时长。", color = c.textSecondary, fontSize = 14.sp)
        if (!allowed) Text("此类别的提醒已关闭。保存后请到设置开启。", color = c.amber, fontSize = 14.sp)
        // Keyboard Done, adding another OCR item and save-only must never start a microphone.
        Button(onClick = { submit(primary = true) }, enabled = valid, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            shape = controlShape,
            colors = ButtonDefaults.buttonColors(
                disabledContainerColor = c.cardBgSoft, disabledContentColor = c.textMuted
            )) {
            if (start) {
                Icon(Icons.Rounded.Mic, null, Modifier.size(21.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(when {
                initial != null -> "保存修改"
                start -> "保存并开始监听"
                state.isMonitoring && allowed -> "加入监听"
                else -> "保存监听词"
            }, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        if (remaining.size > 1 && onSaveAndContinue != null) {
            TextButton(enabled = valid, onClick = { submit() }) { Text("保存并核对下一项") }
        } else if (start) {
            TextButton(enabled = valid, onClick = { submit() }, modifier = Modifier.fillMaxWidth()) {
                Text("只保存，稍后开启")
            }
        }
        if (rawText.isNotBlank()) {
            TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "收起原文" else "查看票据原文") }
            if (showRaw) SelectionContainer { Text(rawText, color = c.textSecondary, fontSize = 14.sp) }
        }
    }
}
