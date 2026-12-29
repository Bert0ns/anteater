package io.github.bert0ns.anteater

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.core.os.BundleCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.busy
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.ranker.GROUP_CATEGORIES
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.sources.isInGallery
import io.github.bert0ns.anteater.trash.totalBytes
import io.github.bert0ns.anteater.ui.AboutPage
import io.github.bert0ns.anteater.ui.AllFilesAccess
import io.github.bert0ns.anteater.ui.AnteaterTheme
import io.github.bert0ns.anteater.ui.AppDataPage
import io.github.bert0ns.anteater.ui.AppSnackbarHost
import io.github.bert0ns.anteater.ui.AppearancePage
import io.github.bert0ns.anteater.ui.CategoryScreen
import io.github.bert0ns.anteater.ui.CleanScreen
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.ComparePage
import io.github.bert0ns.anteater.ui.CompressTab
import io.github.bert0ns.anteater.ui.CompressViewModel
import io.github.bert0ns.anteater.ui.CompressionsPage
import io.github.bert0ns.anteater.ui.DailyScanPage
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.DiagnosticsScreen
import io.github.bert0ns.anteater.ui.ExcludedFoldersPage
import io.github.bert0ns.anteater.ui.FavoriteRequestHost
import io.github.bert0ns.anteater.ui.FoldDestination
import io.github.bert0ns.anteater.ui.FoldScaffold
import io.github.bert0ns.anteater.ui.Folder
import io.github.bert0ns.anteater.ui.FreeNowDialog
import io.github.bert0ns.anteater.ui.FreeNowVisuals
import io.github.bert0ns.anteater.ui.GridColumnsState
import io.github.bert0ns.anteater.ui.Haptic
import io.github.bert0ns.anteater.ui.HapticsPage
import io.github.bert0ns.anteater.ui.HiddenFoldersPage
import io.github.bert0ns.anteater.ui.HomeReloads
import io.github.bert0ns.anteater.ui.LanguagePage
import io.github.bert0ns.anteater.ui.LicensesScreen
import io.github.bert0ns.anteater.ui.LocalCanFavorite
import io.github.bert0ns.anteater.ui.LocalFileDetails
import io.github.bert0ns.anteater.ui.LocalGridColumns
import io.github.bert0ns.anteater.ui.LocalShareThenTrash
import io.github.bert0ns.anteater.ui.OrganizeDownloadsScreen
import io.github.bert0ns.anteater.ui.PAGE_SETTLE_MILLIS
import io.github.bert0ns.anteater.ui.RetentionPage
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.SCREEN_MOTION_MS
import io.github.bert0ns.anteater.ui.ScanStatusPage
import io.github.bert0ns.anteater.ui.Screen
import io.github.bert0ns.anteater.ui.SettingsActions
import io.github.bert0ns.anteater.ui.SettingsFold
import io.github.bert0ns.anteater.ui.SettingsList
import io.github.bert0ns.anteater.ui.SharedFavoriteDialog
import io.github.bert0ns.anteater.ui.SpaceFreedScreen
import io.github.bert0ns.anteater.ui.StayedInTrashNotice
import io.github.bert0ns.anteater.ui.StorageActions
import io.github.bert0ns.anteater.ui.StorageMapScreen
import io.github.bert0ns.anteater.ui.StorageScreen
import io.github.bert0ns.anteater.ui.StorageTab
import io.github.bert0ns.anteater.ui.ThresholdsScreen
import io.github.bert0ns.anteater.ui.TrashScreen
import io.github.bert0ns.anteater.ui.WithHaptics
import io.github.bert0ns.anteater.ui.allFilesAccessSettings
import io.github.bert0ns.anteater.ui.applySystemBarStyle
import io.github.bert0ns.anteater.ui.destinationColors
import io.github.bert0ns.anteater.ui.freeNowBytes
import io.github.bert0ns.anteater.ui.icon
import io.github.bert0ns.anteater.ui.ignoringTaps
import io.github.bert0ns.anteater.ui.inSettings
import io.github.bert0ns.anteater.ui.isDark
import io.github.bert0ns.anteater.ui.isOpenFold
import io.github.bert0ns.anteater.ui.isReducedMotion
import io.github.bert0ns.anteater.ui.label
import io.github.bert0ns.anteater.ui.navigationColors
import io.github.bert0ns.anteater.ui.readFileDetails
import io.github.bert0ns.anteater.ui.readableWidth
import io.github.bert0ns.anteater.ui.rememberCanPlay
import io.github.bert0ns.anteater.ui.rememberHeat
import io.github.bert0ns.anteater.ui.settingsTitle
import io.github.bert0ns.anteater.ui.showFreeNow
import io.github.bert0ns.anteater.ui.trailHue
import io.github.bert0ns.anteater.widget.publishWidgetPreviews
import io.github.bert0ns.anteater.widget.updatePlacedWidgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

interface Permissions {
    fun hasAllFilesAccess(): Boolean
    fun hasNotificationPermission(context: Context): Boolean
}

