package io.github.bert0ns.anteater

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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
import io.github.bert0ns.anteater.ui.AllFilesAccess
import io.github.bert0ns.anteater.ui.AnteaterTheme
import io.github.bert0ns.anteater.ui.AppSnackbarHost
import io.github.bert0ns.anteater.ui.AudioTab
import io.github.bert0ns.anteater.ui.CategoryList
import io.github.bert0ns.anteater.ui.CategoryScreen
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.CleanTabs
import io.github.bert0ns.anteater.ui.ComparePage
import io.github.bert0ns.anteater.ui.CompressScreen
import io.github.bert0ns.anteater.ui.CompressTab
import io.github.bert0ns.anteater.ui.CompressViewModel
import io.github.bert0ns.anteater.ui.CompressionsPage
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.DiagnosticsScreen
import io.github.bert0ns.anteater.ui.FavoriteRequestHost
import io.github.bert0ns.anteater.ui.FilesTab
import io.github.bert0ns.anteater.ui.FoldDestination
import io.github.bert0ns.anteater.ui.FoldScaffold
import io.github.bert0ns.anteater.ui.Folder
import io.github.bert0ns.anteater.ui.FreeNowDialog
import io.github.bert0ns.anteater.ui.FreeNowVisuals
import io.github.bert0ns.anteater.ui.Haptic
import io.github.bert0ns.anteater.ui.HomeReloads
import io.github.bert0ns.anteater.ui.LicensesScreen
import io.github.bert0ns.anteater.ui.LocalCanFavorite
import io.github.bert0ns.anteater.ui.LocalFileDetails
import io.github.bert0ns.anteater.ui.LocalShareThenTrash
import io.github.bert0ns.anteater.ui.OrganizeDownloadsScreen
import io.github.bert0ns.anteater.ui.PAGE_SETTLE_MILLIS
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.ScanStatus
import io.github.bert0ns.anteater.ui.Screen
import io.github.bert0ns.anteater.ui.SettingsScreen
import io.github.bert0ns.anteater.ui.SharedFavoriteDialog
import io.github.bert0ns.anteater.ui.SpaceFreedScreen
import io.github.bert0ns.anteater.ui.StayedInTrashNotice
import io.github.bert0ns.anteater.ui.StorageActions
import io.github.bert0ns.anteater.ui.StorageMapScreen
import io.github.bert0ns.anteater.ui.StorageScreen
import io.github.bert0ns.anteater.ui.StorageTab
import io.github.bert0ns.anteater.ui.ThresholdsScreen
import io.github.bert0ns.anteater.ui.TrashScreen
import io.github.bert0ns.anteater.ui.VideosTab
import io.github.bert0ns.anteater.ui.WithHaptics
import io.github.bert0ns.anteater.ui.allFilesAccessSettings
import io.github.bert0ns.anteater.ui.coversNavigation
import io.github.bert0ns.anteater.ui.destination
import io.github.bert0ns.anteater.ui.destinationColors
import io.github.bert0ns.anteater.ui.freeNowBytes
import io.github.bert0ns.anteater.ui.icon
import io.github.bert0ns.anteater.ui.ignoringTaps
import io.github.bert0ns.anteater.ui.isOpenFold
import io.github.bert0ns.anteater.ui.label
import io.github.bert0ns.anteater.ui.navigationColors
import io.github.bert0ns.anteater.ui.readFileDetails
import io.github.bert0ns.anteater.ui.readableWidth
import io.github.bert0ns.anteater.ui.rememberCanPlay
import io.github.bert0ns.anteater.ui.rememberHeat
import io.github.bert0ns.anteater.ui.showFreeNow
import io.github.bert0ns.anteater.ui.trailHue
import kotlinx.coroutines.delay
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

class MainActivity : ComponentActivity() {
    val model: ReviewViewModel by viewModels()

