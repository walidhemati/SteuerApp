package de.hemati.steuerapp.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hemati.steuerapp.R
import de.hemati.steuerapp.analysis.AiStatus
import de.hemati.steuerapp.viewmodel.CaptureUiState
import de.hemati.steuerapp.viewmodel.ReceiptViewModel
import java.util.concurrent.Executors

/**
 * Receipt capture screen: CameraX live preview → shutter → in-memory bitmap →
 * ViewModel pipeline (encrypt → OCR → local classification, optionally Claude). The
 * composable renders a state machine driven by [ReceiptViewModel.uiState].
 *
 * The image bitmap produced by CameraX is handed to the ViewModel in memory; the
 * plaintext is never written to disk (only the Tink-encrypted file is).
 *
 * There is no "missing profile" and no "missing API key" dead end any more: both are
 * non-blocking notices on the result card, because the offline rules engine always
 * produces a verdict.
 */
@Composable
fun CaptureScreen(
    onNavigateBack: () -> Unit,
    onReceiptSaved: (Long) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    viewModel: ReceiptViewModel = viewModel(factory = ReceiptViewModel.factory()),
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // Navigate away once the receipt has been persisted.
    LaunchedEffect(uiState) {
        val s = uiState
        if (s is CaptureUiState.Saved) {
            val id = s.id
            viewModel.resetToPreview()
            onReceiptSaved(id)
        }
    }

    CaptureScaffold(
        state = uiState,
        hasCameraPermission = hasCameraPermission,
        onImageCaptured = viewModel::onImageCaptured,
        onSave = viewModel::save,
        onDiscard = viewModel::discard,
        onNavigateBack = onNavigateBack,
        onOpenSettings = onOpenSettings,
        onOpenProfile = onOpenProfile,
        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptureScaffold(
    state: CaptureUiState,
    hasCameraPermission: Boolean,
    onImageCaptured: (Bitmap) -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onNavigateBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProfile: () -> Unit,
    onRequestPermission: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_receipt_capture)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.abbrechen),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (state) {
                is CaptureUiState.Preview ->
                    CameraLayer(hasCameraPermission, onImageCaptured, onRequestPermission)

                is CaptureUiState.Processing -> ProcessingLayer(stringResource(state.stepRes))

                is CaptureUiState.Result ->
                    VerdictLayer(state, onSave, onDiscard, onOpenSettings, onOpenProfile)

                is CaptureUiState.Error ->
                    MessageLayer(
                        title = stringResource(R.string.fehler_titel),
                        body = stringResource(state.messageRes),
                        primaryLabel = stringResource(R.string.erneut_versuchen),
                        onPrimary = onDiscard,
                        secondaryLabel = null,
                        onSecondary = {},
                    )

                is CaptureUiState.Saved ->
                    ProcessingLayer(stringResource(R.string.schritt_gespeichert))
            }
        }
    }
}

// ---- camera preview + shutter --------------------------------------------

@Composable
private fun CameraLayer(
    hasCameraPermission: Boolean,
    onImageCaptured: (Bitmap) -> Unit,
    onRequestPermission: () -> Unit,
) {
    if (!hasCameraPermission) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.kamera_berechtigung_benoetigt))
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRequestPermission) {
                Text(stringResource(R.string.zugriff_erlauben))
            }
        }
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val imageCapture = remember { ImageCapture.Builder().build() }
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
                previewView
            },
            update = { previewView ->
                // Bind Preview + ImageCapture use cases to the lifecycle.
                bindCameraUseCases(context, previewView, lifecycleOwner, imageCapture)
            },
        )

        FloatingActionButton(
            onClick = { captureBitmap(imageCapture, executor, onImageCaptured) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 32.dp)
                .size(72.dp),
        ) {
            Icon(
                Icons.Filled.Camera,
                contentDescription = stringResource(R.string.beleg_aufnehmen),
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

private fun bindCameraUseCases(
    context: Context,
    previewView: PreviewView,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    imageCapture: ImageCapture,
) {
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
        val cameraProvider = future.get()
        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
        try {
            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                imageCapture,
            )
        } catch (_: Exception) {
            // Binding can fail if the lifecycle is already destroyed; ignore.
        }
    }, ContextCompat.getMainExecutor(context))
}

private fun captureBitmap(
    imageCapture: ImageCapture,
    executor: java.util.concurrent.Executor,
    onImageCaptured: (Bitmap) -> Unit,
) {
    imageCapture.takePicture(
        executor,
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val bitmap = image.toUprightBitmap()
                image.close()
                onImageCaptured(bitmap)
            }

            override fun onError(exception: ImageCaptureException) {
                // Surfaced back through the pipeline is overkill here; drop and
                // let the user retry with the shutter.
            }
        },
    )
}