internal object DefaultPermissions : Permissions {
    override fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    override fun hasNotificationPermission(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

/** Where a tap on a notification leads: the scan's to Clean, the compression's to the queue. */
internal enum class NotificationTap { Clean, Compressions }

class MainActivity : ComponentActivity() {
    val model: ReviewViewModel by viewModels()

    /** Checked again on every resume: the user grants it in the system settings, outside the app. */
    private var hasAllFilesAccess by mutableStateOf(false)

    /** The last tap that came without All files access, opened once it is granted: a page read before finds no file on the phone. */
    private var asked: Intent? = null

    /** Whether the permission page should explain the first scan. */
    private var firstScanAhead by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            lifecycleScope.launch(Dispatchers.IO) { publishWidgetPreviews(applicationContext) }
        }
        if (savedInstanceState != null) {
            hasAllFilesAccess = savedInstanceState.getBoolean(KEY_ALL_FILES_ACCESS, false)
            asked = BundleCompat.getParcelable(savedInstanceState, KEY_ASKED, Intent::class.java)
        } else {
            // Not on a recreation: the user may have moved on since the tap. A tap on an activity Android destroyed in the
            // background reaches onNewIntent once it is recreated.
            openAskedDestination(intent)
        }
        enableEdgeToEdge()
        setContent {
            val state = model.state.collectAsStateWithLifecycle()
            val themeMode by remember(state) { derivedStateOf { state.value.themeMode } }
            val dynamicColor by remember(state) { derivedStateOf { state.value.dynamicColor } }
            val dark = themeMode.isDark(isSystemInDarkTheme())
            LaunchedEffect(dark) { applySystemBarStyle(dark) }
            AnteaterTheme(dark = dark, dynamicColor = dynamicColor) {
                if (hasAllFilesAccess) {
                    App(model = model)
                } else {
                    Scaffold { padding ->
                        val app = application as AnteaterApp
                        AllFilesAccess(
                            onGrant = { startActivity(allFilesAccessSettings(this)) },
                            retentionDays = app.trashRetention.days,
                            firstScanAhead = firstScanAhead,
                            modifier = Modifier.padding(padding),
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openAskedDestination(intent)
    }

    /** Goes where the notification ([opening]) or the widget ([linking]) the user tapped asks to. Any other intent leaves the screen as it is. */
    private fun openAskedDestination(intent: Intent) {
        // Reopened from Recents, Android gives the activity the intent of a tap already followed.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val link = intent.data?.takeIf { it.scheme == LINK_SCHEME }
        val name = intent.getStringExtra(EXTRA_DESTINATION)
        if (link == null && name == null) {
            // Opened from its icon, the app forgets a tap that still waits for the access.
            asked = null
            return
        }
        if (!permissions.hasAllFilesAccess()) {
            asked = Intent().setData(link).putExtra(EXTRA_DESTINATION, name)
            return
        }
        asked = null
        // A name of a version before this one, such as "Compress", opens Clean.
        if (link != null) openLink(link) else model.openFromNotification(compressions = name == NotificationTap.Compressions.name)
    }

    /**
     * Follows a [linking] intent or a static launcher shortcut. Any app can send one, so an unknown destination or tab
     * opens Clean, and an unknown category opens its tab.
     */
    private fun openLink(link: Uri) {
        when (link.authority) {
            "storage" -> model.selectDestination(Destination.Storage)
            "trash" -> model.selectDestination(Destination.Trash)
            "clean" -> {
                val names = link.pathSegments
                if (names.isEmpty()) {
                    model.selectDestination(Destination.Clean)
                } else {
                    val tab = CleanTab.entries.firstOrNull { it.name == names.getOrNull(0) }
                        ?: return model.openFromNotification(compressions = false)
                    model.openFromLink(tab, Category.entries.firstOrNull { it.value == names.getOrNull(1) })
                }
            }
            else -> model.openFromNotification(compressions = false)
        }
    }

    override fun onResume() {
        super.onResume()
        (application as AnteaterApp).favoritesCache.invalidate()
        val granted = permissions.hasAllFilesAccess()
        if (granted && !hasAllFilesAccess) {
            model.refreshAfterAccessGranted()
        }
        if (granted) asked?.let(::openAskedDestination)
        if (!granted || !hasAllFilesAccess) {
            // A widget says when the access is missing, and no figure changes with it.
            lifecycleScope.launch(Dispatchers.IO) { updatePlacedWidgets(applicationContext) }
        }
        hasAllFilesAccess = granted
        if (!granted) {
            lifecycleScope.launch {
                firstScanAhead = Indexing.firstScanAhead(this@MainActivity)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ALL_FILES_ACCESS, hasAllFilesAccess)
        outState.putParcelable(KEY_ASKED, asked)
    }

    companion object {
        private const val KEY_ALL_FILES_ACCESS = "all_files_access"
        private const val KEY_ASKED = "asked"
        internal const val EXTRA_DESTINATION = "destination"
        private const val LINK_SCHEME = "anteater"
        internal var permissions: Permissions = DefaultPermissions

        internal fun resetPermissions() {
            permissions = DefaultPermissions
        }

        /** What a tap on a notification does: shows what [tap] leads to in the activity already open, or in a new one. */
        internal fun opening(context: Context, tap: NotificationTap): PendingIntent {
            val intent = reusing(context).putExtra(EXTRA_DESTINATION, tap.name)
            // A request code of its own: intents that differ only in extras would share one PendingIntent.
            return PendingIntent.getActivity(context, tap.ordinal, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /**
         * What a tap on a widget starts: [tab] of Clean, or its [category]. The target is in the data URI, because intents
         * that differ only in extras would share one PendingIntent.
         */
        internal fun linking(context: Context, tab: CleanTab, category: Category? = null): Intent {
            val link = Uri.Builder().scheme(LINK_SCHEME).authority("clean").appendPath(tab.name)
            category?.let { link.appendPath(it.value) }
            return reusing(context).setData(link.build())
        }

        /** Shows the activity already open, or a new one. */
        private fun reusing(context: Context) = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

@Composable
fun App(model: ReviewViewModel = viewModel()) {
    val state = model.state.collectAsStateWithLifecycle()
    val hapticsEnabled by remember(state) { derivedStateOf { state.value.hapticsEnabled } }
    val resolver = LocalContext.current.contentResolver
    WithHaptics(hapticsEnabled) {
        // The heart of the full size view is off for a file MediaStore does not index (#524).
        val canFavorite = remember(resolver) { suspend { path: String -> isInGallery(resolver, path) } }
        // What the sheet of a file's details reads (#568).
        val context = LocalContext.current.applicationContext
        val app = context as AnteaterApp
        val details = remember(context, resolver) { suspend { file: String, original: String -> readFileDetails(file, original, app.index, resolver) } }
        val gridColumns = remember(app.gridColumns) {
            GridColumnsState(
                phoneInitial = app.gridColumns.columns(openFold = false),
                openFoldInitial = app.gridColumns.columns(openFold = true),
                onPersist = { openFold, count -> app.gridColumns.setColumns(openFold, count) },
            )
        }
        CompositionLocalProvider(
            LocalCanFavorite provides canFavorite,
            LocalFileDetails provides details,
            LocalShareThenTrash provides model.shareThenTrash,
            LocalGridColumns provides gridColumns,
        ) {
            AppContent(model = model)
        }
    }
}

/**
 * What the snackbar after an applied page says. The size too: with no dialog before it, the snackbar is where the user
 * reads what the page freed, and the space in "190 MB" does not break. A page with nothing marked was only kept; one
 * whose moves all failed says that, and not "0 images kept".
 */
internal fun appliedMessage(context: Context, decision: Decision): String {
    val resources = context.resources
    val size = Formatter.formatShortFileSize(context, decision.trashed.sumOf { it.size }).replace(' ', '\u00A0')
    // The other app may not be done, so the message points at the way back.
    if (decision.afterShare && decision.trashed.isNotEmpty()) return resources.getString(R.string.shared_trashed_snackbar, size)
    // "File" once a video or a file is among them: "image" would be wrong.
    val files = (decision.trashed + decision.kept + decision.failed).any { it.mediaType != MediaType.IMAGE }
    return listOfNotNull(
        decision.trashed.takeIf { it.isNotEmpty() }?.let { resources.getQuantityString(if (files) R.plurals.trashed_files_snackbar else R.plurals.trashed_snackbar, it.size, it.size, size) },
        if (decision.trashed.isEmpty() && decision.failed.isEmpty()) resources.getQuantityString(if (files) R.plurals.kept_files_snackbar else R.plurals.kept_snackbar, decision.kept.size, decision.kept.size) else null,
        decision.failed.takeIf { it.isNotEmpty() }?.let { resources.getQuantityString(if (files) R.plurals.not_moved_files_snackbar else R.plurals.not_moved_snackbar, it.size, it.size) },
    ).joinToString(". ")
}

/**
 * What the snackbar says about the files a restore or an undo left in the trash: "file" once a video or a file is among them,
 * and its own reason for those [elsewhere], refused because their path is on another volume.
 */
internal fun stayedMessage(context: Context, stayed: List<MediaRef>, elsewhere: List<MediaRef>): String {
    val resources = context.resources
    val taken = stayed - elsewhere.toSet()
    return listOfNotNull(
        taken.takeIf { it.isNotEmpty() }?.let {
            val plural = if (it.any { ref -> ref.mediaType != MediaType.IMAGE }) R.plurals.stayed_in_trash_files_snackbar else R.plurals.stayed_in_trash_snackbar
            resources.getQuantityString(plural, it.size, it.size)
        },
        elsewhere.takeIf { it.isNotEmpty() }?.let { resources.getQuantityString(R.plurals.stayed_elsewhere_snackbar, it.size, it.size) },
    ).joinToString(". ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppContent(model: ReviewViewModel) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val state by model.state.collectAsStateWithLifecycle()
    val compressModel: CompressViewModel = viewModel()
    val batches by compressModel.batches.state.collectAsStateWithLifecycle()
    // Its previews stop when the compare page is left, not when the phone turns or the Fold opens. A notification's page
    // over it keeps it, to go back to, until no Back leads there: that can happen with the same screen on show.
    val comparing = state.screen == Screen.Compare || Screen.Compare in state.returnTo
    LaunchedEffect(state.screen, comparing) { if (!comparing) compressModel.closeCompare() }
    // A second tap on "Compress" must not reach the list drawn under it.
    var settling by remember { mutableStateOf(false) }
    LaunchedEffect(settling) {
        if (settling) {
            delay(PAGE_SETTLE_MILLIS)
            settling = false
        }
    }
    val compressing = batches.busy
    val progress by remember { Indexing.progress(context) }.collectAsStateWithLifecycle(null)
    val scheduledScan by remember { Indexing.scheduled(context) }.collectAsStateWithLifecycle(emptyList())
    // Seeded from the setting, so the Settings switch does not flash off while WorkManager answers after a rotation.
    val dailyScan by remember { Indexing.daily(context) }.collectAsStateWithLifecycle(remember { (context.applicationContext as AnteaterApp).dailyScan.let { if (it.enabled) DailyScan(it.at, it.charging) else null } })
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    FavoriteRequestHost()
    // "Move to trash after sharing" waits for the user to come back from the other app.
    LifecycleResumeEffect(model) {
        model.shareThenTrash.resumed()
        onPauseOrDispose { model.shareThenTrash.paused() }
    }
    state.sharedFavorite?.let { SharedFavoriteDialog(it, state.retentionDays, model::confirmSharedFavorite, model::cancelSharedFavorite) }
    val app = context.applicationContext as AnteaterApp
    // Opening the app starts no scan: the daily one and "Scan now" do (design §4).
    LaunchedEffect(Unit) {
        Indexing.schedulePeriodic(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!MainActivity.permissions.hasNotificationPermission(context) && !app.notificationPreferences.permissionRequested) {
                app.notificationPreferences.permissionRequested = true
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    val openFold = isOpenFold()
    LaunchedEffect(openFold) { model.showPanel(openFold) }
    // The home and the thresholds read the whole index, so they reload when a scan ends or a phase that can add
    // candidates is over: the candidates of the early detectors still show while the embeddings are computed.
    val reloads = remember { HomeReloads() }
    LaunchedEffect(progress == null, progress?.step, progress?.kind) {
        val reload = reloads.next(progress?.step, progress?.kind ?: ScanKind.IMAGES)
        if (reload && (state.screen == Screen.Home || (openFold && state.screen is Screen.Category))) model.refresh()
        if (reload && state.screen == Screen.Storage) model.reloadStorage()
        if (state.destination == Destination.Settings) model.reloadSettings() // at each step: the embeddings change their count
        if (reload && (state.screen == Screen.Thresholds || openFold && state.screen == Screen.Settings)) model.reloadThresholds()
    }
    // A batch that starts takes its files out of what can be compressed, and one that ends replaces them.
    LaunchedEffect(batches.map { it.id to (it.state is BatchState.Finished) }) { if (state.screen == Screen.Storage) model.reloadStorage() }
    // Warm Storage and Trash caches quietly after Clean finishes its initial load so first navigation is instant.
    LaunchedEffect(state.cleanLoaded, state.indexEmpty) {
        if (state.cleanLoaded && !state.indexEmpty) {
            delay(250)
            model.prewarm()
        }
    }
    // The open Fold shows the thresholds beside the list of Settings before an entry is picked.
    LaunchedEffect(openFold, state.screen) { if (openFold && state.screen == Screen.Settings) model.reloadThresholds() }
    // Only observe whether Storage has an active selection so tab/filter switches inside Storage do not recompose AppContent.
    val selectionEmpty by remember(model) {
        model.storagePage.state.map { it.selected.isEmpty() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = true)
    var wasOpenFold by remember { mutableStateOf(openFold) }
    LaunchedEffect(openFold, state.screen, state.loading, state.cleanTab, state.categories, state.videoCategories, state.audioCategories, state.fileCategories, state.videoScanRan) {
        if (openFold && state.screen == Screen.Home && !state.loading) {
            model.ensureFoldCategory()
        }
        if (wasOpenFold && !openFold) {
            model.collapseFromFold()
        }
        wasOpenFold = openFold
    }
    val decision = state.lastDecision
    val trashedMessage = decision?.let { appliedMessage(context, it) }
    val undo = stringResource(R.string.undo)
    // A page that trashed more than 1 GB offers to delete it for good now, after a dialog (§9).
    val freeNowLabel = decision?.let(::freeNowBytes)?.let { stringResource(R.string.free_now, Formatter.formatShortFileSize(context, it)) }
    // Material's own time for a long snackbar, which the accessibility settings can lengthen.
    val accessibility = LocalAccessibilityManager.current
    val freeNowTimeout = accessibility?.calculateRecommendedTimeoutMillis(10_000, containsIcons = true, containsText = true, containsControls = true) ?: 10_000
    LaunchedEffect(decision) {
        if (decision == null || trashedMessage == null) return@LaunchedEffect
        val result = if (freeNowLabel == null) {
            snackbar.showSnackbar(trashedMessage, undo, withDismissAction = true, duration = SnackbarDuration.Long)
        } else {
            snackbar.showFreeNow(FreeNowVisuals(decision, trashedMessage, undo, freeNowLabel) { model.askFreeNow(decision) }, freeNowTimeout) { state.freeNow?.decision == decision }
        }
        if (result == SnackbarResult.ActionPerformed) {
            haptics.performHapticFeedback(Haptic.TICK.type)
            model.undo(decision)
        } else {
            model.dismissUndo(decision)
        }
    }
    state.freeNow?.let { asked ->
        FreeNowDialog(asked.items, onConfirm = {
            snackbar.currentSnackbarData?.takeIf { (it.visuals as? FreeNowVisuals)?.decision == asked.decision }?.dismiss()
            model.confirmFreeNow()
        }, onDismiss = model::cancelFreeNow)
    }
    val stayed = state.stayedInTrash
    val stayedMessage = if (stayed.isEmpty()) null else stayedMessage(context, stayed, state.stayedElsewhere)
    LaunchedEffect(stayed) {
        if (stayedMessage == null) return@LaunchedEffect
        snackbar.showSnackbar(stayedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissStayedInTrash(stayed)
    }
    StayedInTrashNotice(compressModel, state.screen == Screen.Compressions, snackbar)
    val changeFailed = state.changeFailed
    val changeFailedMessage = stringResource(R.string.change_failed_snackbar)
    LaunchedEffect(changeFailed) {
        if (!changeFailed) return@LaunchedEffect
        snackbar.showSnackbar(changeFailedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissChangeFailed()
    }
    val favoriteAppeared = state.favoriteAppeared
    val favoriteAppearedPhotos = stringResource(R.string.favorite_appeared_snackbar)
    val favoriteAppearedVideos = stringResource(R.string.favorite_appeared_videos_snackbar)
    LaunchedEffect(favoriteAppeared) {
        if (!favoriteAppeared) return@LaunchedEffect
        val videos = (state.screen == Screen.Storage && model.storagePage.state.value.tab == StorageTab.VIDEOS) ||
            (state.screen as? Screen.Category)?.mediaType == MediaType.VIDEO
        snackbar.showSnackbar(
            if (videos) favoriteAppearedVideos else favoriteAppearedPhotos,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        model.dismissFavoriteAppeared()
    }
    val copiesGone = state.copiesGone
    val copiesGoneMessage = stringResource(R.string.copies_gone_snackbar)
    LaunchedEffect(copiesGone) {
        if (!copiesGone) return@LaunchedEffect
        snackbar.showSnackbar(copiesGoneMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissCopiesGone()
    }
    val exclusion = state.lastExclusion
    val excludedMessage = exclusion?.let { stringResource(R.string.excluded_folder_snackbar, File(it).name) }
    LaunchedEffect(exclusion) {
        if (exclusion == null || excludedMessage == null) return@LaunchedEffect
        val result = snackbar.showSnackbar(excludedMessage, undo, withDismissAction = true, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) {
            haptics.performHapticFeedback(Haptic.TICK.type)
            model.undoExclusion()
        } else {
            model.dismissExclusion(exclusion)
        }
    }
    val restore = state.lastRestore
    val restoredMessage = restore?.let {
        pluralStringResource(R.plurals.trash_restored_snackbar, it.restored.size, it.restored.size)
    }
    LaunchedEffect(restore) {
        if (restore == null || restoredMessage == null) return@LaunchedEffect
        val result = snackbar.showSnackbar(restoredMessage, undo, withDismissAction = true, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) {
            haptics.performHapticFeedback(Haptic.TICK.type)
            model.undoRestore(restore)
        } else {
            model.dismissRestoreUndo(restore)
        }
    }
    val deleteFailed = state.deleteFailedCount
    val deleteFailedMessage = if (deleteFailed > 0) pluralStringResource(R.plurals.trash_delete_failed_snackbar, deleteFailed, deleteFailed) else null
    LaunchedEffect(deleteFailed) {
        if (deleteFailedMessage == null) return@LaunchedEffect
        snackbar.showSnackbar(deleteFailedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissDeleteFailed()
    }
    val undoRestoreFailed = state.undoRestoreFailedCount
    val undoRestoreFailedMessage = if (undoRestoreFailed > 0) pluralStringResource(R.plurals.trash_undo_restore_failed_snackbar, undoRestoreFailed, undoRestoreFailed) else null
    LaunchedEffect(undoRestoreFailed) {
        if (undoRestoreFailedMessage == null) return@LaunchedEffect
        snackbar.showSnackbar(undoRestoreFailedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissUndoRestoreFailed()
    }
    // On the open Fold a category shows beside the list, which is where Back would lead. A page a notification opened over
    // another one still goes back to it.
    val atRoot = state.returnTo.isEmpty() && (state.screen == Screen.Home || openFold && state.screen is Screen.Category)
    PredictiveBackHandler(!atRoot) { progress ->
        try {
            progress.collect { }
            model.back(besideList = openFold)
        } catch (_: CancellationException) {
            // Back gesture cancelled; stay on the current screen.
        }
    }
    val screen = state.screen
    val saveable = rememberSaveableStateHolder()
    val itemColors = destinationColors()
    val storageActions = remember(model, compressModel) {
        StorageActions(
            onOpenSettings = model::openSettings,
            onFolders = { model.openStorageMap() },
            onOrganizeDownloads = { model.openOrganizeDownloads() },
            onTab = model.storagePage::selectTab,
            onFilter = model.storagePage::setFilter,
            onSource = model.storagePage::setSource,
            onKind = model.storagePage::setKind,
            onOrder = model::setStorageOrder,
            onPage = model.storagePage::showPage,
            onToggle = model.storagePage::toggle,
            onSelectPage = model.storagePage::selectPage,
            onClearSelection = model.storagePage::clearSelection,
            onApply = { paths, trash -> model.applyStorage(paths, trash) },
            onCompress = { tab, paths ->
                compressModel.select(if (tab == StorageTab.VIDEOS) CompressTab.VIDEOS else CompressTab.PHOTOS, paths)
                model.openOverStorage(Screen.Compare)
            },
            onExcludeFolder = { model.excludeFolder(it) },
            onFavorite = model::setFavorite,
            onOpenQueue = { model.openOverStorage(Screen.Compressions) },
            onPause = compressModel.batches::pause,
            onResume = compressModel.batches::resume,
        )
    }
    val settingsActions = remember(model) {
        SettingsActions(
            onOpen = model::openSettingsPage,
            onLicenses = model::openLicenses,
            onRetention = model::chooseRetention,
            onConfirmRetention = model::confirmRetention,
            onCancelRetention = model::cancelRetention,
            onRemoveExcludedFolder = model::removeExcludedFolder,
            onHiddenFolder = model::setHiddenFolder,
            onDeleteEmbeddings = model::deleteEmbeddings,
            onHaptics = model::setHaptics,
            onThemeMode = model::setThemeMode,
            onDynamicColor = model::setDynamicColor,
            onDaily = { if (it) Indexing.turnOnDaily(context) else Indexing.turnOffDaily(context) },
            onChangeDaily = { at, charging -> Indexing.scheduleDaily(context, at, charging) },
            onImagesAtNight = model::setImagesAtNight,
            onVideosAtNight = model::setVideosAtNight,
        )
    }
    val heat = rememberHeat(running = progress != null)
    // The movable content below is made once, so what it reads must be a State: a plain value would stay the first one.
    val currentOpenFold by rememberUpdatedState(openFold)
    val currentHeat by rememberUpdatedState(heat)
    // Movable so opening, rotating or closing the Fold keeps the review page's scroll, full-size viewer and dialogs.
    // Outside the pages: a notification's page replaces the category, and Back returns to the full size view.
    val fullSize = rememberSaveable { mutableStateOf<String?>(null) }
    var fullSizeIn by rememberSaveable { mutableStateOf<String?>(null) }
    // Incremented when the user re-taps the active destination so its active list or grid scrolls back to item 0.
    var scrollToTopCounts by remember { mutableStateOf(emptyMap<Destination, Int>()) }
    val onSelectDestination: (Destination) -> Unit = { destination ->
        if (destination == state.destination) {
            scrollToTopCounts = scrollToTopCounts + (destination to (scrollToTopCounts[destination] ?: 0) + 1)
        }
        model.selectDestination(destination)
    }
    val categoryContent = remember {
        movableContentOf {
            val categoryScreen = state.screen as? Screen.Category ?: return@movableContentOf
            // A widget's link can put another category in place of this one, which may hold the same file.
            LaunchedEffect(categoryScreen) {
                if (fullSizeIn != categoryScreen.toString()) fullSize.value = null
                fullSizeIn = categoryScreen.toString()
            }
            CategoryScreen(
                state.page,
                state.categoryTotal,
                state.marked,
                categoryScreen.category in GROUP_CATEGORIES,
                { model.toggle(it, categoryScreen) },
                { toTrash, toKeep -> model.applyPage(toTrash, toKeep, categoryScreen) },
                { model.skip(it, categoryScreen) },
                snackbar = snackbar,
                onExcludeFolder = model::excludeFolder,
                onFavorite = model::setFavorite,
                reviewOrder = state.reviewOrder,
                retentionDays = state.retentionDays,
                loading = state.loading,
                mediaType = categoryScreen.mediaType,
                category = categoryScreen.category,
                canPlay = rememberCanPlay(categoryScreen.mediaType == MediaType.VIDEO),
                pageTurn = state.pageTurn,
                pageNumber = state.pageNumber,
                pageCount = state.pageCount,
                onBack = model::back,
                onReviewOrder = { model.setReviewOrder(it, categoryScreen) },
                onKeepAll = { model.keep(it, categoryScreen) },
                end = state.end,
                onUndoCategory = { model.undoCategory(state.pageTurn, categoryScreen) },
                onNext = { model.openNext(state.pageTurn, it, categoryScreen) },
                onLeave = { model.leaveEnd(it, categoryScreen) },
                onReviewAgain = { model.reviewAgain(categoryScreen) },
                showBack = !currentOpenFold,
                initialScrollIndex = state.categoryScrollIndex,
                onScrollChanged = { index -> model.saveCategoryScroll(index, categoryScreen) },
                onScrollPosition = { index -> model.recordCategoryScroll(index, categoryScreen, state.pageTurn) },
                onTouch = { model.touchCategory(categoryScreen) },
                fullSizeState = fullSize,
                scrollToTop = scrollToTopCounts[Destination.Clean] ?: 0,
            )
        }
    }

    /** A page of Settings, alone on the phone and beside the list on the open Fold. */
    val settingsPage: @Composable (Screen, Modifier) -> Unit = { page, modifier ->
        when (page) {
            Screen.Thresholds -> ThresholdsScreen(
                state.thresholds,
                state.thresholdCounts,
                state.defaultCounts,
                model::setThreshold,
                model::resetThresholds,
                modifier,
                videoThresholds = state.videoThresholds,
                videoCounts = state.videoThresholdCounts,
                videoDefaultCounts = state.videoDefaultCounts,
                onChangeVideo = model::setVideoThreshold,
                onPreset = model::applyPreset,
                audioThresholds = state.audioThresholds,
                audioCounts = state.audioThresholdCounts,
                audioDefaultCounts = state.audioDefaultCounts,
                onChangeAudio = model::setAudioThreshold,
            )
            Screen.ExcludedFolders -> ExcludedFoldersPage(state.excludedFolders, settingsActions.onRemoveExcludedFolder, modifier)
            Screen.HiddenFolders -> HiddenFoldersPage(state, settingsActions.onHiddenFolder, modifier)
            Screen.DailyScan -> DailyScanPage(dailyScan, state.imagesAtNight, state.videosAtNight, settingsActions, modifier)
            Screen.ScanStatus -> ScanStatusPage(state, modifier)
            Screen.Retention -> RetentionPage(state.retentionDays, state.pendingRetention, settingsActions, modifier)
            Screen.SpaceFreed -> SpaceFreedScreen(state.spaceFreed, modifier)
            Screen.OrganizeDownloads -> OrganizeDownloadsScreen(busy = progress != null || batches.busy, snackbar, model::refresh, modifier)
            Screen.AppData -> AppDataPage(state.embeddingCount, state.storage, scanning = progress != null, settingsActions.onDeleteEmbeddings, modifier)
            Screen.Language -> LanguagePage(modifier)
            Screen.Appearance -> AppearancePage(state.themeMode, state.dynamicColor, settingsActions.onThemeMode, settingsActions.onDynamicColor, modifier)
            Screen.Haptics -> HapticsPage(state.hapticsEnabled, settingsActions.onHaptics, modifier)
            Screen.Diagnostics -> DiagnosticsScreen(state.diagnostics, modifier)
            Screen.About -> AboutPage(settingsActions.onLicenses, modifier)
            Screen.Licenses -> LicensesScreen(modifier)
            Screen.Settings -> SettingsList(state, dailyScan, settingsActions, modifier)
            Screen.Home, is Screen.Category, Screen.Storage, Screen.Compare, Screen.Compressions, Screen.StorageMap, Screen.Trash -> Unit
        }
    }
    // Movable so opening or closing the Fold keeps the active page's composition and scroll state.
    val pageContent = remember {
        movableContentOf {
            val currentScreen = state.screen
            val isCompressing = batches.busy
            val foldOpen = currentOpenFold
            val isClean = currentScreen == Screen.Home || (foldOpen && currentScreen is Screen.Category)
            // "Organize Downloads" is a page of Settings or of Storage, by where it was opened from.
            val besideSettings = foldOpen && state.destination == Destination.Settings
            val titled = !besideSettings && (currentScreen.inSettings || currentScreen == Screen.StorageMap || currentScreen == Screen.OrganizeDownloads)
            Scaffold(
                // Clean, the category screen, Storage and the trash have their own host, above the action bar.
                snackbarHost = { if (!isClean && currentScreen !is Screen.Category && currentScreen != Screen.Storage && currentScreen != Screen.Trash) AppSnackbarHost(snackbar) },
                topBar = topBar@{
                    // The other pages have their own header.
                    if (!titled) return@topBar
                    TopAppBar(
                        title = {
                            Text(
                                when (currentScreen) {
                                    // Zoomed in, the folder's name, so Back has a visible target.
                                    Screen.StorageMap -> state.storageMap.takeIf { it.size > 1 }?.last()?.name ?: stringResource(R.string.storage_map)
                                    Screen.OrganizeDownloads -> stringResource(R.string.organize_downloads)
                                    else -> settingsTitle(currentScreen)
                                },
                                // A folder's name is the user's, and can be long: it shrinks before it is cut.
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize),
                            )
                        },
                        navigationIcon = {
                            IconButton({ model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                        },
                    )
                },
            ) { padding ->
                val ownInsets = isClean || currentScreen == Screen.Trash || besideSettings
                val reduced = isReducedMotion()
                var lastFoldOpen by remember { mutableStateOf(foldOpen) }
                val foldChanged = foldOpen != lastFoldOpen
                SideEffect { lastFoldOpen = foldOpen }
                val slot = when {
                    isClean -> ScreenSlot.Clean
                    besideSettings -> ScreenSlot.SettingsFold
                    currentScreen is Screen.Category -> ScreenSlot.Category
                    else -> ScreenSlot.Page(currentScreen)
                }
                val screenAlpha = remember { Animatable(1f) }
                var lastSlot by remember { mutableStateOf(slot) }
                LaunchedEffect(slot) {
                    val changed = slot != lastSlot
                    lastSlot = slot
                    if (!changed || reduced || foldChanged) {
                        screenAlpha.snapTo(1f)
                    } else {
                        screenAlpha.snapTo(0f)
                        screenAlpha.animateTo(1f, tween(SCREEN_MOTION_MS))
                    }
                }
                Box(Modifier.fillMaxSize().then(if (ownInsets) Modifier else Modifier.padding(padding))) {
                    val body: @Composable () -> Unit = {
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = screenAlpha.value }) {
                            when (slot) {
                                ScreenSlot.Clean -> CleanScreen(
                                    state = state,
                                    progress = progress,
                                    heat = currentHeat,
                                    compressing = isCompressing,
                                    scheduled = scheduledScan,
                                    daily = dailyScan,
                                    openFold = foldOpen,
                                    onSelectTab = { model.selectCleanTab(it, openFold = foldOpen) },
                                    onOpenCategory = { category, mediaType -> model.open(category, mediaType, touched = true) },
                                    onScanImages = { Indexing.scanNow(context) },
                                    onScanVideos = { Indexing.scanVideos(context) },
                                    onStopScan = { scope.launch { Indexing.stop(context) } },
                                    onScheduleScan = { kind, at, charging -> Indexing.schedule(context, at, kind, charging) },
                                    onCancelSchedule = { Indexing.cancelSchedule(context, it) },
                                    onToggleDaily = settingsActions.onDaily,
                                    onOpenDaily = { model.openSettingsPage(Screen.DailyScan) },
                                    onOpenTrash = model::openTrash,
                                    onOpenSettings = model::openSettings,
                                    onTogglePanelFolded = model::togglePanelFolded,
                                    onOpenStorage = { model.selectDestination(Destination.Storage) },
                                    onOpenSpaceFreed = model::openSpaceFreed,
                                    snackbar = snackbar,
                                    scrollToTop = scrollToTopCounts[Destination.Clean] ?: 0,
                                    categoryDetail = { categoryContent() },
                                )
                                ScreenSlot.SettingsFold -> SettingsFold(
                                    state,
                                    dailyScan,
                                    onToggleFold = model::togglePanelFolded,
                                    onOpen = model::openSettingsPage,
                                    onBack = { model.back() },
                                ) { settingsPage(it, Modifier) }
                                ScreenSlot.Category -> categoryContent()
                                is ScreenSlot.Page -> when (val page = slot.screen) {
                                    // Shown above.
                                    Screen.Home, is Screen.Category -> Unit
                                    Screen.Storage -> StorageScreenHost(
                                        model = model,
                                        actions = storageActions,
                                        modifier = Modifier.fillMaxSize().ignoringTaps(settling),
                                        snackbar = snackbar,
                                        retentionDays = state.retentionDays,
                                        loading = state.loading,
                                        batches = batches,
                                        scrollToTop = scrollToTopCounts[Destination.Storage] ?: 0,
                                    )
                                    Screen.Trash -> TrashScreen(
                                        state.trashed,
                                        state.selected,
                                        model::select,
                                        model::selectAll,
                                        model::restoreTrashItems,
                                        model::deleteFromTrash,
                                        loading = state.loading,
                                        retentionDays = state.retentionDays,
                                        spaceFreedBytes = state.spaceFreed?.totalBytes(),
                                        onOpenSpaceFreed = model::openSpaceFreed,
                                        openDay = state.trashDay,
                                        onOpenDay = model::openTrashDay,
                                        onTouchDay = model::touchTrashDay,
                                        activeTab = state.trashTab,
                                        onSelectTab = model::selectTrashTab,
                                        onClearSelection = model::clearTrashSelection,
                                        panelFolded = state.panelFolded,
                                        onTogglePanelFolded = model::togglePanelFolded,
                                        onOpenSettings = model::openSettings,
                                        snackbar = snackbar,
                                        days = state.trashDays,
                                        expiry = state.trashExpiry,
                                        today = state.trashToday,
                                        now = state.trashNow,
                                        onClockChange = model::refreshTrashClock,
                                        scrollToTop = scrollToTopCounts[Destination.Trash] ?: 0,
                                    )
                                    Screen.Compare -> ComparePage(
                                        compressModel,
                                        progress,
                                        onClose = { model.closeOverStorage(Screen.Compare) },
                                        onConfirmed = {
                                            settling = true
                                            model.storagePage.clearSelection()
                                            model.closeOverStorage(Screen.Compare)
                                        },
                                    )
                                    Screen.Compressions -> CompressionsPage(compressModel, progress, onBack = { model.back() })
                                    Screen.StorageMap -> StorageMapScreen(
                                        currentFolder = state.storageMap.lastOrNull() ?: Folder.EMPTY,
                                        baseHue = trailHue(state.storageMap),
                                        onZoomIn = model::zoomStorageMap,
                                        onExclude = { model.excludeFolder(it.path) },
                                        atRoot = state.storageMap.size <= 1,
                                    )
                                    Screen.Settings, Screen.Thresholds, Screen.ExcludedFolders, Screen.HiddenFolders, Screen.DailyScan, Screen.ScanStatus,
                                    Screen.Retention, Screen.SpaceFreed, Screen.OrganizeDownloads, Screen.AppData, Screen.Language, Screen.Appearance, Screen.Haptics,
                                    Screen.Diagnostics, Screen.About, Screen.Licenses,
                                    -> settingsPage(page, Modifier.readableWidth())
                                }
                            }
                        }
                    }
                    // Each destination keeps its scroll positions while the user is elsewhere, and Storage while in "Folders".
                    // Settings on the open Fold is one composition for all its pages, so the key stays theirs.
                    val kept = when (slot) {
                        ScreenSlot.Clean -> Destination.Clean.name
                        ScreenSlot.SettingsFold -> Destination.Settings.name
                        ScreenSlot.Category -> null
                        is ScreenSlot.Page -> when (slot.screen) {
                            Screen.Settings -> Destination.Settings.name
                            Screen.Storage -> Destination.Storage.name
                            Screen.Trash -> Destination.Trash.name
                            else -> null
                        }
                    }
                    if (kept == null) body() else saveable.SaveableStateProvider(kept, body)
                    // Overlay the loading bar after a short grace delay so fast switches do not shift layout or flash it.
                    var showProgress by remember { mutableStateOf(false) }
                    LaunchedEffect(state.loading) {
                        if (state.loading) {
                            delay(PROGRESS_GRACE_MILLIS)
                            showProgress = true
                        } else {
                            showProgress = false
                        }
                    }
                    if (showProgress) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                }
            }
        }
    }
    // The bar of the phone shows on the three destinations, and not while the page on them has taken over with a
    // selection or an open day.
    val barShown = when (screen) {
        Screen.Home -> true
        Screen.Storage -> selectionEmpty
        Screen.Trash -> state.trashDay == null
        is Screen.Category, Screen.Compare, Screen.Compressions, Screen.StorageMap, Screen.OrganizeDownloads, Screen.Settings,
        Screen.Thresholds, Screen.ExcludedFolders, Screen.HiddenFolders, Screen.DailyScan, Screen.ScanStatus, Screen.Retention,
        Screen.SpaceFreed, Screen.AppData, Screen.Language, Screen.Appearance, Screen.Haptics, Screen.Diagnostics, Screen.About, Screen.Licenses,
        -> false
    }
    if (openFold) {
        FoldScaffold(
            // Every page keeps its marks and selection while the user is on another destination (#723, #724).
            destinations = Destination.entries.map { destination ->
                FoldDestination(
                    label = destination.label(),
                    icon = destination.icon,
                    selected = destination == state.destination,
                    onClick = { onSelectDestination(destination) },
                )
            },
        ) {
            pageContent()
        }
    } else {
        NavigationSuiteScaffold(
            navigationSuiteColors = navigationColors(),
            navigationSuiteItems = {
                // Settings opens from the gear.
                Destination.entries.filter { it != Destination.Settings }.forEach { destination ->
                    item(
                        selected = destination == state.destination,
                        onClick = { onSelectDestination(destination) },
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(destination.label()) },
                        colors = itemColors,
                    )
                }
            },
            // Full screen views cover the bar. Hiding it keeps the bar's own choice of a bar or a rail otherwise.
            layoutType = if (barShown) {
                NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
            } else {
                NavigationSuiteType.None
            },
        ) {
            pageContent()
        }
    }
}

private const val PROGRESS_GRACE_MILLIS = 120L

private sealed interface ScreenSlot {
    data object Clean : ScreenSlot
    data object SettingsFold : ScreenSlot
    data object Category : ScreenSlot
    data class Page(val screen: Screen) : ScreenSlot
}

/** Isolates [StorageModel.state] collection so Storage tab and selection changes do not recompose [AppContent]. */
@Composable
private fun StorageScreenHost(
    model: ReviewViewModel,
    actions: StorageActions,
    modifier: Modifier,
    snackbar: SnackbarHostState,
    retentionDays: Int,
    loading: Boolean,
    batches: List<Batch>,
    scrollToTop: Int = 0,
) {
    val storage by model.storagePage.state.collectAsStateWithLifecycle()
    StorageScreen(
        storage,
        actions,
        modifier,
        snackbar = snackbar,
        retentionDays = retentionDays,
        loading = loading,
        batches = batches,
        scrollToTop = scrollToTop,
        canPlay = rememberCanPlay(true),
    )
}
