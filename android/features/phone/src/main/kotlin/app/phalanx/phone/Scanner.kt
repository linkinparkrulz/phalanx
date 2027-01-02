package app.phalanx.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppShapes
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import java.util.concurrent.Executors

/** Opens the scanner for something that [read] understands. It goes on looking at other codes, and says [wrong]. */
@Composable
fun <T : Any> ScanButton(text: String, wrong: String, read: (String) -> T?, onFound: (T) -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    SecondaryButton(text, { isOpen = true }, icon = AppIcons.Qr)
    if (isOpen) Scanner(text, wrong, read, { isOpen = false }, onFound)
}

/** Like [ScanButton], for the end of a text field. */
@Composable
fun <T : Any> ScanIcon(text: String, wrong: String, read: (String) -> T?, onFound: (T) -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    IconButton({ isOpen = true }) { Icon(AppIcons.Qr, contentDescription = text) }
    if (isOpen) Scanner(text, wrong, read, { isOpen = false }, onFound)
}

/** A window of its own, so that the page under it stays as it is. */
@Composable
private fun <T : Any> Scanner(title: String, wrong: String, read: (String) -> T?, onClose: () -> Unit, onFound: (T) -> Unit) =
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        AppScaffold(title, navigation = { IconAction(AppIcons.Back, "Back", onClose) }) {
            val context = LocalContext.current
            var isAllowed by remember { mutableStateOf(context.canUseCamera()) }
            // It may have been allowed in Android's settings meanwhile.
            LifecycleResumeEffect(Unit) {
                isAllowed = context.canUseCamera()
                onPauseOrDispose {}
            }
            if (!isAllowed) {
                CameraPermission { isAllowed = it }
                return@AppScaffold
            }
            var isWrong by remember { mutableStateOf(false) }
            var hasFailed by remember { mutableStateOf(false) }
            if (hasFailed) {
                StatusBanner("The camera doesn't work", "Another app may be using it. You can go back and paste the text instead.", Tone.Error)
                return@AppScaffold
            }
            // Codes keep coming for a moment after the first one.
            var isDone by remember { mutableStateOf(false) }
            CameraView({ hasFailed = true }) { text ->
                val found = if (isDone) return@CameraView else read(text)
                if (found == null) {
                    isWrong = true
                } else {
                    isDone = true
                    onClose()
                    onFound(found)
                }
            }
            BodyText("Hold the phone so that the whole code is in the picture. Nothing is recorded, and the picture never leaves this phone.")
            if (isWrong) StatusBanner(wrong, "Still looking for another one.", Tone.Warning)
        }
    }

private fun Context.canUseCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
private fun CameraPermission(onAnswer: (Boolean) -> Unit) {
    val activity = LocalActivity.current
    // Android stops asking after the second no.
    var isBlocked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isAllowed ->
        isBlocked = !isAllowed && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
        onAnswer(isAllowed)
    }
    LaunchedEffect(Unit) { if (!isBlocked) request.launch(Manifest.permission.CAMERA) }
    BodyText("The app needs the camera to scan a code. It uses it only while this page is open. You can also go back and paste the text.")
    if (isBlocked) {
        PrimaryButton("Open Android's settings", {
            activity?.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
        })
    } else {
        PrimaryButton("Allow the camera", { request.launch(Manifest.permission.CAMERA) })
    }
}

@Composable
private fun CameraView(onFailure: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val newest by rememberUpdatedState(onCode)
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            // A Dojo's pairing code is dense, and too fine for the usual 640 by 480.
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        }
    }
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val reader = CodeReader()
        controller.setImageAnalysisAnalyzer(worker) { image ->
            val text = image.use { it.code(reader) }
            if (text != null) main.execute { newest(text) }
        }
        controller.initializationFuture.addListener({
            try {
                controller.cameraSelector = if (controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                controller.bindToLifecycle(owner)
            } catch (_: RuntimeException) {
                // No camera at all, or one that Android keeps to itself.
                onFailure()
            }
        }, main)
        onDispose {
            controller.unbind()
            controller.clearImageAnalysisAnalyzer()
            worker.shutdown()
        }
    }
    // What is below the picture has to fit on the page too.
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() * 0.6f }
    Box(Modifier.fillMaxWidth().height(height).heightIn(min = 200.dp).clip(AppShapes.card)) {
        AndroidView({
            PreviewView(it).apply {
                // The other kind shows through the corners, and ignores the window it is in on some phones.
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                contentDescription = "Camera picture"
                this.controller = controller
            }
        }, Modifier.matchParentSize())
    }
}

private fun ImageProxy.code(reader: CodeReader): String? {
    val brightness = planes[0]
    val bytes = ByteArray(brightness.buffer.remaining()).also(brightness.buffer::get)
    return reader.read(bytes, brightness.rowStride, width, height)
}
