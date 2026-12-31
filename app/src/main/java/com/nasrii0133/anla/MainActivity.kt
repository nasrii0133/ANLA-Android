package com.nasrii0133.anla

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nasrii0133.anla.document.DocumentSource
import com.nasrii0133.anla.document.DocumentType
import com.nasrii0133.anla.export.DocumentPdfExporter
import com.nasrii0133.anla.media.ImageFileValidator
import com.nasrii0133.anla.navigation.AnlaAppNavRoot
import com.nasrii0133.anla.settings.AppThemeMode
import com.nasrii0133.anla.ui.theme.ANLATheme
import com.nasrii0133.anla.ui.theme.resolveDarkTheme
import com.nasrii0133.anla.viewmodel.AnlaAppViewModel
import com.nasrii0133.anla.viewmodel.CaptureTarget
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                lightScrim = AndroidColor.TRANSPARENT,
                darkScrim = AndroidColor.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                lightScrim = AndroidColor.argb(0xE6, 0xF6, 0xF9, 0xF8),
                darkScrim = AndroidColor.argb(0xCC, 0x0B, 0x13, 0x12)
            )
        )
        setContent {
            AnlaApplicationHost()
        }
    }
}

@Composable
private fun AnlaApplicationHost(
    viewModel: AnlaAppViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val pickerDisclosureState by viewModel.pickerDisclosureState.collectAsStateWithLifecycle()

    val systemDarkTheme = isSystemInDarkTheme()
    val darkTheme = resolveDarkTheme(
        themeMode = themeMode,
        systemInDarkTheme = systemDarkTheme
    )

    // Sistem koyu tema açıkken uygulama içi Açık Tema seçildiğinde (ve tersi durumda)
    // sistem durum ve gezinme çubuklarının uygulama temasıyla tam uyumlu kalmasını sağlar.
    DisposableEffect(context, darkTheme) {
        val activity = context as? ComponentActivity
        if (activity != null) {
            val statusStyle = if (darkTheme) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(
                    scrim = AndroidColor.TRANSPARENT,
                    darkScrim = AndroidColor.TRANSPARENT
                )
            }
            val navStyle = if (darkTheme) {
                SystemBarStyle.dark(AndroidColor.argb(0xCC, 0x0B, 0x13, 0x12))
            } else {
                SystemBarStyle.light(
                    scrim = AndroidColor.argb(0xE6, 0xF6, 0xF9, 0xF8),
                    darkScrim = AndroidColor.argb(0xCC, 0x0B, 0x13, 0x12)
                )
            }
            activity.enableEdgeToEdge(
                statusBarStyle = statusStyle,
                navigationBarStyle = navStyle
            )
        }
        onDispose {}
    }

    var activeCaptureTargetName by rememberSaveable { mutableStateOf(CaptureTarget.PRIMARY.name) }
    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDisclosureKind by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDisclosureTargetName by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.onActivityStopped()
                Lifecycle.Event.ON_RESUME -> viewModel.onActivityResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun routeCapturedDocument(
        uri: Uri,
        source: DocumentSource,
        sourceLabel: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val target = try {
            CaptureTarget.valueOf(activeCaptureTargetName)
        } catch (_: Exception) {
            CaptureTarget.PRIMARY
        }
        when (target) {
            CaptureTarget.PRIMARY -> viewModel.processDocumentUri(
                uri = uri,
                source = source,
                sourceLabel = sourceLabel,
                onFinished = onFinished
            )

            CaptureTarget.COMPARE_DOC_1 -> viewModel.processCompareDocumentUri(
                slotIndex = 1,
                uri = uri,
                source = source,
                sourceLabel = sourceLabel,
                onFinished = onFinished
            )

            CaptureTarget.COMPARE_DOC_2 -> viewModel.processCompareDocumentUri(
                slotIndex = 2,
                uri = uri,
                source = source,
                sourceLabel = sourceLabel,
                onFinished = onFinished
            )
        }
    }

    val pdfCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        viewModel.completePdfExport(uri)
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            routeCapturedDocument(uri = uri, source = DocumentSource.GALLERY)
        }
    }

    val legacyImagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            routeCapturedDocument(uri = uri, source = DocumentSource.GALLERY)
        }
    }

    val fileDocumentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            ImageFileValidator.tryTakePersistableReadPermission(context, uri)
            routeCapturedDocument(uri = uri, source = DocumentSource.FILE_PICKER)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { isSuccess ->
        val capturedFile = pendingCameraFilePath?.let { File(it) }
        val capturedUri = pendingCameraUriString?.toUri()
        pendingCameraFilePath = null
        pendingCameraUriString = null

        if (isSuccess && capturedUri != null && capturedFile != null && capturedFile.exists() && capturedFile.length() > 0L) {
            routeCapturedDocument(
                uri = capturedUri,
                source = DocumentSource.CAMERA,
                sourceLabel = "Kamerayla Taranan Belge"
            ) {
                capturedFile.delete()
            }
        } else {
            capturedFile?.delete()
            viewModel.setCameraNotice(
                "Kamera işlemi iptal edildi; hakkın korunuyor. Dilerseniz tekrar deneyebilir veya galeriden belge seçebilirsiniz."
            )
        }
    }

    fun launchCameraCapture() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            viewModel.setCameraNotice(
                "Bu cihazda kamera donanımı bulunamadı. Belgenizi galeriden seçerek devam edebilirsiniz."
            )
            return
        }

        pendingCameraFilePath?.let { File(it).delete() }
        pendingCameraFilePath = null
        pendingCameraUriString = null

        val createdCapture = try {
            createTempCameraCapture(context)
        } catch (_: Exception) {
            viewModel.setCameraNotice(
                "Geçici fotoğraf dosyası hazırlanamadı. Lütfen galeriden belge seçmeyi deneyin."
            )
            return
        }

        val (photoFile, photoUri) = createdCapture
        pendingCameraFilePath = photoFile.absolutePath
        pendingCameraUriString = photoUri.toString()
        viewModel.setCameraNotice(null)

        try {
            cameraLauncher.launch(photoUri)
        } catch (_: ActivityNotFoundException) {
            photoFile.delete()
            pendingCameraFilePath = null
            pendingCameraUriString = null
            viewModel.setCameraNotice(
                "Bu cihazda kullanılabilir bir kamera uygulaması bulunamadı. Galeriden belge seçebilirsiniz."
            )
        } catch (_: Exception) {
            photoFile.delete()
            pendingCameraFilePath = null
            pendingCameraUriString = null
            viewModel.setCameraNotice(
                "Kamera başlatılamadı. Lütfen tekrar deneyin veya galeriden belge seçin."
            )
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            viewModel.setCameraNotice(null)
            launchCameraCapture()
        } else {
            viewModel.setCameraNotice(
                "Kamera ile belge taramak için kamera izni gereklidir. İzin vermeden de galeriden belge seçebilirsiniz."
            )
        }
    }

    fun startCameraScan(target: CaptureTarget) {
        activeCaptureTargetName = target.name
        coroutineScope.launch {
            if (!viewModel.canStartCameraCapture()) return@launch

            if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                viewModel.setCameraNotice(
                    "Bu cihazda kamera donanımı bulunamadı. Belgenizi galeriden seçerek devam edebilirsiniz."
                )
                return@launch
            }

            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED

            if (hasPermission) {
                launchCameraCapture()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    fun launchGalleryPickerNow(target: CaptureTarget) {
        activeCaptureTargetName = target.name
        viewModel.setCameraNotice(null)
        try {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (_: ActivityNotFoundException) {
            try {
                legacyImagePickerLauncher.launch("image/*")
            } catch (_: Exception) {
                viewModel.emitFeedback("Cihazda fotoğraf seçici açılamadı. Dosya Seç seçeneğini deneyebilirsiniz.")
            }
        } catch (_: Exception) {
            try {
                legacyImagePickerLauncher.launch("image/*")
            } catch (_: Exception) {
                viewModel.emitFeedback("Fotoğraf seçici başlatılamadı.")
            }
        }
    }

    fun startGalleryPick(target: CaptureTarget) {
        if (!pickerDisclosureState.hasSeenPhotoPickerInfo) {
            pendingDisclosureKind = "PHOTO"
            pendingDisclosureTargetName = target.name
            return
        }
        launchGalleryPickerNow(target)
    }

    fun launchFilePickerNow(target: CaptureTarget) {
        activeCaptureTargetName = target.name
        viewModel.setCameraNotice(null)
        try {
            // Çoklu format SAF seçicisi: JPG, JPEG, PNG, PDF, DOCX ve TXT.
            fileDocumentPickerLauncher.launch(DocumentType.SUPPORTED_PICKER_MIME_TYPES)
        } catch (_: ActivityNotFoundException) {
            viewModel.emitFeedback("Cihazda dosya seçici uygulaması bulunamadı.")
        } catch (_: Exception) {
            viewModel.emitFeedback("Dosya seçici başlatılamadı.")
        }
    }

    fun startFilePick(target: CaptureTarget) {
        if (!pickerDisclosureState.hasSeenFilePickerInfo) {
            pendingDisclosureKind = "FILE"
            pendingDisclosureTargetName = target.name
            return
        }
        launchFilePickerNow(target)
    }

    fun startPdfExport(filePrefix: String, title: String, content: String) {
        if (!viewModel.preparePdfExport(title, content)) return
        try {
            val suggestedName = DocumentPdfExporter.buildSuggestedFileName(filePrefix)
            pdfCreateLauncher.launch(suggestedName)
        } catch (_: ActivityNotFoundException) {
            viewModel.clearPendingPdfExport()
            viewModel.emitFeedback("Cihazda PDF kaydetme ekranı açılamadı.")
        } catch (_: Exception) {
            viewModel.clearPendingPdfExport()
            viewModel.emitFeedback("PDF kaydetme işlemi başlatılamadı.")
        }
    }

    ANLATheme(darkTheme = darkTheme) {
        val activeDisclosure = pendingDisclosureKind
        if (activeDisclosure != null) {
            val isPhoto = activeDisclosure == "PHOTO"
            AlertDialog(
                onDismissRequest = {
                    pendingDisclosureKind = null
                    pendingDisclosureTargetName = null
                },
                title = {
                    Text(
                        text = if (isPhoto) "Fotoğraf Seç" else "Dosya Seç",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (isPhoto) {
                                "Yalnızca seçtiğin fotoğraf işlenir."
                            } else {
                                "Yalnızca seçtiğin dosya işlenir."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (isPhoto) {
                                "Seçtiğin fotoğraf metin çıkarmak için kullanılır. AI analizi seçersen gerekli içerik güvenli analiz akışına gönderilir."
                            } else {
                                "Belgenin metni cihazında çıkarılır. AI analizi seçersen gerekli metin analiz için sunucuya gönderilir."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val target = try {
                                CaptureTarget.valueOf(pendingDisclosureTargetName ?: CaptureTarget.PRIMARY.name)
                            } catch (_: Exception) {
                                CaptureTarget.PRIMARY
                            }
                            pendingDisclosureKind = null
                            pendingDisclosureTargetName = null
                            if (isPhoto) {
                                viewModel.markPhotoPickerInfoSeen()
                                launchGalleryPickerNow(target)
                            } else {
                                viewModel.markFilePickerInfoSeen()
                                launchFilePickerNow(target)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Devam Et")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            pendingDisclosureKind = null
                            pendingDisclosureTargetName = null
                        }
                    ) {
                        Text("Vazgeç")
                    }
                }
            )
        }

        AnlaAppNavRoot(
            viewModel = viewModel,
            onStartCameraScan = ::startCameraScan,
            onStartGalleryPick = ::startGalleryPick,
            onStartFilePick = ::startFilePick,
            onStartPdfExport = ::startPdfExport
        )
    }
}

private fun createTempCameraCapture(context: Context): Pair<File, Uri> {
    val cameraDir = File(context.cacheDir, "camera").apply {
        if (!exists()) {
            mkdirs()
        }
    }
    val photoFile = File.createTempFile("anla_scan_", ".jpg", cameraDir)
    val photoUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        photoFile
    )
    return photoFile to photoUri
}
