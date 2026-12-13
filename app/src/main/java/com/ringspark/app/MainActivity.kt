package com.ringspark.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import top.yukonga.miuix.kmp.icon.glass.PrivacySecurity
import top.yukonga.miuix.kmp.icon.glass.Info
import top.yukonga.miuix.kmp.icon.glass.Mic
import top.yukonga.miuix.kmp.icon.glass.Audio
import top.yukonga.miuix.kmp.icon.glass.GesturePassword
import top.yukonga.miuix.kmp.icon.glass.Log
import top.yukonga.miuix.kmp.icon.glass.ClockOutline
import top.yukonga.miuix.kmp.icon.glass.Refresh
import top.yukonga.miuix.kmp.icon.glass.Update
import top.yukonga.miuix.kmp.icon.glass.SecurityAuthenticity
import top.yukonga.miuix.kmp.icon.glass.Ok
import top.yukonga.miuix.kmp.icon.glass.Error
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.ChevronBackward
import top.yukonga.miuix.kmp.icon.glass.Device
import top.yukonga.miuix.kmp.icon.glass.ThirdPartyAppsData
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeOpenFlash(intent)
        val host = application as ConnectApplication
        setContent {
            val theme = remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller = theme) { ConnectScreen(host, this) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenFlash(intent)
    }

    private fun consumeOpenFlash(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_FLASH, false) != true) return
        intent.removeExtra(EXTRA_OPEN_FLASH)
        (application as ConnectApplication).openFlash.tryEmit(Unit)
    }

    companion object {
        const val EXTRA_OPEN_FLASH = "com.ringspark.app.extra.OPEN_FLASH"
    }

    override fun onResume() {
        super.onResume()
        val host = application as ConnectApplication
        if (host.binding.value?.autoConnect == true &&
            (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
        ) {
            runCatching { startForegroundService(ConnectService.resumeIntent(this)) }
        }
    }
}

private enum class ConnectSubpage {
    None, FlashSettings, FlashCloud, FlashLocal, FlashHotwords, FlashCalendar, FlashDaily, FlashWeekly, FlashEdit, DeviceInfo, Firmware, Auth
}

