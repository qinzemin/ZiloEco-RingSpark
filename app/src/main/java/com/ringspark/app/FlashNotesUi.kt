package com.ringspark.app

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ringspark.app.asr.AsrPrefer
import com.ringspark.app.asr.CatalogModel
import com.ringspark.app.asr.ProviderCatalog
import com.ringspark.app.asr.ProviderModels
import com.ringspark.app.asr.SENSE_VOICE_DISPLAY_NAME
import com.ringspark.app.asr.SENSE_VOICE_PAGE
import com.ringspark.app.asr.SpeechModelState
import com.ringspark.app.asr.speechAssets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Info
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ColumnScope.FlashNotesFeed(
    state: FlashNotesState,
    notes: List<FlashNote>,
    filtered: Boolean,
    selecting: Boolean,
    selectedIds: Collection<String>,
    onToggle: (String) -> Unit,
    onEdit: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val time = remember(locale) {
        SimpleDateFormat(if (locale.language.startsWith("zh")) "yyyy年M月d日 HH:mm" else "yyyy-MM-dd HH:mm", locale)
    }
    if (state.recognizing) {
        Card {
            BasicComponent(title = stringResource(R.string.ui_flash_recognizing))
        }
    }
    if (state.needsSpeechSetup && !state.recognizing) {
        Card {
            BasicComponent(title = stringResource(R.string.ui_flash_need_speech))
        }
    }
    if (notes.isEmpty() && !state.recognizing) {
        Card {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(if (filtered) R.string.ui_flash_empty_range else R.string.ui_flash_empty),
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
    notes.forEach { note ->
        val checked = note.id in selectedIds
        Card(
            onClick = {
                if (selecting) onToggle(note.id)
                else {
                    clipboard.setText(AnnotatedString(note.text))
                    Toast.makeText(context, R.string.ui_flash_copied, Toast.LENGTH_SHORT).show()
                }
            },
            onLongPress = { if (!selecting) onEdit(note.id) },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selecting) {
                    Checkbox(
                        state = if (checked) ToggleableState.On else ToggleableState.Off,
                        onClick = { onToggle(note.id) },
                    )
                }
                Text(
                    time.format(Date(note.createdAt)),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                note.text,
                Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp),
                style = MiuixTheme.textStyles.body1,
            )
        }
    }
}

