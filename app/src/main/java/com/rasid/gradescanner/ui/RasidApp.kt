package com.rasid.gradescanner.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.rasid.gradescanner.data.SheetSource
import com.rasid.gradescanner.ui.components.ScanSheetDialog
import com.rasid.gradescanner.ui.screens.ChatScreen
import com.rasid.gradescanner.ui.screens.HomeScreen
import com.rasid.gradescanner.ui.screens.SettingsScreen
import com.rasid.gradescanner.ui.screens.SheetScreen
import java.io.File

@Composable
fun RasidApp(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearToast()
    }

    // Camera capture launcher
    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            viewModel.scanImageUri(uri, SheetSource.CAMERA)
        }
    }

    val startCameraCapture = {
        val captureDir = File(context.cacheDir, "captures").apply { mkdirs() }
        val photoFile = File(captureDir, "scan_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCameraCapture()
    }

    val onScanCameraClick = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) startCameraCapture()
        else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // Gallery picker launcher
    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.scanImageUri(uri, SheetSource.IMAGE)
        }
    }

    // PDF picker launcher
    val pdfPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.scanPdfUri(uri)
        }
    }

    // Excel / CSV picker launcher
    val spreadsheetPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importSpreadsheetUri(uri)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    NavigationBarItem(
                        selected = state.currentTab == RasidTab.HOME,
                        onClick = { viewModel.selectTab(RasidTab.HOME) },
                        icon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                        label = { Text("الشيتات") }
                    )
                    NavigationBarItem(
                        selected = state.currentTab == RasidTab.SHEET,
                        onClick = { viewModel.selectTab(RasidTab.SHEET) },
                        icon = { Icon(Icons.Rounded.TableChart, contentDescription = null) },
                        label = { Text("الجدول") }
                    )
                    NavigationBarItem(
                        selected = state.currentTab == RasidTab.CHAT,
                        onClick = { viewModel.selectTab(RasidTab.CHAT) },
                        icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                        label = { Text("المساعد") }
                    )
                    NavigationBarItem(
                        selected = state.currentTab == RasidTab.SETTINGS,
                        onClick = { viewModel.selectTab(RasidTab.SETTINGS) },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        label = { Text("الإعدادات") }
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (state.currentTab) {
                    RasidTab.HOME -> HomeScreen(
                        sheets = state.sheets,
                        settings = state.settings,
                        onScanCamera = onScanCameraClick,
                        onPickImage = {
                            imagePickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onPickPdf = {
                            pdfPickerLauncher.launch(arrayOf("application/pdf"))
                        },
                        onPickExcelCsv = {
                            spreadsheetPickerLauncher.launch(
                                arrayOf(
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/tab-separated-values",
                                    "text/plain"
                                )
                            )
                        },
                        onCreateBlankSheet = { title, subject, cls ->
                            viewModel.createBlankSheet(title, subject, cls)
                            viewModel.selectTab(RasidTab.SHEET)
                        },
                        onOpenSheet = { viewModel.openSheet(it, RasidTab.SHEET) },
                        onAskSheetInChat = { viewModel.openSheet(it, RasidTab.CHAT) },
                        onDeleteSheet = { viewModel.deleteSheet(it) }
                    )

                    RasidTab.SHEET -> SheetScreen(
                        sheet = state.activeSheet,
                        settings = state.settings,
                        canUndo = state.canUndo,
                        onUndo = viewModel::undoLastSheetChange,
                        onUpdateCell = viewModel::updateCell,
                        onRenameColumn = viewModel::renameColumn,
                        onDeleteColumn = viewModel::deleteColumn,
                        onAddColumn = viewModel::addColumn,
                        onAddRow = viewModel::addRow,
                        onDeleteRow = viewModel::deleteRow,
                        onRenameSheet = viewModel::renameActiveSheet,
                        onExportCsv = viewModel::exportCsv,
                        onExportPdf = viewModel::exportPdf,
                        onOpenChat = { viewModel.selectTab(RasidTab.CHAT) }
                    )

                    RasidTab.CHAT -> ChatScreen(
                        sheet = state.activeSheet,
                        messages = state.activeChat,
                        settings = state.settings,
                        isBusy = state.isChatBusy,
                        canUndo = state.canUndo,
                        onSendMessage = viewModel::sendChatMessage,
                        onUndo = viewModel::undoLastSheetChange,
                        onClearChat = viewModel::clearActiveChat
                    )

                    RasidTab.SETTINGS -> SettingsScreen(
                        settings = state.settings,
                        onSave = viewModel::updateSettings
                    )
                }
            }
        }

        ScanSheetDialog(
            scanState = state.scanState,
            onAccept = viewModel::acceptScannedSheet,
            onDismiss = viewModel::dismissScanDialog
        )
    }
}