@Composable
private fun ConnectScreen(host: ConnectApplication, activity: MainActivity) {
    val controller = host.controller
    val ring by controller.state.collectAsStateWithLifecycle()
    val binding by host.binding.collectAsStateWithLifecycle()
    val devices by controller.scanResults.collectAsStateWithLifecycle()
    val grants by host.grants.grants.collectAsStateWithLifecycle()
    val upgrading by host.upgrading.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var scanStarting by remember { mutableStateOf(false) }
    val firmwareState by host.firmwareCatalog.state.collectAsStateWithLifecycle()
    var installCandidate by remember { mutableStateOf<PreparedFirmware?>(null) }
    var subpage by rememberSaveable { mutableStateOf(ConnectSubpage.None) }
    var selectingFlash by rememberSaveable { mutableStateOf(false) }
    var selectedFlashIds by remember { mutableStateOf(listOf<String>()) }
    var confirmDeleteFlash by remember { mutableStateOf(false) }
    var confirmDeleteEdit by remember { mutableStateOf(false) }
    var selectingReports by rememberSaveable { mutableStateOf(false) }
    var selectedReportIds by remember { mutableStateOf(listOf<String>()) }
    var confirmDeleteReports by remember { mutableStateOf(false) }
    var pendingDeleteReportIds by remember { mutableStateOf(listOf<String>()) }
    var firmwareNotice by rememberSaveable { mutableStateOf<Int?>(null) }
    var flashRangeStart by rememberSaveable { mutableStateOf<Long?>(null) }
    var flashRangeEnd by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingFlashId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingReportId by rememberSaveable { mutableStateOf<String?>(null) }
    var editBack by rememberSaveable { mutableStateOf(ConnectSubpage.None) }
    var editDraft by remember { mutableStateOf("") }
    fun exitFlashSelect() {
        selectingFlash = false
        selectedFlashIds = emptyList()
        confirmDeleteFlash = false
    }
    fun exitReportSelect() {
        selectingReports = false
        selectedReportIds = emptyList()
        confirmDeleteReports = false
        pendingDeleteReportIds = emptyList()
    }
    fun closeEdit() {
        val back = editBack
        editingFlashId = null
        editingReportId = null
        editBack = ConnectSubpage.None
        subpage = back
    }
    fun popSubpage() {
        exitReportSelect()
        if (subpage == ConnectSubpage.FlashEdit) {
            closeEdit()
            return
        }
        subpage = when (subpage) {
            ConnectSubpage.FlashDaily, ConnectSubpage.FlashWeekly -> ConnectSubpage.FlashCalendar
            ConnectSubpage.FlashCloud, ConnectSubpage.FlashLocal -> ConnectSubpage.FlashSettings
            ConnectSubpage.FlashHotwords -> ConnectSubpage.FlashCloud
            else -> {
                editingFlashId = null
                editingReportId = null
                editBack = ConnectSubpage.None
                ConnectSubpage.None
            }
        }
    }
    val scanning = ring.phase == "scanning"
    val busy = upgrading || ring.phase in setOf("connecting", "upgrading", "reconnecting")
    val pageTitles = listOf(stringResource(R.string.ui_tab_flash), stringResource(R.string.ui_tab_ring))
    val scrollStates = listOf(rememberScrollState(), rememberScrollState())
    val subpageScroll = rememberScrollState()
    val tab = page.coerceIn(0, 1)
    val scrollState = if (subpage == ConnectSubpage.None) scrollStates[tab] else subpageScroll
    val backdrop = if (Build.VERSION.SDK_INT >= 33) rememberLayerBackdrop() else null
    val dialogBackdrop = if (Build.VERSION.SDK_INT >= 33) rememberLayerBackdrop() else null
    val flashIcon = ImageVector.vectorResource(R.drawable.ic_flash_idea)
    val calendarIcon = ImageVector.vectorResource(R.drawable.ic_flash_calendar)
    val selectIcon = ImageVector.vectorResource(R.drawable.ic_flash_select)
    val navigationItems = remember(pageTitles, flashIcon) {
        listOf(
            GlassNavigationItem(flashIcon, pageTitles[0], pageTitles[0]),
            GlassNavigationItem(MiuixIcons.Glass.Device, pageTitles[1], pageTitles[1]),
        )
    }
    val flashState by host.flashNotes.state.collectAsStateWithLifecycle()
    val visibleFlashNotes = remember(flashState.notes, flashRangeStart, flashRangeEnd) {
        flashState.notes.filter { FlashDates.inRange(it.createdAt, flashRangeStart, flashRangeEnd) }
    }
    val flashFiltered = flashRangeStart != null && flashRangeEnd != null
    val visibleReports = remember(flashState.reports, subpage) {
        val kind = when (subpage) {
            ConnectSubpage.FlashDaily -> FlashReportKind.Daily
            ConnectSubpage.FlashWeekly -> FlashReportKind.Weekly
            else -> null
        }
        if (kind == null) emptyList() else flashState.reports.filter { it.kind == kind }
    }
    LaunchedEffect(Unit) {
        host.openFlash.collect {
            page = 0
            subpage = ConnectSubpage.None
            exitFlashSelect()
        }
    }
    LaunchedEffect(page, subpage) {
        if (tab != 0 || subpage != ConnectSubpage.None) exitFlashSelect()
        if (subpage != ConnectSubpage.FlashDaily && subpage != ConnectSubpage.FlashWeekly) exitReportSelect()
    }
    BackHandler(selectingFlash) { exitFlashSelect() }
    BackHandler(selectingReports) { exitReportSelect() }
    BackHandler(subpage != ConnectSubpage.None) { popSubpage() }

    fun reportFailure(summary: Int, error: Throwable) {
        if (error is CancellationException) throw error
        val message = activity.getString(summary)
        notice = error.message?.takeIf { it.isNotBlank() }?.let { activity.getString(R.string.ui_error_details, message, it) } ?: message
    }
    fun scan() {
        if (scanning || scanStarting || busy) return
        scanStarting = true
        scope.launch {
            notice = null
            try { controller.scan() }
            catch (error: Throwable) { reportFailure(R.string.ui_scan_failed, error) }
            finally { scanStarting = false }
        }
    }
    fun installFirmware() {
        val candidate = installCandidate ?: return
        if (busy) return
        installCandidate = null
        firmwareNotice = null
        notice = null
        val task = host.upgradeFirmware(candidate.bytes)
        scope.launch {
            try {
                task.await()
                firmwareNotice = R.string.ui_upgrade_verified
            } catch (error: Throwable) {
                val summary = if (error is com.ringspark.app.core.FirmwareUpdateException && !error.installationStarted) {
                    R.string.ui_upgrade_not_started
                } else R.string.ui_upgrade_unconfirmed
                if (error is CancellationException) throw error
                android.util.Log.e("OpenZiloOta", "Firmware update failed", error)
                firmwareNotice = summary
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val required = if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (required.all { result[it] == true || activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) scan()
        else notice = activity.getString(R.string.ui_nearby_permission_required)
    }
    LaunchedEffect(page) {
        if (page > 1) page = 0
    }
    LaunchedEffect(tab) {
        if (tab == 1) host.firmwareCatalog.load()
    }
    LaunchedEffect(subpage) {
        if (subpage != ConnectSubpage.None) subpageScroll.scrollTo(0)
    }
    DisposableEffect(Unit) { onDispose { controller.stopScan() } }

    Scaffold(
        modifier = Modifier.fillMaxSize().then(if (dialogBackdrop != null) Modifier.layerBackdrop(dialogBackdrop) else Modifier),
        topBar = {
            GlassTopAppBar(
                title = when {
                    selectingFlash -> stringResource(R.string.ui_flash_selected_count, selectedFlashIds.size)
                    selectingReports -> stringResource(R.string.ui_flash_selected_count, selectedReportIds.size)
                    subpage == ConnectSubpage.FlashSettings -> stringResource(R.string.ui_flash_settings)
                    subpage == ConnectSubpage.FlashCloud -> stringResource(R.string.ui_flash_cloud)
                    subpage == ConnectSubpage.FlashLocal -> stringResource(R.string.ui_flash_local)
                    subpage == ConnectSubpage.FlashHotwords -> stringResource(R.string.ui_flash_hotwords)
                    subpage == ConnectSubpage.FlashCalendar -> stringResource(R.string.ui_flash_filter)
                    subpage == ConnectSubpage.FlashDaily -> stringResource(R.string.ui_flash_daily)
                    subpage == ConnectSubpage.FlashWeekly -> stringResource(R.string.ui_flash_weekly)
                    subpage == ConnectSubpage.FlashEdit -> stringResource(R.string.ui_flash_edit)
                    subpage == ConnectSubpage.DeviceInfo -> stringResource(R.string.ui_device_info)
                    subpage == ConnectSubpage.Firmware -> stringResource(R.string.ui_tab_firmware)
                    subpage == ConnectSubpage.Auth -> stringResource(R.string.ui_auth_info)
                    else -> pageTitles[tab]
                },
                isContentScrolled = true,
                expandable = false,
                backdrop = backdrop,
                navigationIcon = {
                    if (selectingFlash) {
                        val allSelected = visibleFlashNotes.isNotEmpty() && selectedFlashIds.size == visibleFlashNotes.size
                        Text(
                            stringResource(R.string.ui_flash_select_all),
                            Modifier
                                .clickable(enabled = visibleFlashNotes.isNotEmpty()) {
                                    selectedFlashIds = if (allSelected) emptyList() else visibleFlashNotes.map { it.id }
                                }
                                .padding(start = 8.dp, end = 4.dp),
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    } else if (selectingReports) {
                        val allSelected = visibleReports.isNotEmpty() && selectedReportIds.size == visibleReports.size
                        Text(
                            stringResource(R.string.ui_flash_select_all),
                            Modifier
                                .clickable(enabled = visibleReports.isNotEmpty()) {
                                    selectedReportIds = if (allSelected) emptyList() else visibleReports.map { it.id }
                                }
                                .padding(start = 8.dp, end = 4.dp),
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    } else if (subpage != ConnectSubpage.None) {
                        IconButton(onClick = { popSubpage() }) {
                            Icon(MiuixIcons.Glass.ChevronBackward, stringResource(R.string.auth_back), Modifier.size(24.dp))
                        }
                    } else if (tab == 0 && visibleFlashNotes.isNotEmpty()) {
                        IconButton(onClick = { selectingFlash = true }) {
                            Icon(selectIcon, stringResource(R.string.ui_flash_select), Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                },
                actions = {
                    if (selectingFlash) {
                        Text(
                            stringResource(android.R.string.cancel),
                            Modifier.clickable { exitFlashSelect() }.padding(end = 4.dp),
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    } else if (selectingReports) {
                        Text(
                            stringResource(android.R.string.cancel),
                            Modifier.clickable { exitReportSelect() }.padding(end = 4.dp),
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                    } else if (subpage == ConnectSubpage.FlashDaily || subpage == ConnectSubpage.FlashWeekly) {
                        if (visibleReports.isNotEmpty()) {
                            IconButton(onClick = { selectingReports = true }) {
                                Icon(selectIcon, stringResource(R.string.ui_flash_select), Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onSurface)
                            }
                        }
                    } else if (subpage == ConnectSubpage.FlashEdit) {
                        val original = when {
                            editingReportId != null -> flashState.reports.find { it.id == editingReportId }?.text
                            else -> flashState.notes.find { it.id == editingFlashId }?.text
                        }
                        val canSave = editDraft.trim().isNotEmpty() && editDraft.trim() != original
                        Text(
                            stringResource(R.string.ui_flash_save),
                            Modifier
                                .clickable(enabled = canSave) {
                                    val reportId = editingReportId
                                    val noteId = editingFlashId
                                    if (reportId != null) host.flashNotes.updateReport(reportId, editDraft)
                                    else if (noteId != null) host.flashNotes.update(noteId, editDraft)
                                    else return@clickable
                                    closeEdit()
                                }
                                .padding(end = 4.dp),
                            color = if (canSave) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    } else if (tab == 0 && subpage == ConnectSubpage.None) {
                        IconButton(onClick = { subpage = ConnectSubpage.FlashCalendar }) {
                            Icon(calendarIcon, stringResource(R.string.ui_flash_filter), Modifier.size(22.dp), tint = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                },
            )
        },
        floatingToolbar = {
            val clipboard = LocalClipboardManager.current
            val context = LocalContext.current
            fun copyMerged(items: List<Pair<Long, String>>) {
                val text = mergeSelectedText(items)
                if (text.isEmpty()) return
                clipboard.setText(AnnotatedString(text))
                Toast.makeText(context, R.string.ui_flash_copied, Toast.LENGTH_SHORT).show()
            }
            if (selectingFlash) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ConnectButton(
                        stringResource(R.string.ui_flash_merge_copy),
                        {
                            copyMerged(
                                visibleFlashNotes.filter { it.id in selectedFlashIds }
                                    .map { it.createdAt to it.text },
                            )
                        },
                        Modifier.weight(1f),
                        enabled = selectedFlashIds.isNotEmpty(),
                        primary = selectedFlashIds.isNotEmpty(),
                    )
                    ConnectButton(
                        stringResource(R.string.ui_flash_delete),
                        { if (selectedFlashIds.isNotEmpty()) confirmDeleteFlash = true },
                        Modifier.weight(1f),
                        enabled = selectedFlashIds.isNotEmpty(),
                        danger = selectedFlashIds.isNotEmpty(),
                    )
                }
            } else if (selectingReports) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ConnectButton(
                        stringResource(R.string.ui_flash_merge_copy),
                        {
                            copyMerged(
                                visibleReports.filter { it.id in selectedReportIds }
                                    .map { it.createdAt to it.text },
                            )
                        },
                        Modifier.weight(1f),
                        enabled = selectedReportIds.isNotEmpty(),
                        primary = selectedReportIds.isNotEmpty(),
                    )
                    ConnectButton(
                        stringResource(R.string.ui_flash_delete),
                        {
                            if (selectedReportIds.isNotEmpty()) {
                                pendingDeleteReportIds = selectedReportIds
                                confirmDeleteReports = true
                            }
                        },
                        Modifier.weight(1f),
                        enabled = selectedReportIds.isNotEmpty(),
                        danger = selectedReportIds.isNotEmpty(),
                    )
                }
            } else if (subpage == ConnectSubpage.FlashEdit) {
                ConnectButton(
                    stringResource(R.string.ui_flash_delete),
                    { confirmDeleteEdit = true },
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
                    danger = true,
                )
            } else if (subpage == ConnectSubpage.None) {
                GlassNavigationBar(
                    items = navigationItems,
                    selectedIndex = tab,
                    onSelect = {
                        page = it
                        subpage = ConnectSubpage.None
                        exitFlashSelect()
                    },
                    backdrop = backdrop,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                )
            }
        },
    ) { contentPadding ->
        Column(
            Modifier.fillMaxSize()
                .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .background(MiuixTheme.colorScheme.surface)
                .verticalScroll(scrollState),
        ) {
            Column(
                Modifier.padding(
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding() + 96.dp,
                    start = 12.dp,
                    end = 12.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (subpage) {
                    ConnectSubpage.DeviceInfo -> DeviceInfoDetails(ring)
                    ConnectSubpage.Firmware -> FirmwareContent(
                        ring, firmwareState, host.firmwareCatalog, busy, upgrading, firmwareNotice, dialogBackdrop,
                    ) { installCandidate = it }
                    ConnectSubpage.FlashSettings -> FlashNotesSettings(
                        host.flashNotes,
                        flashState,
                        onOpenCloud = { subpage = ConnectSubpage.FlashCloud },
                        onOpenLocal = { subpage = ConnectSubpage.FlashLocal },
                    )
                    ConnectSubpage.FlashCloud -> FlashCloudSettings(
                        host.flashNotes,
                        flashState,
                        onOpenHotwords = { subpage = ConnectSubpage.FlashHotwords },
                    )
                    ConnectSubpage.FlashLocal -> FlashLocalSettings(host.flashNotes)
                    ConnectSubpage.FlashHotwords -> FlashHotwordsSettings(host.flashNotes, flashState)
                    ConnectSubpage.FlashCalendar -> FlashCalendarPage(
                        rangeStart = flashRangeStart,
                        rangeEnd = flashRangeEnd,
                        onApply = { start, end ->
                            flashRangeStart = start
                            flashRangeEnd = end
                            subpage = ConnectSubpage.None
                            page = 0
                            exitFlashSelect()
                        },
                        onClear = {
                            flashRangeStart = null
                            flashRangeEnd = null
                        },
                        onOpenDaily = { subpage = ConnectSubpage.FlashDaily },
                        onOpenWeekly = { subpage = ConnectSubpage.FlashWeekly },
                    )
                    ConnectSubpage.FlashDaily, ConnectSubpage.FlashWeekly -> FlashReportsPage(
                        flashState.reports,
                        if (subpage == ConnectSubpage.FlashDaily) FlashReportKind.Daily else FlashReportKind.Weekly,
                        selectingReports,
                        selectedReportIds,
                        onToggle = { id ->
                            selectedReportIds = if (id in selectedReportIds) selectedReportIds - id else selectedReportIds + id
                        },
                        onEdit = { id ->
                            val report = flashState.reports.find { it.id == id } ?: return@FlashReportsPage
                            editingFlashId = null
                            editingReportId = id
                            editBack = subpage
                            editDraft = report.text
                            subpage = ConnectSubpage.FlashEdit
                        },
                    )
                    ConnectSubpage.FlashEdit -> FlashNoteEditor(editDraft) { editDraft = it }
                    ConnectSubpage.Auth -> AuthInfoContent(activity, grants, busy)
                    ConnectSubpage.None -> when (tab) {
                    1 -> {
                        Card {
                            val connectIcon = ImageVector.vectorResource(R.drawable.ic_ring_connect)
                            val disconnectIcon = ImageVector.vectorResource(R.drawable.ic_ring_disconnect)
                            val autoConnect = binding?.autoConnect == true
                            BasicComponent(
                                title = ring.info?.model ?: binding?.name ?: stringResource(R.string.ui_your_ring),
                                summary = if (autoConnect && ring.phase == "disconnected") {
                                    stringResource(R.string.ui_waiting_for_ring)
                                } else phaseLabel(ring.phase),
                                endActions = {
                                    val connected = ring.phase == "connected"
                                    val showDisconnect = connected || (binding != null && autoConnect)
                                    IconButton(
                                        onClick = {
                                            try {
                                                when {
                                                    connected -> activity.startService(ConnectService.disconnectIntent(activity))
                                                    binding != null && autoConnect -> activity.startService(ConnectService.disconnectIntent(activity))
                                                    binding != null -> activity.startForegroundService(ConnectService.resumeIntent(activity))
                                                    else -> {
                                                        val permissions = if (Build.VERSION.SDK_INT >= 31) {
                                                            mutableListOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                                                        } else mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
                                                        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.POST_NOTIFICATIONS
                                                        if (permissions.all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) scan()
                                                        else permission.launch(permissions.toTypedArray())
                                                    }
                                                }
                                            } catch (error: Throwable) {
                                                reportFailure(
                                                    if (connected || (binding != null && autoConnect)) R.string.ui_disconnect_failed
                                                    else R.string.ui_connection_failed,
                                                    error,
                                                )
                                            }
                                        },
                                        modifier = Modifier.size(32.dp),
                                        enabled = when {
                                            connected -> !busy
                                            binding != null -> !upgrading
                                            else -> !scanning && !scanStarting && !busy
                                        },
                                    ) {
                                        if (showDisconnect) {
                                            Icon(
                                                disconnectIcon,
                                                stringResource(if (connected) R.string.ui_disconnect else R.string.ui_pause_reconnect),
                                                Modifier.size(22.dp),
                                                tint = MiuixTheme.colorScheme.onSurface,
                                            )
                                        } else {
                                            Icon(
                                                connectIcon,
                                                stringResource(if (binding != null) R.string.ui_reconnect else R.string.ui_find_connect),
                                                Modifier.size(22.dp),
                                                tint = Color.Unspecified,
                                            )
                                        }
                                    }
                                },
                            )
                            if (scanning || busy) LinearProgressIndicator(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp))
                            if (ring.phase != "connected") {
                                BasicComponent(title = stringResource(R.string.ui_connection_instruction))
                            }
                        }
                        if (binding != null) {
                            var clickAction by remember { mutableStateOf(host.clickAction) }
                            Card {
                                val usageActions = listOf(
                                    ClickAction.FLASH_NOTES,
                                    ClickAction.OFF,
                                )
                                OverlayDropdownPreference(
                                    title = stringResource(R.string.ui_usage_mode),
                                    items = listOf(
                                        stringResource(R.string.ui_usage_flash),
                                        stringResource(R.string.ui_usage_off),
                                    ),
                                    selectedIndex = usageActions.indexOf(clickAction).coerceAtLeast(0),
                                    enabled = !upgrading,
                                    onSelectedIndexChange = { index ->
                                        val next = usageActions[index]
                                        host.clickAction = next
                                        clickAction = next
                                    },
                                )
                                ArrowPreference(
                                    title = stringResource(R.string.ui_flash_settings),
                                    enabled = !upgrading,
                                    onClick = { subpage = ConnectSubpage.FlashSettings },
                                )
                            }
                        }
                        if (binding == null && devices.isNotEmpty() && ring.phase != "connected") {
                            SectionTitle(stringResource(R.string.ui_nearby_rings))
                            Card {
                                devices.forEach { candidate ->
                                    ArrowPreference(
                                        title = candidate.name.ifBlank { stringResource(R.string.ui_brand) },
                                        summary = stringResource(R.string.ui_signal_connect, candidate.rssi),
                                        enabled = !busy,
                                        onClick = {
                                            controller.stopScan()
                                            try { activity.startForegroundService(ConnectService.connectIntent(activity, candidate.address)) }
                                            catch (error: Throwable) { reportFailure(R.string.ui_connection_failed, error) }
                                        },
                                    )
                                }
                            }
                        }
                        Card {
                            ArrowPreference(
                                title = stringResource(R.string.ui_device_info),
                                enabled = !busy,
                                onClick = { subpage = ConnectSubpage.DeviceInfo },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.ui_auth_info),
                                enabled = !busy,
                                onClick = { subpage = ConnectSubpage.Auth },
                            )
                            ArrowPreference(
                                title = stringResource(R.string.ui_firmware_manage),
                                enabled = !busy,
                                onClick = { subpage = ConnectSubpage.Firmware },
                            )
                        }
                        if (binding != null) {
                            Text(
                                stringResource(R.string.ui_forget_ring),
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !upgrading) {
                                        try { activity.startService(ConnectService.forgetIntent(activity)) }
                                        catch (error: Throwable) { reportFailure(R.string.ui_disconnect_failed, error) }
                                    }
                                    .padding(vertical = 16.dp),
                                color = MiuixTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    0 -> {
                        if (flashFiltered && flashRangeStart != null && flashRangeEnd != null) {
                            val startDay = FlashDates.fromEpochDay(minOf(flashRangeStart!!, flashRangeEnd!!))
                            val endDay = FlashDates.fromEpochDay(maxOf(flashRangeStart!!, flashRangeEnd!!))
                            Card(onClick = { subpage = ConnectSubpage.FlashCalendar }) {
                                BasicComponent(title = FlashDates.formatRange(startDay, endDay, Locale.getDefault()))
                            }
                        }
                        FlashNotesFeed(
                            flashState,
                            visibleFlashNotes,
                            flashFiltered,
                            selectingFlash,
                            selectedFlashIds,
                            onToggle = { id ->
                                selectedFlashIds = if (id in selectedFlashIds) selectedFlashIds - id else selectedFlashIds + id
                            },
                            onEdit = { id ->
                                val note = flashState.notes.find { it.id == id } ?: return@FlashNotesFeed
                                editingReportId = null
                                editingFlashId = id
                                editBack = ConnectSubpage.None
                                editDraft = note.text
                                subpage = ConnectSubpage.FlashEdit
                            },
                        )
                    }
                    }
                }
                (notice ?: ring.message)?.takeIf { tab != 0 && subpage == ConnectSubpage.None && it.isNotBlank() }?.let {
                    Card { BasicComponent(title = it) }
                }
            }
        }
        GlassDialog(
            show = confirmDeleteFlash,
            onDismissRequest = { confirmDeleteFlash = false },
            backdrop = null,
            title = stringResource(R.string.ui_flash_delete_confirm, selectedFlashIds.size),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = { confirmDeleteFlash = false }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(
                    onClick = {
                        val ids = selectedFlashIds.toSet()
                        confirmDeleteFlash = false
                        host.flashNotes.remove(ids)
                        exitFlashSelect()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = selectedFlashIds.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.ui_flash_delete), style = MiuixTheme.textStyles.button, color = MiuixTheme.colorScheme.primary)
                }
            }
        }
        GlassDialog(
            show = confirmDeleteEdit,
            onDismissRequest = { confirmDeleteEdit = false },
            backdrop = null,
            title = stringResource(
                when {
                    editingReportId != null &&
                        flashState.reports.find { it.id == editingReportId }?.kind == FlashReportKind.Weekly ->
                        R.string.ui_flash_delete_weekly_confirm
                    editingReportId != null -> R.string.ui_flash_delete_daily_confirm
                    else -> R.string.ui_flash_delete_confirm
                },
                1,
            ),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = { confirmDeleteEdit = false }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(
                    onClick = {
                        val reportId = editingReportId
                        val noteId = editingFlashId
                        confirmDeleteEdit = false
                        if (reportId != null) host.flashNotes.removeReports(setOf(reportId))
                        else if (noteId != null) host.flashNotes.remove(setOf(noteId))
                        closeEdit()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = editingFlashId != null || editingReportId != null,
                ) {
                    Text(stringResource(R.string.ui_flash_delete), style = MiuixTheme.textStyles.button, color = MiuixTheme.colorScheme.error)
                }
            }
        }
        GlassDialog(
            show = confirmDeleteReports,
            onDismissRequest = {
                confirmDeleteReports = false
                pendingDeleteReportIds = emptyList()
            },
            backdrop = null,
            title = stringResource(
                if (subpage == ConnectSubpage.FlashWeekly) R.string.ui_flash_delete_weekly_confirm
                else R.string.ui_flash_delete_daily_confirm,
                pendingDeleteReportIds.size,
            ),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(
                    onClick = {
                        confirmDeleteReports = false
                        pendingDeleteReportIds = emptyList()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(
                    onClick = {
                        val ids = pendingDeleteReportIds.toSet()
                        confirmDeleteReports = false
                        pendingDeleteReportIds = emptyList()
                        host.flashNotes.removeReports(ids)
                        exitReportSelect()
                    },
                    modifier = Modifier.weight(1f),
                    enabled = pendingDeleteReportIds.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.ui_flash_delete), style = MiuixTheme.textStyles.button, color = MiuixTheme.colorScheme.primary)
                }
            }
        }
        GlassDialog(
            show = installCandidate != null,
            onDismissRequest = { installCandidate = null },
            backdrop = dialogBackdrop,
            title = installCandidate?.let { stringResource(R.string.ui_confirm_install, it.metadata.version) },
            summary = stringResource(
                if (com.ringspark.app.core.legacyFirmwareErasesRecordings(ring.info))
                    R.string.ui_legacy_upgrade_precautions else R.string.ui_upgrade_precautions
            ),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(onClick = { installCandidate = null }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
                }
                GlassDialogButton(onClick = { installFirmware() }, modifier = Modifier.weight(1f), enabled = ring.phase == "connected" && !busy && installCandidate != null) {
                    Text(stringResource(R.string.ui_install_now), style = MiuixTheme.textStyles.button, color = MiuixTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.AuthInfoContent(
    activity: MainActivity,
    grants: List<AppGrant>,
    busy: Boolean,
) {
    Card {
        BasicComponent(
            title = stringResource(R.string.ui_authorized_apps),
            summary = pluralStringResource(R.plurals.ui_authorized_app_count, grants.size, grants.size),
            startAction = { Icon(MiuixIcons.Glass.PrivacySecurity, null, Modifier.size(48.dp), tint = MiuixTheme.colorScheme.primary) },
        )
    }
    if (grants.isEmpty()) {
        Card {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(MiuixIcons.Glass.ThirdPartyAppsData, null, Modifier.size(64.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Text(stringResource(R.string.ui_no_authorized_apps), style = MiuixTheme.textStyles.headline1)
                Text(stringResource(R.string.ui_authorization_explanation), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    } else {
        grants.forEach { grant ->
            val appIcon = remember(grant.packageName) {
                try { activity.packageManager.getApplicationIcon(grant.packageName).toBitmap(96, 96).asImageBitmap() }
                catch (_: PackageManager.NameNotFoundException) { null }
            }
            Card {
                BasicComponent(
                    title = grant.label,
                    summary = pluralStringResource(R.plurals.ui_permission_count, grant.scopes.size, grant.scopes.size),
                    startAction = {
                        if (appIcon != null) Icon(appIcon, null, Modifier.size(44.dp), tint = Color.Unspecified)
                        else Icon(MiuixIcons.Glass.ThirdPartyAppsData, null, Modifier.size(44.dp))
                    },
                    endActions = { Icon(MiuixIcons.Glass.SecurityAuthenticity, null, Modifier.size(24.dp), tint = MiuixTheme.colorScheme.primary) },
                )
                ArrowPreference(
                    title = stringResource(R.string.ui_manage_permissions),
                    onClick = {
                        activity.startActivity(
                            Intent(activity, GrantActivity::class.java).putExtra(GrantActivity.EXTRA_PACKAGE, grant.packageName),
                        )
                    },
                )
            }
        }
    }
    val languageTags = AppCompatDelegate.getApplicationLocales().toLanguageTags()
    Card {
        OverlayDropdownPreference(
            title = stringResource(R.string.ui_app_language),
            items = listOf(stringResource(R.string.ui_language_system), stringResource(R.string.ui_language_chinese), stringResource(R.string.ui_language_english)),
            selectedIndex = when {
                languageTags.startsWith("zh", true) -> 1
                languageTags.startsWith("en", true) -> 2
                else -> 0
            },
            enabled = !busy,
            onSelectedIndexChange = { index ->
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(listOf("", "zh-CN", "en")[index]))
            },
        )
    }
}

@Composable
private fun ColumnScope.FirmwareContent(
    ring: com.ringspark.app.core.RingSnapshot,
    state: FirmwareCatalogState,
    catalog: FirmwareCatalog,
    busy: Boolean,
    upgrading: Boolean,
    firmwareNotice: Int?,
    dialogBackdrop: top.yukonga.miuix.kmp.blur.Backdrop?,
    onInstall: (PreparedFirmware) -> Unit,
) {
    val current = ring.info?.firmwareVersion
    val selected = state.selected
    var showNotes by remember(selected?.id) { mutableStateOf(false) }
    val active = upgrading || ring.phase in setOf("upgrading", "reconnecting")
    if (active || state.downloading || firmwareNotice != null) {
        val restarting = ring.phase == "reconnecting"
        val progress = ring.firmwareProgress
        val status = when {
            active && restarting -> R.string.ui_phase_verifying
            active && progress != null -> R.string.ui_phase_updating
            active -> R.string.ui_firmware_preparing
            state.verifying -> R.string.ui_firmware_verifying
            state.downloading -> R.string.ui_firmware_downloading
            else -> firmwareNotice!!
        }
        Card {
            BasicComponent(
                title = stringResource(status),
                startAction = {
                    if (active || state.downloading) CircularProgressIndicator(size = 32.dp)
                    else Icon(
                        if (firmwareNotice == R.string.ui_upgrade_verified) MiuixIcons.Glass.Ok else MiuixIcons.Glass.Error,
                        null, Modifier.size(32.dp), tint = MiuixTheme.colorScheme.primary,
                    )
                },
                endActions = {
                    if (active && progress != null && !restarting) {
                        Text("$progress%", style = MiuixTheme.textStyles.title2)
                    }
                },
            )
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (active || state.downloading) {
                    LinearProgressIndicator(progress = if (active && !restarting) progress?.div(100f) else null)
                }
                Text(
                    stringResource(when {
                        active && restarting -> R.string.ui_firmware_restart_detail
                        active -> R.string.ui_firmware_transfer_detail
                        state.verifying -> R.string.ui_firmware_verify_detail
                        state.downloading -> R.string.ui_firmware_download_detail
                        firmwareNotice == R.string.ui_upgrade_verified -> R.string.ui_firmware_verified_detail
                        else -> R.string.ui_firmware_retry_detail
                    }),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
    Card {
        BasicComponent(
            title = stringResource(R.string.ui_current_version),
            summary = current?.substringBefore("-") ?: stringResource(R.string.ui_connect_first),
            startAction = { Icon(MiuixIcons.Glass.Device, null, Modifier.size(32.dp), tint = MiuixTheme.colorScheme.primary) },
            endActions = {
                if (state.checking) CircularProgressIndicator(size = 24.dp)
                else IconButton(onClick = { catalog.refresh() }, enabled = !busy && !state.downloading) {
                    Icon(MiuixIcons.Glass.Refresh, stringResource(R.string.ui_check_updates), Modifier.size(24.dp))
                }
            },
        )
    }
    if (selected != null) {
        Card {
            BasicComponent(
                title = stringResource(when {
                    selected.version == current -> R.string.ui_up_to_date
                    current != null && firmwareVersionIsNewer(selected.version, current) -> R.string.ui_firmware_new_version
                    else -> R.string.ui_available_versions
                }),
                startAction = { Icon(MiuixIcons.Glass.Update, null, Modifier.size(48.dp), tint = MiuixTheme.colorScheme.primary) },
            )
            OverlayDropdownPreference(
                title = stringResource(R.string.ui_version),
                items = state.releases.map { it.version },
                selectedIndex = state.releases.indexOfFirst { it.id == selected.id }.coerceAtLeast(0),
                enabled = !busy && !state.checking,
                onSelectedIndexChange = { catalog.select(state.releases[it]) },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(selected.publishedAt.take(10), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                if (state.prepared != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(MiuixIcons.Glass.SecurityAuthenticity, null, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.primary)
                        Text(stringResource(R.string.ui_verified), style = MiuixTheme.textStyles.footnote1)
                    }
                } else {
                    Text(stringResource(R.string.ui_firmware_size, selected.size / 1024), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            val ready = state.prepared
            val compatible = ready != null && ring.info?.let {
                it.model == ready.metadata.model &&
                    (ready.metadata.sourceVersions.isEmpty() || it.firmwareVersion in ready.metadata.sourceVersions)
            } == true
            val installed = selected.version == current
            val otaSupported = ring.capabilities?.features?.any { it.name == "ota" && it.major.toInt() == 1 } == true
            ConnectButton(
                stringResource(when {
                    installed -> R.string.ui_installed
                    state.verifying -> R.string.ui_firmware_verifying
                    state.downloading -> R.string.ui_firmware_downloading
                    ready == null -> R.string.ui_firmware_download
                    current == null -> R.string.ui_connect_first
                    !compatible -> R.string.ui_incompatible_firmware
                    !otaSupported -> R.string.ui_ota_unavailable
                    else -> R.string.ui_install_now
                }),
                { if (ready == null) catalog.download() else onInstall(ready) },
                Modifier.fillMaxWidth().padding(16.dp),
                enabled = !busy && !state.checking && !state.downloading && !installed &&
                    (ready == null || (ring.phase == "connected" && compatible && otaSupported)),
                primary = true,
            )
        }
        val chinese = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "zh"
        val notes = selected.releaseNotes(chinese)
        if (notes.isNotBlank()) {
            Card {
                ArrowPreference(
                    title = stringResource(R.string.ui_release_notes),
                    summary = notes.lineSequence().firstOrNull(),
                    onClick = { showNotes = true },
                )
            }
            GlassDialog(
                show = showNotes,
                backdrop = dialogBackdrop,
                onDismissRequest = { showNotes = false },
                title = stringResource(R.string.ui_release_notes),
            ) {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(notes, style = MiuixTheme.textStyles.body2)
                }
                ConnectButton(stringResource(android.R.string.ok), { showNotes = false }, Modifier.fillMaxWidth())
            }
        }
    } else if (!state.checking && state.failure == null) {
        Card { BasicComponent(title = stringResource(R.string.ui_no_firmware_releases)) }
    }
    state.failure?.let { failure ->
        Card {
            BasicComponent(
                title = stringResource(when (failure) {
                    FirmwareFailure.Check -> R.string.ui_update_check_failed
                    FirmwareFailure.Download -> R.string.ui_firmware_download_failed
                    FirmwareFailure.Verification -> R.string.ui_bundle_verification_failed
                }),
                endActions = { ConnectButton(stringResource(R.string.ui_retry), { catalog.retry() }, enabled = !busy) },
            )
        }
    }
}

@Composable
private fun ConnectButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    danger: Boolean = false,
) {
    TextButton(
        text,
        onClick,
        modifier = modifier,
        enabled = enabled,
        minHeight = 48.dp,
        colors = when {
            danger -> ButtonDefaults.textButtonColors(
                color = MiuixTheme.colorScheme.error,
                textColor = MiuixTheme.colorScheme.onError,
            )
            primary -> ButtonDefaults.textButtonColorsPrimary()
            else -> ButtonDefaults.textButtonColors()
        },
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 4.dp, bottom = 0.dp),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
internal fun Detail(title: String, value: String) {
    BasicComponent(title = title, endActions = {
        Text(value, modifier = Modifier.widthIn(max = 180.dp), style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    })
}

@Composable
private fun DeviceInfoDetails(ring: com.ringspark.app.core.RingSnapshot) {
    Card {
        Detail(stringResource(R.string.ui_battery), ring.info?.let {
            stringResource(if (it.batteryCharging) R.string.ui_battery_charging_value else R.string.ui_battery_value, it.batteryPercent.toInt())
        } ?: stringResource(R.string.ui_after_connection))
        Detail(stringResource(R.string.ui_firmware_version), ring.info?.firmwareVersion ?: stringResource(R.string.ui_unknown_value))
        Detail(stringResource(R.string.ui_available_storage), ring.info?.let { stringResource(R.string.ui_storage_value, (it.audioStorageAvailable / 1024u).toLong()) } ?: stringResource(R.string.ui_unknown_value))
        Detail(stringResource(R.string.ui_device_capabilities), ring.capabilities?.features?.size?.let { pluralStringResource(R.plurals.ui_capabilities_count, it, it) } ?: stringResource(R.string.ui_not_negotiated))
    }
}

@Composable
private fun phaseLabel(phase: String): String = stringResource(when (phase) {
    "connected" -> R.string.ui_phase_connected
    "connecting" -> R.string.ui_phase_connecting
    "scanning" -> R.string.ui_scanning
    "upgrading" -> R.string.ui_phase_updating
    "reconnecting" -> R.string.ui_phase_verifying
    "error" -> R.string.ui_phase_error
    else -> R.string.ui_phase_disconnected
})

internal fun scopeIcon(scope: String) = when (scope) {
    "info" -> MiuixIcons.Glass.Info
    "recording" -> MiuixIcons.Glass.Mic
    "audio" -> MiuixIcons.Glass.Audio
    "sensors" -> MiuixIcons.Glass.GesturePassword
    "logs" -> MiuixIcons.Glass.Log
    "time" -> MiuixIcons.Glass.ClockOutline
    "firmware" -> MiuixIcons.Glass.Update
    else -> MiuixIcons.Glass.PrivacySecurity
}

@Composable
private fun scopeLabel(scope: String): String = stringResource(when (scope) {
    "info" -> R.string.ui_scope_info
    "recording" -> R.string.ui_scope_recording
    "audio" -> R.string.ui_scope_audio
    "sensors" -> R.string.ui_scope_sensors
    "logs" -> R.string.ui_scope_logs
    "time" -> R.string.ui_scope_time
    "firmware" -> R.string.ui_scope_firmware
    else -> R.string.ui_scope_unknown
})