@Composable
internal fun ColumnScope.FlashNotesSettings(
    store: FlashNotesStore,
    state: FlashNotesState,
    onOpenCloud: () -> Unit,
    onOpenLocal: () -> Unit,
) {
    val context = LocalContext.current
    var showDigestInfo by remember { mutableStateOf(false) }
    val exportName = remember {
        "ring-spark-flash-${java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)}.json"
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(store.exportJson().toByteArray(Charsets.UTF_8))
            } ?: error("no stream")
        }.isSuccess
        Toast.makeText(
            context,
            if (ok) R.string.ui_flash_exported else R.string.ui_flash_export_failed,
            Toast.LENGTH_SHORT,
        ).show()
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.ui_flash_digest_time),
            Modifier.weight(1f).padding(top = 4.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        IconButton(onClick = { showDigestInfo = true }, modifier = Modifier.size(32.dp)) {
            Icon(
                MiuixIcons.Glass.Info,
                stringResource(R.string.ui_flash_digest_time),
                Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
    Card {
        ArrowPreference(
            title = stringResource(R.string.ui_flash_digest_time),
            summary = FlashDates.formatClock(state.digestHour, state.digestMinute),
            onClick = {
                TimePickerDialog(
                    context,
                    { _, hour, minute -> store.setDigestTime(hour, minute) },
                    state.digestHour,
                    state.digestMinute,
                    true,
                ).show()
            },
        )
    }
    GlassDialog(
        show = showDigestInfo,
        onDismissRequest = { showDigestInfo = false },
        backdrop = null,
        title = stringResource(R.string.ui_flash_digest_time),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.ui_flash_digest_hint),
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Start,
            )
            TextButton(stringResource(android.R.string.ok), { showDigestInfo = false }, Modifier.fillMaxWidth())
        }
    }
    val model by store.speechModels.state.collectAsState()
    val prefers = listOf(AsrPrefer.CLOUD_FIRST, AsrPrefer.ON_DEVICE_FIRST)
    val preferLabels = listOf(
        stringResource(R.string.ui_flash_asr_prefer_cloud),
        stringResource(R.string.ui_flash_asr_prefer_local),
    )
    Card {
        OverlayDropdownPreference(
            title = stringResource(R.string.ui_flash_asr_prefer),
            items = preferLabels,
            selectedIndex = prefers.indexOf(state.asrPrefer).coerceAtLeast(0),
            onSelectedIndexChange = { store.setAsrPrefer(prefers[it]) },
        )
    }
    Card {
        ArrowPreference(
            title = stringResource(R.string.ui_flash_cloud),
            summary = if (state.apiKeyTail.isNotBlank() && state.bailianBase.isNotBlank()) {
                stringResource(R.string.ui_flash_api_key_custom, state.apiKeyTail)
            } else {
                stringResource(R.string.ui_flash_api_key_missing)
            },
            onClick = onOpenCloud,
        )
        ArrowPreference(
            title = stringResource(R.string.ui_flash_local),
            summary = localModelSummary(model),
            onClick = onOpenLocal,
        )
    }
    BackgroundRecognitionSettings()
    TextButton(
        stringResource(R.string.ui_flash_export),
        { export.launch(exportName) },
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ColumnScope.BackgroundRecognitionSettings() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showInfo by remember { mutableStateOf(false) }
    fun ignoring(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }
    var allowed by remember { mutableStateOf(ignoring()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = ignoring()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.ui_flash_background),
            Modifier.weight(1f).padding(top = 4.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        IconButton(onClick = { showInfo = true }, modifier = Modifier.size(32.dp)) {
            Icon(
                MiuixIcons.Glass.Info,
                stringResource(R.string.ui_flash_background),
                Modifier.size(20.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
    Card {
        ArrowPreference(
            title = stringResource(R.string.ui_flash_background),
            summary = stringResource(
                if (allowed) R.string.ui_flash_background_on else R.string.ui_flash_background_off,
            ),
            onClick = {
                val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:${context.packageName}"))
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                if (allowed) {
                    runCatching { context.startActivity(fallback) }
                } else {
                    runCatching { context.startActivity(request) }
                        .recoverCatching { context.startActivity(fallback) }
                }
            },
        )
    }
    GlassDialog(
        show = showInfo,
        onDismissRequest = { showInfo = false },
        backdrop = null,
        title = stringResource(R.string.ui_flash_background),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.ui_flash_background_hint),
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Start,
            )
            TextButton(stringResource(android.R.string.ok), { showInfo = false }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun ColumnScope.FlashCloudSettings(
    store: FlashNotesStore,
    state: FlashNotesState,
    onOpenHotwords: () -> Unit,
) {
    val unfilled = stringResource(R.string.ui_flash_api_key_missing)
    Card {
        var editingBase by remember { mutableStateOf(false) }
        var baseDraft by remember(state.bailianBase) { mutableStateOf(state.bailianBase) }
        ArrowPreference(
            title = stringResource(R.string.ui_flash_base_url),
            summary = state.bailianBase.ifBlank { unfilled },
            onClick = { editingBase = true },
        )
        GlassDialog(
            show = editingBase,
            onDismissRequest = { editingBase = false },
            backdrop = null,
            title = stringResource(R.string.ui_flash_base_url),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CredentialTextField(
                    value = baseDraft,
                    onValueChange = { baseDraft = it },
                    placeholder = unfilled,
                )
                TextButton(stringResource(R.string.ui_flash_api_key_save), {
                    store.setBaseUrl(baseDraft)
                    editingBase = false
                }, Modifier.fillMaxWidth())
            }
        }
        var editingKey by remember { mutableStateOf(false) }
        var keyDraft by remember { mutableStateOf("") }
        ArrowPreference(
            title = stringResource(R.string.ui_flash_api_key),
            summary = if (state.apiKeyTail.isNotBlank()) {
                stringResource(R.string.ui_flash_api_key_custom, state.apiKeyTail)
            } else {
                unfilled
            },
            onClick = {
                keyDraft = ""
                editingKey = true
            },
        )
        GlassDialog(
            show = editingKey,
            onDismissRequest = { editingKey = false },
            backdrop = null,
            title = stringResource(R.string.ui_flash_api_key),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.ui_flash_api_key_hint),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                CredentialTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    placeholder = unfilled,
                    singleLine = true,
                )
                TextButton(stringResource(R.string.ui_flash_api_key_save), {
                    if (keyDraft.isNotBlank()) store.setApiKey(keyDraft)
                    editingKey = false
                }, Modifier.fillMaxWidth())
                TextButton(stringResource(R.string.ui_flash_api_key_clear), {
                    store.setApiKey("")
                    editingKey = false
                }, Modifier.fillMaxWidth())
            }
        }
    }
    Card {
        ArrowPreference(
            title = stringResource(R.string.ui_flash_hotwords),
            summary = when {
                state.hotwords.isEmpty() -> stringResource(R.string.ui_flash_hotwords_none)
                else -> stringResource(R.string.ui_flash_hotwords_count, state.hotwords.size)
            },
            onClick = onOpenHotwords,
        )
    }
    val ready = store.credentialsReady()
    var catalog by remember(state.apiKeyTail, state.bailianBase) {
        mutableStateOf(ProviderModels())
    }
    var catalogLoading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refreshCatalog() {
        if (!store.credentialsReady()) {
            catalog = ProviderModels()
            catalogLoading = false
            catalogError = false
            return
        }
        catalogLoading = true
        catalogError = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ProviderCatalog.fetch(store.currentBaseUrl(), store.currentApiKey()) }
            }
            catalogLoading = false
            catalog = result.getOrDefault(ProviderModels())
            catalogError = result.isFailure
            val models = result.getOrNull() ?: return@launch
            if (models.asr.isNotEmpty() && models.asr.none { it.id == store.state.value.model }) {
                store.setModel(models.asr.first().id)
            }
            if (models.llm.isNotEmpty() && models.llm.none { it.id == store.state.value.llmModel }) {
                store.setLlmModel(models.llm.first().id)
            }
        }
    }
    LaunchedEffect(state.apiKeyTail, state.bailianBase) {
        refreshCatalog()
    }
    val asrItems = catalog.asr.ifEmpty {
        if (state.model.isNotBlank()) listOf(CatalogModel(state.model, state.model)) else emptyList()
    }
    SectionTitle(stringResource(R.string.ui_flash_model))
    Card {
        OverlayDropdownPreference(
            title = stringResource(R.string.ui_flash_model),
            items = when {
                !ready -> listOf(stringResource(R.string.ui_flash_need_credentials))
                catalogLoading -> listOf(stringResource(R.string.ui_flash_models_loading))
                catalogError && asrItems.isEmpty() -> listOf(stringResource(R.string.ui_flash_models_failed))
                asrItems.isEmpty() -> listOf(stringResource(R.string.ui_flash_models_failed))
                else -> asrItems.map { it.name.ifBlank { it.id } }
            },
            selectedIndex = asrItems.indexOfFirst { it.id == state.model }.coerceAtLeast(0),
            enabled = ready && asrItems.isNotEmpty() && !catalogLoading,
            onSelectedIndexChange = { if (asrItems.isNotEmpty()) store.setModel(asrItems[it].id) },
        )
        Detail(
            stringResource(R.string.ui_flash_total_cost),
            String.format(Locale.US, "%.4f", state.asrYuan),
        )
    }
    val llmItems = catalog.llm.ifEmpty {
        if (state.llmModel.isNotBlank()) listOf(CatalogModel(state.llmModel, state.llmModel)) else emptyList()
    }
    SectionTitle(stringResource(R.string.ui_flash_llm_model))
    Card {
        OverlayDropdownPreference(
            title = stringResource(R.string.ui_flash_llm_model),
            items = when {
                !ready -> listOf(stringResource(R.string.ui_flash_need_credentials))
                catalogLoading -> listOf(stringResource(R.string.ui_flash_models_loading))
                catalogError && llmItems.isEmpty() -> listOf(stringResource(R.string.ui_flash_models_failed))
                llmItems.isEmpty() -> listOf(stringResource(R.string.ui_flash_models_failed))
                else -> llmItems.map { it.name.ifBlank { it.id } }
            },
            selectedIndex = llmItems.indexOfFirst { it.id == state.llmModel }.coerceAtLeast(0),
            enabled = ready && llmItems.isNotEmpty() && !catalogLoading,
            onSelectedIndexChange = { if (llmItems.isNotEmpty()) store.setLlmModel(llmItems[it].id) },
        )
        Detail(
            stringResource(R.string.ui_flash_total_cost),
            String.format(Locale.US, "%.4f", state.llmYuan),
        )
    }
}

