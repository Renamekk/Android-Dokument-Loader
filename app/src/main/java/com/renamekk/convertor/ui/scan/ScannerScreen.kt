package com.renamekk.convertor.ui.scan

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.renamekk.convertor.R
import com.renamekk.convertor.scan.DocDetector
import com.renamekk.convertor.scan.ImageOps
import com.renamekk.convertor.scan.Quad
import com.renamekk.convertor.ui.MainViewModel
import com.renamekk.convertor.ui.ScanMode
import com.renamekk.convertor.ui.common.ConfirmDialog
import com.renamekk.convertor.ui.theme.ConvertorIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The live scanner.
 *
 * The layout is deliberately split into a viewfinder area and a control strip below it,
 * rather than buttons floating over the picture: nothing the user might press can end up
 * on top of the sheet of paper they are trying to photograph.
 *
 * Detection tolerates a hand. The outline is smoothed across frames so it stops jumping,
 * a couple of missed frames no longer wipe it, and auto-capture waits for a *steady
 * enough and sharp enough* frame instead of a motionless one — with a visible countdown,
 * a timeout that hands control back, and a shutter button that is always available.
 */
@Composable
fun ScannerScreen(vm: MainViewModel, pageCount: Int, retakeMode: Boolean, mode: ScanMode) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        permissionDenied = !granted
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris -> if (uris.isNotEmpty()) vm.importScanImages(uris) }

    var tracking by remember { mutableStateOf<DocDetector.Tracking?>(null) }
    var frameLuminance by remember { mutableIntStateOf(128) }
    var frameAspect by remember { mutableFloatStateOf(3f / 4f) }
    // Auto-capture is a preference, not a mode: it survives rotation and can be turned off.
    var autoCapture by rememberSaveable { mutableStateOf(true) }
    var torch by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var showDiscard by remember { mutableStateOf(false) }
    var autoGaveUp by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var effect by remember { mutableStateOf(CaptureEffect.NONE) }
    val sweep = remember { Animatable(0f) }

    val tracker = remember { DocDetector.StabilityTracker() }
    val analysisBusy = remember { AtomicBoolean(false) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { onDispose { analysisExecutor.shutdown() } }

    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .build(),
            )
            .build()
    }

    fun capture() {
        if (capturing) return
        capturing = true
        countdown = 0
        val file = vm.scanCaptureFile()
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    scope.launch {
                        val quad = withContext(Dispatchers.Default) {
                            // A still is worth the careful pass: it decides the crop the
                            // user will see, and there is no frame budget to respect here.
                            ImageOps.decode(file, 1100)?.let { bmp ->
                                DocDetector.detect(bmp, thorough = true)?.quad
                                    .also { bmp.recycle() }
                            }
                        }
                        vm.onScanCaptured(file, quad)
                        capturing = false
                        autoGaveUp = false
                        tracker.reset()
                        tracking = null
                        // The first page of a session gets the full animation and hands
                        // over to the review screen. Inside a batch there is only a short
                        // pause — long enough to swap the sheet, short enough not to
                        // become a ceremony repeated on every page.
                        effect = when {
                            retakeMode -> CaptureEffect.NONE
                            mode == ScanMode.SINGLE -> CaptureEffect.SWEEP
                            else -> CaptureEffect.COOLDOWN
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    capturing = false
                }
            },
        )
    }

    LaunchedEffect(effect) {
        when (effect) {
            CaptureEffect.SWEEP -> {
                sweep.snapTo(0f)
                sweep.animateTo(1f, tween(950, easing = FastOutSlowInEasing))
                effect = CaptureEffect.NONE
                vm.openScanReview()
            }
            CaptureEffect.COOLDOWN -> {
                kotlinx.coroutines.delay(2200)
                tracker.reset()
                tracking = null
                effect = CaptureEffect.NONE
            }
            CaptureEffect.NONE -> Unit
        }
    }

    val state = tracking
    val quality = remember(state, frameLuminance, effect) {
        if (effect != CaptureEffect.NONE) FrameQuality.NO_DOCUMENT
        else frameQuality(state, frameLuminance)
    }

    /**
     * Auto-capture, scored rather than timed.
     *
     * The first version restarted a countdown from zero whenever the frame stopped being
     * perfect for a single instant — which, held in a hand, is constantly. The countdown
     * therefore never finished and the shot never happened. Here good frames add to a
     * score and bad ones subtract from it, so a wobble costs a little progress instead of
     * all of it, and the shutter fires once the frame has been *mostly* good for about
     * three quarters of a second. It still gives up and hands control back rather than
     * waiting forever.
     */
    val currentQuality by rememberUpdatedState(quality)
    val busyCapturing by rememberUpdatedState(capturing)
    LaunchedEffect(autoCapture, effect, pageCount) {
        countdown = 0
        autoGaveUp = false
        if (!autoCapture || effect != CaptureEffect.NONE) return@LaunchedEffect

        var score = 0
        var elapsed = 0L
        while (true) {
            kotlinx.coroutines.delay(TICK_MS)
            elapsed += TICK_MS
            if (busyCapturing) { score = 0; countdown = 0; continue }

            score = if (currentQuality == FrameQuality.READY) {
                (score + 1).coerceAtMost(AUTO_TARGET)
            } else {
                (score - 1).coerceAtLeast(0)
            }
            countdown = if (score == 0) 0 else ((AUTO_TARGET - score) / 3) + 1

            if (score >= AUTO_TARGET) {
                countdown = 0
                capture()
                return@LaunchedEffect
            }
            if (elapsed > AUTO_GIVE_UP_MS) {
                countdown = 0
                autoGaveUp = true
                return@LaunchedEffect
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        // ---- top bar ----
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                if (pageCount > 0 && !retakeMode) showDiscard = true else vm.goHome()
            }) {
                Icon(ConvertorIcons.Back, contentDescription = stringResource(R.string.back), tint = Color.White)
            }
            Text(
                stringResource(if (retakeMode) R.string.scan_retake_title else R.string.scan_title),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                torch = !torch
                cameraRef?.cameraControl?.enableTorch(torch)
            }) {
                Icon(
                    if (torch) ConvertorIcons.FlashOn else ConvertorIcons.FlashOff,
                    contentDescription = stringResource(R.string.scan_torch),
                    tint = if (torch) Color(0xFFFFC046) else Color.White,
                )
            }
        }

        // ---- viewfinder ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (hasPermission) {
                AndroidView(
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FIT_CENTER
                        }
                        val providerFuture = ProcessCameraProvider.getInstance(ctx)
                        providerFuture.addListener({
                            val provider = providerFuture.get()
                            val preview = Preview.Builder()
                                .setResolutionSelector(
                                    ResolutionSelector.Builder()
                                        .setAspectRatioStrategy(
                                            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY,
                                        )
                                        .build(),
                                )
                                .build()
                            preview.surfaceProvider = previewView.surfaceProvider

                            val analysis = ImageAnalysis.Builder()
                                .setResolutionSelector(
                                    ResolutionSelector.Builder()
                                        .setAspectRatioStrategy(
                                            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY,
                                        )
                                        .build(),
                                )
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(analysisExecutor) { proxy ->
                                if (!analysisBusy.compareAndSet(false, true)) {
                                    proxy.close()
                                    return@setAnalyzer
                                }
                                try {
                                    val bitmap: Bitmap = proxy.toBitmap()
                                    val rotated = ImageOps.rotate(bitmap, proxy.imageInfo.rotationDegrees)
                                    if (rotated !== bitmap) bitmap.recycle()
                                    val found = DocDetector.detect(rotated)
                                    val lum = ImageOps.meanLuminance(rotated)
                                    val aspect = rotated.width.toFloat() / rotated.height
                                    rotated.recycle()
                                    val update = tracker.update(found)
                                    ContextCompat.getMainExecutor(ctx).execute {
                                        tracking = update
                                        frameLuminance = lum
                                        frameAspect = aspect
                                    }
                                } catch (_: Throwable) {
                                    // A single bad frame must never take the scanner down.
                                } finally {
                                    analysisBusy.set(false)
                                    proxy.close()
                                }
                            }

                            runCatching {
                                provider.unbindAll()
                                cameraRef = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    imageCapture,
                                    analysis,
                                )
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                // No frame at all until the detector is confident this is a sheet, so
                // pointing the phone at the ceiling shows nothing and captures nothing.
                if (effect == CaptureEffect.NONE && quality != FrameQuality.NO_DOCUMENT &&
                    quality != FrameQuality.TOO_DARK
                ) {
                    DocumentOutline(state?.quad, frameAspect, quality)
                }

                if (effect == CaptureEffect.SWEEP) ScanSweep(sweep.value)

                if (effect == CaptureEffect.COOLDOWN) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        Text(
                            stringResource(R.string.scan_next_sheet),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                }

                if (mode == ScanMode.BATCH && pageCount > 0 && effect == CaptureEffect.NONE) {
                    Surface(
                        color = Color(0xFF6A3FBF),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                    ) {
                        Text(
                            stringResource(R.string.scan_batch_counter, pageCount),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.62f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp, start = 16.dp, end = 16.dp),
                ) {
                    Text(
                        hintFor(quality, capturing, autoCapture, autoGaveUp, countdown, effect),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                // The countdown lives in the hint chip, not in the middle of the sheet:
                // a big number over the page hides the very thing being photographed.
                if (countdown > 0 && effect == CaptureEffect.NONE) {
                    Surface(
                        color = Color(0xFF2ECC71),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 62.dp),
                    ) {
                        Text(
                            countdown.toString(),
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        stringResource(
                            if (permissionDenied) R.string.scan_permission_denied else R.string.scan_permission_rationale,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text(stringResource(R.string.scan_grant_camera))
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    }) { Text(stringResource(R.string.scan_import_gallery)) }
                }
            }
        }

        // ---- controls, below the picture and never on top of it ----
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF101215))
                .navigationBarsPadding()
                .padding(top = 8.dp, bottom = 14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                AutoCaptureToggle(autoCapture) {
                    autoCapture = !autoCapture
                    autoGaveUp = false
                    countdown = 0
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CameraAction(
                    icon = ConvertorIcons.Gallery,
                    label = stringResource(R.string.scan_gallery_label),
                    modifier = Modifier.weight(1f),
                ) {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }

                // The manual shutter is always enabled while the camera is alive.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(80.dp)
                            .background(Color.White.copy(alpha = if (capturing) 0.35f else 1f), CircleShape)
                            .padding(5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(
                            onClick = { if (hasPermission) capture() },
                            enabled = hasPermission && !capturing,
                            modifier = Modifier
                                .size(70.dp)
                                .background(Color(0xFF6A3FBF), CircleShape),
                        ) {
                            Text(
                                (pageCount + if (retakeMode) 0 else 1).toString(),
                                color = Color.White,
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.scan_shutter),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f),
                ) {
                    Box {
                        IconButton(
                            onClick = { if (pageCount > 0) vm.openScanReview() },
                            enabled = pageCount > 0,
                            modifier = Modifier
                                .size(56.dp)
                                .background(
                                    if (pageCount > 0) Color(0xFF2ECC71) else Color.White.copy(alpha = 0.15f),
                                    CircleShape,
                                ),
                        ) {
                            Icon(
                                ConvertorIcons.Check,
                                contentDescription = stringResource(R.string.scan_done),
                                tint = Color.White,
                            )
                        }
                        if (pageCount > 0) {
                            Badge(Modifier.align(Alignment.TopEnd)) { Text(pageCount.toString()) }
                        }
                    }
                    Text(
                        stringResource(
                            if (mode == ScanMode.BATCH) R.string.scan_next else R.string.scan_done,
                        ),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }

    if (showDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.scan_discard_title),
            message = stringResource(R.string.scan_discard_message),
            confirmLabel = stringResource(R.string.scan_discard_confirm),
            onConfirm = { showDiscard = false; vm.discardScan() },
            neutralLabel = stringResource(R.string.scan_keep_pages),
            onNeutral = { showDiscard = false; vm.openScanReview() },
            onDismiss = { showDiscard = false },
        )
    }

    BackHandler {
        when {
            retakeMode -> vm.openScanReview()
            pageCount > 0 -> showDiscard = true
            else -> vm.goHome()
        }
    }
}

// ---------------------------------------------------------------- guidance

private enum class FrameQuality { NO_DOCUMENT, TOO_DARK, TOO_FAR, MOVING, BLURRY, READY }

/** What the screen is doing immediately after the shutter fired. */
private enum class CaptureEffect { NONE, SWEEP, COOLDOWN }

private const val TICK_MS = 110L

/** Good frames needed before the shutter fires; roughly 0.8 s of a steady view. */
private const val AUTO_TARGET = 7

private const val AUTO_GIVE_UP_MS = 14_000L

/**
 * Turns the tracker's numbers into the one thing worth telling the user right now.
 *
 * The order matters: darkness and a missing document are worth saying before movement,
 * and "too much movement" is only reported when the frame has genuinely been unsettled
 * for a moment — reporting it on every tremor would be both true and useless.
 */
private fun frameQuality(tracking: DocDetector.Tracking?, luminance: Int): FrameQuality = when {
    luminance < 45 -> FrameQuality.TOO_DARK
    tracking?.quad == null -> FrameQuality.NO_DOCUMENT
    tracking.quad.area < 0.16f -> FrameQuality.TOO_FAR
    tracking.motion > 1.8f -> FrameQuality.MOVING
    tracking.sharpness < 0.18f -> FrameQuality.BLURRY
    tracking.stableFrames < 3 -> FrameQuality.MOVING
    else -> FrameQuality.READY
}

@Composable
private fun hintFor(
    quality: FrameQuality,
    capturing: Boolean,
    autoCapture: Boolean,
    autoGaveUp: Boolean,
    countdown: Int,
    effect: CaptureEffect,
): String = when {
    effect == CaptureEffect.SWEEP -> stringResource(R.string.scan_processing)
    effect == CaptureEffect.COOLDOWN -> stringResource(R.string.scan_next_sheet)
    capturing -> stringResource(R.string.scan_hint_capturing)
    quality == FrameQuality.TOO_DARK -> stringResource(R.string.scan_hint_dark)
    quality == FrameQuality.NO_DOCUMENT -> stringResource(R.string.scan_point_at_document)
    quality == FrameQuality.TOO_FAR -> stringResource(R.string.scan_hint_closer)
    quality == FrameQuality.MOVING -> stringResource(R.string.scan_hint_motion)
    quality == FrameQuality.BLURRY -> stringResource(R.string.scan_hint_blurry)
    countdown > 0 -> stringResource(R.string.scan_hint_auto_ready)
    autoGaveUp && autoCapture -> stringResource(R.string.scan_auto_timeout)
    !autoCapture -> stringResource(R.string.scan_auto_hint)
    else -> stringResource(R.string.scan_hint_found)
}

/**
 * The scan animation: a bright line travelling down the frame with a glow behind it.
 *
 * It is not decoration. Taking a photograph and immediately switching screens leaves the
 * user unsure whether anything happened; a second of unmistakable feedback answers that
 * before the review screen appears. It plays for the first page only — repeating it on
 * every page of a batch would turn a one-second delight into a ten-second tax.
 */
@Composable
private fun ScanSweep(progress: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val y = size.height * progress
        val glow = size.height * 0.16f
        drawRect(
            brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to Color.Transparent,
                1f to Color(0x662ECC71),
                startY = (y - glow).coerceAtLeast(0f),
                endY = y,
            ),
            topLeft = androidx.compose.ui.geometry.Offset(0f, (y - glow).coerceAtLeast(0f)),
            size = androidx.compose.ui.geometry.Size(size.width, glow.coerceAtMost(y)),
        )
        drawRect(
            color = Color(0xFF2ECC71),
            topLeft = androidx.compose.ui.geometry.Offset(0f, y - 2f),
            size = androidx.compose.ui.geometry.Size(size.width, 4f),
        )
        // A short white flash at the very start, fading out as the line sets off.
        val flash = (1f - progress * 5f).coerceIn(0f, 1f)
        if (flash > 0f) drawRect(color = Color.White.copy(alpha = flash * 0.55f))
    }
}

