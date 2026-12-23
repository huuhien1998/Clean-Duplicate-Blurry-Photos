package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.PhotoFilter
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.LuminaViewModel
import com.example.ui.MainTab
import com.example.ui.components.EmptyTrashConfirmDialog
import com.example.ui.components.FullScreenPhotoPreviewDialog
import com.example.ui.components.ScanSettingsBottomSheet
import com.example.ui.screens.CleanupReviewScreen
import com.example.ui.screens.ScanOverviewScreen
import com.example.ui.screens.TrashVaultScreen
import com.example.ui.theme.LuminaCleanTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent BEFORE UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        // STEP 2: Enable Edge-to-Edge display
        enableEdgeToEdge()

        setContent {
            LuminaCleanTheme {
                LuminaCleanApp()
            }
        }
    }
}

@Composable
fun LuminaCleanApp(
    viewModel: LuminaViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val watchedFolders by viewModel.watchedFolders.collectAsStateWithLifecycle()
    val trashItems by viewModel.trashItems.collectAsStateWithLifecycle()
    val scanSettings by viewModel.scanSettings.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            viewModel.onFolderPicked(uri)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.scanPickedPhotos(uris)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val message = uiState.snackbarMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.dismissSnackbar()
        }
    }

    // Handle back navigation smoothly from secondary tabs back to Scan Overview
    BackHandler(enabled = uiState.activeTab != MainTab.SCAN) {
        viewModel.selectTab(MainTab.SCAN)
    }

    val selectedReclaimableBytes = remember(uiState.selectedPhotoUris, uiState.scanSummary) {
        viewModel.calculateSelectedReclaimableBytes()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 640.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useNavigationRail) {
                        LuminaBottomBar(
                            activeTab = uiState.activeTab,
                            issueCount = uiState.scanSummary.totalIssueCount,
                            trashCount = trashItems.size,
                            onSelectTab = viewModel::selectTab
                        )
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        LuminaNavigationRail(
                            activeTab = uiState.activeTab,
                            issueCount = uiState.scanSummary.totalIssueCount,
                            trashCount = trashItems.size,
                            onSelectTab = viewModel::selectTab
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        when (uiState.activeTab) {
                            MainTab.SCAN -> ScanOverviewScreen(
                                watchedFolders = watchedFolders,
                                scanProgress = uiState.scanProgress,
                                scanSummary = uiState.scanSummary,
                                scanError = uiState.scanError,
                                trashItems = trashItems,
                                onAddFolderClick = { folderPickerLauncher.launch(null) },
                                onRemoveFolderClick = viewModel::removeWatchedFolder,
                                onPickPhotosClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onScanNowClick = viewModel::scanAllFolders,
                                onOpenSettingsClick = { viewModel.setShowSettingsSheet(true) },
                                onCategoryClick = viewModel::openCategoryReview,
                                onOpenTrashClick = { viewModel.selectTab(MainTab.TRASH) }
                            )

                            MainTab.CLEANUP -> CleanupReviewScreen(
                                scanSummary = uiState.scanSummary,
                                activeCategory = uiState.cleanupCategory,
                                selectedPhotoUris = uiState.selectedPhotoUris,
                                selectedBytes = selectedReclaimableBytes,
                                sameDayConsecutiveOnly = scanSettings.sameDayConsecutiveOnly,
                                detectRecompressedDuplicates = scanSettings.detectRecompressedDuplicates,
                                isBatchAiRunning = uiState.isBatchAiRunning,
                                isTrashActionRunning = uiState.isTrashActionRunning,
                                onCategorySelected = viewModel::selectCleanupCategory,
                                onToggleSameDayConsecutiveOnly = viewModel::updateSameDayConsecutiveOnly,
                                onToggleDetectRecompressedDuplicates = viewModel::updateDetectRecompressedDuplicates,
                                onTogglePhotoSelection = viewModel::togglePhotoSelection,
                                onToggleGroupRecommendedSelection = viewModel::toggleGroupRecommendedSelection,
                                onSelectWeakInCategory = viewModel::selectWeakShotsInCategory,
                                onClearSelectionInCategory = viewModel::clearSelectionInCategory,
                                onAnalyzeGroupWithAi = viewModel::analyzeGroupWithAi,
                                onAnalyzeAllInCategoryWithAi = viewModel::analyzeAllInCurrentCategoryWithAi,
                                onPhotoClick = viewModel::openScannedPreview,
                                onMoveSelectedToTrash = viewModel::moveSelectedPhotosToTrash,
                                onGoToScanClick = { viewModel.selectTab(MainTab.SCAN) }
                            )

                            MainTab.TRASH -> TrashVaultScreen(
                                trashItems = trashItems,
                                selectedTrashIds = uiState.selectedTrashIds,
                                isActionRunning = uiState.isTrashActionRunning,
                                onToggleSelect = viewModel::toggleTrashSelection,
                                onSelectAll = viewModel::selectAllTrash,
                                onClearSelection = viewModel::clearTrashSelection,
                                onItemClick = viewModel::openTrashedPreview,
                                onRestoreSingle = viewModel::restoreSingleTrash,
                                onRestoreSelected = viewModel::restoreSelectedTrash,
                                onDeleteSelectedForever = viewModel::permanentlyDeleteSelectedTrash,
                                onRequestEmptyTrash = { viewModel.showEmptyTrashDialog(true) }
                            )
                        }
                    }
                }
            }
        }
    }

    val previewTarget = uiState.previewTarget
    if (previewTarget != null) {
        FullScreenPhotoPreviewDialog(
            target = previewTarget,
            onDismiss = viewModel::closePreview,
            onToggleScannedSelection = viewModel::togglePhotoSelection,
            onRestoreTrashItem = viewModel::restoreSingleTrash,
            onDeleteTrashItemForever = viewModel::permanentlyDeleteSingleTrash
        )
    }

    if (uiState.showSettingsSheet) {
        ScanSettingsBottomSheet(
            settings = scanSettings,
            onDismiss = { viewModel.setShowSettingsSheet(false) },
            onBlurThresholdChange = viewModel::updateBlurThreshold,
            onSimilarityHammingChange = viewModel::updateSimilarityHammingMax,
            onAutoSelectChange = viewModel::updateAutoSelectWeakShots,
            onSameDayConsecutiveChange = viewModel::updateSameDayConsecutiveOnly,
            onDetectRecompressedChange = viewModel::updateDetectRecompressedDuplicates,
            onApplyAndRescan = viewModel::scanAllFolders
        )
    }

    if (uiState.showEmptyTrashDialog) {
        EmptyTrashConfirmDialog(
            itemCount = trashItems.size,
            totalBytes = trashItems.sumOf { it.sizeBytes },
            onDismiss = { viewModel.showEmptyTrashDialog(false) },
            onConfirm = viewModel::confirmEmptyTrash
        )
    }
}