/** Converts an [ImageProxy] to a Bitmap, applying its rotation so OCR sees upright text. */
private fun ImageProxy.toUprightBitmap(): Bitmap {
    val raw = toBitmap()
    val degrees = imageInfo.rotationDegrees
    if (degrees == 0) return raw
    val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
}

// ---- non-camera layers ----------------------------------------------------

@Composable
private fun ProcessingLayer(step: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(step, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun MessageLayer(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String?,
    onSecondary: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onPrimary, modifier = Modifier.fillMaxWidth()) { Text(primaryLabel) }
        if (secondaryLabel != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth()) {
                Text(secondaryLabel)
            }
        }
    }
}

/**
 * The confirmation card for a finished analysis.
 *
 * Every field is read from [CaptureUiState.Result.draft] — the entity that will actually
 * be persisted — so what the user approves is exactly what gets stored. The outcome only
 * supplies things the entity does not carry: the matched keywords and what the optional
 * AI step did.
 */
@Composable
private fun VerdictLayer(
    state: CaptureUiState.Result,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val draft = state.draft
    val outcome = state.outcome
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(draft.vendor, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(draft.date, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                FieldRow(
                    stringResource(R.string.feld_bruttobetrag),
                    formatCents(draft.grossAmountCents),
                )
                draft.vatAmountCents?.let {
                    FieldRow(stringResource(R.string.feld_umsatzsteuer), formatCents(it))
                }
                FieldRow(stringResource(R.string.feld_kategorie), draft.category.displayName)
                FieldRow(
                    stringResource(R.string.feld_abzugsfaehig),
                    stringResource(if (draft.deductible) R.string.ja else R.string.nein),
                )
                draft.citedParagraph?.let {
                    FieldRow(stringResource(R.string.feld_paragraph), it)
                }
                draft.confidence?.let {
                    FieldRow(
                        stringResource(R.string.feld_konfidenz),
                        "${(it * 100).toInt()} %",
                    )
                }
                // Always shown: which engine decided is part of the verdict, not a detail.
                FieldRow(
                    stringResource(R.string.quelle_titel),
                    verdictSourceLabel(draft.verdictSource),
                )
                if (outcome.assessment.matchedKeywords.isNotEmpty()) {
                    FieldRow(
                        stringResource(R.string.feld_merkmale),
                        outcome.assessment.matchedKeywords.joinToString(", "),
                    )
                }
                draft.reason?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.konfidenz_erklaerung),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // The AI step is optional, so its failure is a notice on top of a usable verdict,
        // never a blocking screen. AiStatus.DISABLED gets nothing at all: offline is the
        // normal state, not a degraded one.
        aiNoticeResOrNull(outcome.aiStatus)?.let { noticeRes ->
            Spacer(Modifier.height(12.dp))
            NoticeCard(
                text = stringResource(noticeRes),
                actionLabel = stringResource(R.string.title_settings),
                onAction = onOpenSettings,
            )
        }

        if (outcome.profileMissing) {
            Spacer(Modifier.height(12.dp))
            NoticeCard(
                text = stringResource(R.string.kein_steuerprofil_hinweis),
                actionLabel = stringResource(R.string.title_tax_profile),
                onAction = onOpenProfile,
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onDiscard, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.abbrechen))
            }
            Button(onClick = onSave, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.speichern))
            }
        }
    }
}

/**
 * The German notice for an AI step that did not deliver, or null when there is nothing to
 * say. [AiStatus.NO_API_KEY] shares the key notice with [AiStatus.FAILED_NO_KEY]: from the
 * user's side both mean "you switched AI on but there is no usable key".
 */
@StringRes
private fun aiNoticeResOrNull(status: AiStatus): Int? = when (status) {
    AiStatus.DISABLED, AiStatus.USED -> null
    AiStatus.NO_API_KEY, AiStatus.FAILED_NO_KEY -> R.string.ki_fehlgeschlagen_schluessel
    AiStatus.FAILED_NETWORK -> R.string.ki_fehlgeschlagen_netzwerk
    AiStatus.FAILED_PARSE -> R.string.ki_fehlgeschlagen_antwort
}

/** Tinted, non-blocking hint with one secondary action. */
@Composable
private fun NoticeCard(text: String, actionLabel: String, onAction: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Formats integer cents as a German-style euro amount, e.g. 123456 → "1.234,56 €". */
private fun formatCents(cents: Long): String {
    val euros = cents / 100
    val rem = (cents % 100).toInt()
    val grouped = "%,d".format(euros).replace(',', '.')
    return "%s,%02d €".format(grouped, rem)
}