@Composable
private fun DocumentOutline(quad: Quad?, frameAspect: Float, quality: FrameQuality) {
    Canvas(Modifier.fillMaxSize()) {
        if (quad == null) return@Canvas
        val canvasAspect = size.width / size.height
        val fittedWidth: Float
        val fittedHeight: Float
        if (frameAspect > canvasAspect) {
            fittedWidth = size.width
            fittedHeight = size.width / frameAspect
        } else {
            fittedHeight = size.height
            fittedWidth = size.height * frameAspect
        }
        val offsetX = (size.width - fittedWidth) / 2f
        val offsetY = (size.height - fittedHeight) / 2f
        val p = quad.points()
        val path = Path().apply {
            moveTo(offsetX + p[0] * fittedWidth, offsetY + p[1] * fittedHeight)
            lineTo(offsetX + p[2] * fittedWidth, offsetY + p[3] * fittedHeight)
            lineTo(offsetX + p[4] * fittedWidth, offsetY + p[5] * fittedHeight)
            lineTo(offsetX + p[6] * fittedWidth, offsetY + p[7] * fittedHeight)
            close()
        }
        val ready = quality == FrameQuality.READY
        drawPath(
            path,
            color = if (ready) Color(0xFF2ECC71) else Color(0xFFB79CF5),
            style = Stroke(
                width = 3.dp.toPx(),
                pathEffect = if (ready) null else PathEffect.dashPathEffect(floatArrayOf(24f, 14f)),
            ),
        )
        drawPath(path, color = if (ready) Color(0x1A2ECC71) else Color(0x14B79CF5))
    }
}

@Composable
private fun AutoCaptureToggle(enabled: Boolean, onToggle: () -> Unit) {
    Surface(
        color = if (enabled) Color(0xFF6A3FBF) else Color.White.copy(alpha = 0.14f),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.height(38.dp),
    ) {
        Row(
            Modifier
                .clickable(onClick = onToggle)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                ConvertorIcons.Auto,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (enabled) R.string.scan_auto_on else R.string.scan_auto_off),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun CameraAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(56.dp)
                .background(Color.White.copy(alpha = 0.15f), CircleShape),
        ) {
            Icon(icon, contentDescription = label, tint = Color.White)
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