    /** Checked again on every resume: the user grants it in the system settings, outside the app. */
    private var hasAllFilesAccess by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            hasAllFilesAccess = savedInstanceState.getBoolean(KEY_ALL_FILES_ACCESS, false)
        } else {
            // Not on a recreation: the user may have moved on since the tap. A tap on an activity Android destroyed in the
            // background reaches onNewIntent once it is recreated.
            openAskedDestination(intent)
        }
        enableEdgeToEdge()
        setContent {
            AnteaterTheme {
                if (hasAllFilesAccess) {
                    App(model = model)
                } else {
                    Scaffold { padding ->
                        AllFilesAccess({ startActivity(allFilesAccessSettings(this)) }, Modifier.padding(padding))
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openAskedDestination(intent)
    }

    /** Goes where the notification the user tapped asks to ([opening]). Any other intent leaves the screen as it is. */
    private fun openAskedDestination(intent: Intent) {
        val name = intent.getStringExtra(EXTRA_DESTINATION) ?: return
        val destination = Destination.entries.find { it.name == name } ?: return
        val screen = model.state.value.screen
        // The tap only brings the app forward over a review page, whose marks, skips and Undo leaving it would drop, and
        // over Home when it asks for Clean, which reading Home again would cost its Undo.
        if (screen is Screen.Category || screen == Screen.Storage || screen == Screen.Compare || screen == Screen.Compressions || screen == Screen.Home && destination == Destination.Clean) return
        model.selectDestination(destination)
    }

    override fun onResume() {
        super.onResume()
        val granted = permissions.hasAllFilesAccess()
        if (granted && !hasAllFilesAccess) {
            model.refreshAfterAccessGranted()
        }
        hasAllFilesAccess = granted
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ALL_FILES_ACCESS, hasAllFilesAccess)
    }

    companion object {
        private const val KEY_ALL_FILES_ACCESS = "all_files_access"
        internal const val EXTRA_DESTINATION = "destination"
        internal var permissions: Permissions = DefaultPermissions

        internal fun resetPermissions() {
            permissions = DefaultPermissions
        }

        /** What a tap on a notification does: shows [destination] in the activity already open, or in a new one. */
        internal fun opening(context: Context, destination: Destination): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_DESTINATION, destination.name)
            // A request code of its own: intents that differ only in extras would share one PendingIntent.
            return PendingIntent.getActivity(context, destination.ordinal, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}

@Composable
fun App(model: ReviewViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    WithHaptics(state.hapticsEnabled) {
        // The heart of the full size view is off for a file MediaStore does not index (#524).
        val canFavorite = remember(resolver) { suspend { path: String -> isInGallery(resolver, path) } }
        // What the sheet of a file's details reads (#568).
        val context = LocalContext.current.applicationContext
        val details = remember(context, resolver) { suspend { file: String, original: String -> readFileDetails(file, original, (context as AnteaterApp).index, resolver) } }
        CompositionLocalProvider(LocalCanFavorite provides canFavorite, LocalFileDetails provides details, LocalShareThenTrash provides model.shareThenTrash) {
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
    // Compressing from Storage has its own state, apart from the old Compress destination's.
    val storageCompress: CompressViewModel = viewModel(key = "storage")
    // Its previews stop when the compare page is left, not when the phone turns or the Fold opens.
    LaunchedEffect(state.screen) { if (state.screen != Screen.Compare && storageCompress.state.value.fromStorage) storageCompress.closeCompare() }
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
    // The Compress page reads its list on its own: a file trashed after a share, or put back, changes it.
    LaunchedEffect(state.shareChanges) { if (state.shareChanges > 0 && state.screen == Screen.Compress) compressModel.refresh() }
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
    // The home and the thresholds read the whole index, so they reload when a scan ends or a phase that can add
    // candidates is over: the candidates of the early detectors still show while the embeddings are computed.
    val reloads = remember { HomeReloads() }
    LaunchedEffect(progress == null, progress?.step, progress?.kind) {
        val reload = reloads.next(progress?.step, progress?.kind ?: ScanKind.IMAGES)
        if (reload && state.screen == Screen.Home) model.refresh()
        if (reload && state.screen == Screen.Storage) model.reloadStorage()
        if (state.screen == Screen.Settings) model.reloadSettings() // at each step: the embeddings change their count
        if (reload && state.screen == Screen.Thresholds) model.reloadThresholds()
    }
    // A batch that starts takes its files out of what can be compressed, and one that ends replaces them.
    LaunchedEffect(batches.map { it.id to (it.state is BatchState.Finished) }) { if (state.screen == Screen.Storage) model.reloadStorage() }
    val storage by model.storagePage.state.collectAsStateWithLifecycle()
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
    StayedInTrashNotice(storageCompress, state.screen == Screen.Compressions, snackbar)
    val changeFailed = state.changeFailed
    val changeFailedMessage = stringResource(R.string.change_failed_snackbar)
    LaunchedEffect(changeFailed) {
        if (!changeFailed) return@LaunchedEffect
        snackbar.showSnackbar(changeFailedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissChangeFailed()
    }
    val favoriteAppeared = state.favoriteAppeared
    val favoriteAppearedMessage = stringResource(if (state.screen == Screen.Storage && storage.tab == StorageTab.VIDEOS || (state.screen as? Screen.Category)?.mediaType == MediaType.VIDEO) R.string.favorite_appeared_videos_snackbar else R.string.favorite_appeared_snackbar)
    LaunchedEffect(favoriteAppeared) {
        if (!favoriteAppeared) return@LaunchedEffect
        snackbar.showSnackbar(favoriteAppearedMessage, withDismissAction = true, duration = SnackbarDuration.Long)
        model.dismissFavoriteAppeared()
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
    BackHandler(state.screen != Screen.Home) { model.back() }
    val screen = state.screen
    val saveable = rememberSaveableStateHolder()
    val itemColors = destinationColors()
    val openFold = isOpenFold()
    val storageActions = remember(model, storageCompress) {
        StorageActions(
            onBack = { model.back() },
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
                storageCompress.select(if (tab == StorageTab.VIDEOS) CompressTab.VIDEOS else CompressTab.PHOTOS, paths)
                model.openOverStorage(Screen.Compare)
            },
            onExcludeFolder = { model.excludeFolder(it) },
            onFavorite = model::setFavorite,
            onOpenQueue = { model.openOverStorage(Screen.Compressions) },
            onPause = storageCompress.batches::pause,
            onResume = storageCompress.batches::resume,
        )
    }
    // Movable so opening or closing the Fold keeps the active page's composition and scroll state.
    val pageContent = remember {
        movableContentOf {
            val currentScreen = state.screen
            val isCompressing = batches.busy
            Scaffold(
                // The category screen and the trash have their own host, above the action bar.
                snackbarHost = { if (currentScreen !is Screen.Category && currentScreen != Screen.Storage && currentScreen !is Screen.Trash) AppSnackbarHost(snackbar) },
                topBar = topBar@{
                    // A review page, Storage with the pages over it and the trash have their own header.
                    if (currentScreen is Screen.Category || currentScreen == Screen.Storage || currentScreen == Screen.Compare || currentScreen == Screen.Compressions || currentScreen is Screen.Trash) return@topBar
                    TopAppBar(
                        title = {
                            Text(
                                when (currentScreen) {
                                    // No title: the bar keeps the trash icon and the status bar room, and the summary gets the space (#439).
                                    Screen.Home -> ""
                                    Screen.Compress -> stringResource(R.string.nav_compress)
                                    is Screen.Category -> ""
                                    Screen.Storage, Screen.Compare, Screen.Compressions -> ""
                                    is Screen.Trash -> stringResource(R.string.trash)
                                    // The bar's own label, which the #322 fix keeps short enough for a font scale of 1.5.
                                    Screen.Settings -> stringResource(R.string.nav_settings)
                                    // Zoomed in, the folder's name, so Back has a visible target.
                                    Screen.StorageMap -> state.storageMap.takeIf { it.size > 1 }?.last()?.name ?: stringResource(R.string.storage_map)
                                    is Screen.OrganizeDownloads -> stringResource(R.string.organize_downloads)
                                    Screen.Thresholds -> stringResource(R.string.settings_thresholds)
                                    Screen.SpaceFreed -> stringResource(R.string.space_freed)
                                    Screen.Licenses -> stringResource(R.string.settings_licenses)
                                    Screen.Diagnostics -> stringResource(R.string.diagnostics)
                                },
                                // A folder's name is the user's, and can be long, and so can a category's: it shrinks before it is cut.
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize),
                            )
                        },
                        navigationIcon = {
                            // The bar leads between destinations, so Back shows only where it goes one step up.
                            if (currentScreen.coversNavigation) {
                                IconButton(model::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                            }
                        },
                        actions = {
                            if (!currentScreen.coversNavigation) {
                                IconButton(model::openTrash) { Icon(Icons.Default.Delete, stringResource(R.string.trash)) }
                            }
                        },
                    )
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().then(if (currentScreen is Screen.Trash) Modifier else Modifier.padding(padding))) {
                    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val body: @Composable () -> Unit = {
                        when (currentScreen) {
                            Screen.Home -> Column(Modifier.readableWidth()) {
                                CleanTabs(state.cleanTab, model::selectCleanTab)
                                val photos = state.cleanTab == CleanTab.PHOTOS
                                // The Audio and Files tabs scan as the Photos tab does: the walk of "Scan now" records them.
                                val scanNow = state.cleanTab != CleanTab.VIDEOS
                                // "Scan now" on Photos, Audio and Files and "Scan videos" on Videos; a running scan shows its progress and Stop on every tab.
                                ScanStatus(
                                    progress,
                                    onScan = { if (scanNow) Indexing.scanNow(context) else Indexing.scanVideos(context) },
                                    onStop = { scope.launch { Indexing.stop(context) } },
                                    indexEmpty = state.indexEmpty && photos,
                                    heat = rememberHeat(running = progress != null),
                                    compressing = isCompressing,
                                    lastScanAt = if (scanNow) state.lastScan?.imagesAt else state.lastScan?.videosAt,
                                    kind = if (scanNow) ScanKind.IMAGES else ScanKind.VIDEOS,
                                    scheduled = scheduledScan,
                                    onSchedule = { at, charging -> Indexing.schedule(context, at, if (scanNow) ScanKind.IMAGES else ScanKind.VIDEOS, charging) },
                                    onCancelSchedule = { Indexing.cancelSchedule(context, it) },
                                    daily = dailyScan,
                                    onChangeDaily = { at, charging -> Indexing.scheduleDaily(context, at, charging) },
                                    onTurnOffDaily = { Indexing.turnOffDaily(context) },
                                )
                                when (state.cleanTab) {
                                    CleanTab.PHOTOS -> CategoryList(state.categories, state.freeableBytes, model::open)
                                    CleanTab.AUDIO -> AudioTab(
                                        state.audioSummary,
                                        state.audioIndexed,
                                        { model.openStorage(StorageTab.AUDIO) },
                                        categories = state.audioCategories,
                                        onOpenCategory = { model.open(it, MediaType.AUDIO) },
                                    )
                                    CleanTab.FILES -> FilesTab(
                                        state.fileSummary,
                                        state.filesIndexed,
                                        { model.openStorage(StorageTab.FILES) },
                                        categories = state.fileCategories,
                                        onOpenCategory = { model.open(it, MediaType.FILE) },
                                        onOpenOrganizeDownloads = model::openOrganizeDownloads,
                                    )
                                    CleanTab.VIDEOS -> VideosTab(
                                        state.videos,
                                        state.videosIndexed,
                                        { model.openStorage(StorageTab.VIDEOS) },
                                        waiting = state.videosWaiting,
                                        noVideos = state.lastScan?.videosFound == 0,
                                        categories = state.videoCategories,
                                        onOpenCategory = { model.open(it, MediaType.VIDEO) },
                                        scanRan = state.videoScanRan,
                                    )
                                }
                            }
                            Screen.Storage -> StorageScreen(
                                storage,
                                storageActions,
                                Modifier.fillMaxSize().ignoringTaps(settling),
                                snackbar = snackbar,
                                retentionDays = state.retentionDays,
                                loading = state.loading,
                                batches = batches,
                                canPlay = rememberCanPlay(true),
                            )
                            is Screen.Category -> CategoryScreen(
                                state.page,
                                state.categoryTotal,
                                state.marked,
                                currentScreen.category in GROUP_CATEGORIES,
                                model::toggle,
                                model::applyPage,
                                model::skip,
                                snackbar = snackbar,
                                onExcludeFolder = model::excludeFolder,
                                onFavorite = model::setFavorite,
                                reviewOrder = state.reviewOrder,
                                retentionDays = state.retentionDays,
                                loading = state.loading,
                                mediaType = currentScreen.mediaType,
                                category = currentScreen.category,
                                canPlay = rememberCanPlay(currentScreen.mediaType == MediaType.VIDEO),
                                pageTurn = state.pageTurn,
                                pageNumber = state.pageNumber,
                                pageCount = state.pageCount,
                                onBack = model::back,
                                onReviewOrder = model::setReviewOrder,
                                onKeepAll = model::keep,
                                end = state.end,
                                onUndoCategory = { model.undoCategory(state.pageTurn) },
                                onNext = { model.openNext(state.pageTurn, it) },
                                onLeave = model::leaveEnd,
                                onReviewAgain = model::reviewAgain,
                            )
                            is Screen.Trash -> TrashScreen(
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
                                onBack = model::back,
                                snackbar = snackbar,
                                days = state.trashDays,
                                expiry = state.trashExpiry,
                                today = state.trashToday,
                                now = state.trashNow,
                                onClockChange = model::refreshTrashClock,
                            )
                            Screen.Settings -> SettingsScreen(
                                modifier = Modifier.readableWidth(),
                                onOpenStorageMap = model::openStorageMap,
                                onOpenOrganizeDownloads = model::openOrganizeDownloads,
                                onOpenThresholds = model::openThresholds,
                                onOpenSpaceFreed = model::openSpaceFreed,
                                spaceFreed = state.spaceFreed?.totalBytes(),
                                onOpenLicenses = model::openLicenses,
                                onOpenDiagnostics = model::openDiagnostics,
                                retentionDays = state.retentionDays,
                                onRetentionChange = model::chooseRetention,
                                pendingRetention = state.pendingRetention,
                                onConfirmRetention = model::confirmRetention,
                                onCancelRetention = model::cancelRetention,
                                excludedFolders = state.excludedFolders,
                                onRemoveExcludedFolder = model::removeExcludedFolder,
                                hiddenFolders = state.hiddenFolders,
                                shownHiddenFolders = state.shownHiddenFolders,
                                onHiddenFolderChange = model::setHiddenFolder,
                                embeddingCount = state.embeddingCount,
                                storage = state.storage,
                                scanning = progress != null,
                                onDeleteEmbeddings = model::deleteEmbeddings,
                                hapticsEnabled = state.hapticsEnabled,
                                onHapticsChange = model::setHaptics,
                                dailyScan = dailyScan != null,
                                onDailyScanChange = { if (it) Indexing.turnOnDaily(context) else Indexing.turnOffDaily(context) },
                                imagesAtNight = state.imagesAtNight,
                                onImagesAtNightChange = model::setImagesAtNight,
                                videosAtNight = state.videosAtNight,
                                onVideosAtNightChange = model::setVideosAtNight,
                                coverage = state.coverage,
                                lastScan = state.lastScan,
                                lastScanFailed = state.lastScanFailed,
                            )
                            Screen.Thresholds -> ThresholdsScreen(
                                state.thresholds,
                                state.thresholdCounts,
                                state.defaultCounts,
                                model::setThreshold,
                                model::resetThresholds,
                                Modifier.readableWidth(),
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
                            Screen.StorageMap -> StorageMapScreen(
                                currentFolder = state.storageMap.lastOrNull() ?: Folder.EMPTY,
                                baseHue = trailHue(state.storageMap),
                                onZoomIn = model::zoomStorageMap,
                                onExclude = { model.excludeFolder(it.path) },
                                atRoot = state.storageMap.size <= 1,
                            )
                            is Screen.OrganizeDownloads -> OrganizeDownloadsScreen(busy = progress != null || isCompressing, snackbar, model::refresh, Modifier.readableWidth())
                            Screen.SpaceFreed -> SpaceFreedScreen(state.spaceFreed, Modifier.readableWidth())
                            Screen.Licenses -> LicensesScreen(Modifier.readableWidth())
                            Screen.Diagnostics -> DiagnosticsScreen(state.diagnostics, Modifier.readableWidth())
                            Screen.Compress -> CompressScreen(compressModel, progress)
                            Screen.Compare -> ComparePage(
                                storageCompress,
                                progress,
                                onClose = { model.closeOverStorage(Screen.Compare) },
                                onConfirmed = {
                                    settling = true
                                    model.storagePage.clearSelection()
                                    model.closeOverStorage(Screen.Compare)
                                },
                            )
                            Screen.Compressions -> CompressionsPage(storageCompress, progress, onBack = model::back)
                        }
                    }
                    // Each destination keeps its scroll positions while the user is elsewhere, and Storage while in "Folders".
                    when {
                        currentScreen == Screen.Storage -> saveable.SaveableStateProvider("Storage", body)
                        currentScreen.coversNavigation -> body()
                        else -> saveable.SaveableStateProvider(currentScreen.destination.name, body)
                    }
                }
            }
        }
    }
    if (openFold) {
        FoldScaffold(
            // Hide destinations on coversNavigation pages until #723/#724 preserve per-category state.
            destinations = if (screen.coversNavigation) {
                emptyList()
            } else {
                Destination.entries.map { destination ->
                    FoldDestination(
                        label = destination.label(),
                        icon = destination.icon,
                        selected = destination == screen.destination,
                        onClick = { model.selectDestination(destination) },
                    )
                }
            },
        ) {
            pageContent()
        }
    } else {
        NavigationSuiteScaffold(
            navigationSuiteColors = navigationColors(),
            navigationSuiteItems = {
                Destination.entries.forEach { destination ->
                    item(
                        selected = destination == screen.destination,
                        onClick = { model.selectDestination(destination) },
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(destination.label()) },
                        colors = itemColors,
                    )
                }
            },
            // Full screen views cover the bar. Hiding it keeps the bar's own choice of a bar or a rail otherwise.
            layoutType = if (screen.coversNavigation) {
                NavigationSuiteType.None
            } else {
                NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
            },
        ) {
            pageContent()
        }
    }
}