@Composable
private fun LuminaBottomBar(
    activeTab: MainTab,
    issueCount: Int,
    trashCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        NavigationBarItem(
            selected = activeTab == MainTab.SCAN,
            onClick = { onSelectTab(MainTab.SCAN) },
            icon = {
                Icon(
                    imageVector = if (activeTab == MainTab.SCAN) Icons.Filled.PhotoFilter else Icons.Outlined.PhotoFilter,
                    contentDescription = stringResource(R.string.nav_scan)
                )
            },
            label = { Text(stringResource(R.string.nav_scan)) },
            modifier = Modifier.testTag("nav_tab_scan")
        )
        NavigationBarItem(
            selected = activeTab == MainTab.CLEANUP,
            onClick = { onSelectTab(MainTab.CLEANUP) },
            icon = {
                BadgedBox(
                    badge = {
                        if (issueCount > 0) {
                            Badge { Text(if (issueCount > 99) "99+" else "$issueCount") }
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (activeTab == MainTab.CLEANUP) Icons.Filled.AutoFixHigh else Icons.Outlined.AutoFixHigh,
                        contentDescription = stringResource(R.string.nav_cleanup)
                    )
                }
            },
            label = { Text(stringResource(R.string.nav_cleanup)) },
            modifier = Modifier.testTag("nav_tab_cleanup")
        )
        NavigationBarItem(
            selected = activeTab == MainTab.TRASH,
            onClick = { onSelectTab(MainTab.TRASH) },
            icon = {
                BadgedBox(
                    badge = {
                        if (trashCount > 0) {
                            Badge { Text(if (trashCount > 99) "99+" else "$trashCount") }
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (activeTab == MainTab.TRASH) Icons.Filled.DeleteSweep else Icons.Outlined.DeleteSweep,
                        contentDescription = stringResource(R.string.nav_trash)
                    )
                }
            },
            label = { Text(stringResource(R.string.nav_trash)) },
            modifier = Modifier.testTag("nav_tab_trash")
        )
    }
}

@Composable
private fun LuminaNavigationRail(
    activeTab: MainTab,
    issueCount: Int,
    trashCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        NavigationRailItem(
            selected = activeTab == MainTab.SCAN,
            onClick = { onSelectTab(MainTab.SCAN) },
            icon = {
                Icon(
                    imageVector = if (activeTab == MainTab.SCAN) Icons.Filled.PhotoFilter else Icons.Outlined.PhotoFilter,
                    contentDescription = stringResource(R.string.nav_scan)
                )
            },
            label = { Text(stringResource(R.string.nav_scan)) },
            modifier = Modifier.testTag("rail_tab_scan")
        )
        NavigationRailItem(
            selected = activeTab == MainTab.CLEANUP,
            onClick = { onSelectTab(MainTab.CLEANUP) },
            icon = {
                BadgedBox(
                    badge = {
                        if (issueCount > 0) {
                            Badge { Text(if (issueCount > 99) "99+" else "$issueCount") }
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (activeTab == MainTab.CLEANUP) Icons.Filled.AutoFixHigh else Icons.Outlined.AutoFixHigh,
                        contentDescription = stringResource(R.string.nav_cleanup)
                    )
                }
            },
            label = { Text(stringResource(R.string.nav_cleanup)) },
            modifier = Modifier.testTag("rail_tab_cleanup")
        )
        NavigationRailItem(
            selected = activeTab == MainTab.TRASH,
            onClick = { onSelectTab(MainTab.TRASH) },
            icon = {
                BadgedBox(
                    badge = {
                        if (trashCount > 0) {
                            Badge { Text(if (trashCount > 99) "99+" else "$trashCount") }
                        }
                    }
                ) {
                    Icon(
                        imageVector = if (activeTab == MainTab.TRASH) Icons.Filled.DeleteSweep else Icons.Outlined.DeleteSweep,
                        contentDescription = stringResource(R.string.nav_trash)
                    )
                }
            },
            label = { Text(stringResource(R.string.nav_trash)) },
            modifier = Modifier.testTag("rail_tab_trash")
        )
    }
}