@Composable
internal fun ColumnScope.FlashLocalSettings(store: FlashNotesStore) {
    val model by store.speechModels.state.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    fun copyUrl(url: String) {
        clipboard.setText(AnnotatedString(url))
        Toast.makeText(context, R.string.ui_flash_url_copied, Toast.LENGTH_SHORT).show()
    }
    SectionTitle(stringResource(R.string.ui_flash_local))
    Card {
        BasicComponent(
            title = SENSE_VOICE_DISPLAY_NAME,
            summary = stringResource(R.string.ui_flash_local_langs),
        )
        BasicComponent(title = localModelSummary(model))
        when (model.stage) {
            "downloading" -> TextButton(stringResource(R.string.ui_flash_local_cancel), {
                store.speechModels.cancelDownload()
            }, Modifier.fillMaxWidth())
            "ready" -> TextButton(stringResource(R.string.ui_flash_local_delete), {
                scope.launch {
                    store.releaseLocalModel()
                    store.speechModels.delete()
                }
            }, Modifier.fillMaxWidth())
            "verifying", "checking" -> Unit
            else -> TextButton(
                stringResource(if (model.stage == "failed") R.string.ui_flash_local_retry else R.string.ui_flash_local_download),
                { store.speechModels.download() },
                Modifier.fillMaxWidth(),
            )
        }
    }
    Text(
        stringResource(R.string.ui_flash_local_hint),
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
    SectionTitle(stringResource(R.string.ui_flash_local_source))
    Card {
        ArrowPreference(
            title = stringResource(R.string.ui_flash_local_page),
            summary = SENSE_VOICE_PAGE,
            onClick = { copyUrl(SENSE_VOICE_PAGE) },
        )
        speechAssets.forEach { asset ->
            ArrowPreference(
                title = asset.name,
                summary = asset.url,
                onClick = { copyUrl(asset.url) },
            )
        }
    }
}

@Composable
private fun localModelSummary(model: SpeechModelState): String {
    val percent = if (model.total > 0) ((model.downloaded * 100) / model.total).toInt().coerceIn(0, 100) else 0
    return when (model.stage) {
        "ready" -> stringResource(R.string.ui_flash_local_ready)
        "verifying" -> stringResource(R.string.ui_flash_local_verifying)
        "downloading" -> stringResource(R.string.ui_flash_local_downloading, percent)
        "failed" -> stringResource(R.string.ui_flash_local_failed)
        else -> stringResource(R.string.ui_flash_local_missing)
    }
}

@Composable
internal fun ColumnScope.FlashHotwordsSettings(store: FlashNotesStore, state: FlashNotesState) {
    SectionTitle(stringResource(R.string.ui_flash_hotwords))
    Card {
        state.hotwords.forEach { word ->
            BasicComponent(
                title = word,
                endActions = {
                    IconButton(onClick = { store.removeHotword(word) }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.ic_flash_hotword_delete),
                            stringResource(R.string.ui_flash_hotword_delete),
                            Modifier.size(22.dp),
                            tint = Color.Unspecified,
                        )
                    }
                },
            )
        }
        var draft by remember { mutableStateOf("") }
        fun add() {
            val word = draft.trim()
            if (word.isNotEmpty()) {
                store.addHotword(word)
                draft = ""
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                textStyle = MiuixTheme.textStyles.body1.copy(color = MiuixTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                decorationBox = { inner ->
                    if (draft.isEmpty()) {
                        Text(
                            stringResource(R.string.ui_flash_hotword_hint),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    inner()
                },
            )
            IconButton(onClick = { add() }, modifier = Modifier.size(32.dp)) {
                Icon(
                    ImageVector.vectorResource(R.drawable.ic_flash_hotword_add),
                    stringResource(R.string.ui_flash_hotword_add),
                    Modifier.size(22.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun CredentialTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = false,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .background(MiuixTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        textStyle = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
        singleLine = singleLine,
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(placeholder, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            inner()
        },
    )
}

@Composable
internal fun ColumnScope.FlashNoteEditor(draft: String, onDraft: (String) -> Unit) {
    Card {
        BasicTextField(
            value = draft,
            onValueChange = onDraft,
            modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp).padding(16.dp),
            textStyle = MiuixTheme.textStyles.body1.copy(color = MiuixTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
        )
    }
}

