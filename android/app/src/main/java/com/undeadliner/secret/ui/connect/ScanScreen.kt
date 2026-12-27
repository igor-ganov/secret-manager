package com.undeadliner.secret.ui.connect

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.undeadliner.secret.R
import com.undeadliner.secret.pairing.PairingCode
import com.undeadliner.secret.pairing.parsePairingCode
import com.undeadliner.secret.scan.readQr
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import java.util.concurrent.Executors

private val PICTURE = Size(1280, 720)

@Composable
fun ScanScreen(onCode: (PairingCode) -> Unit, onType: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var isAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var isRefused by remember { mutableStateOf(false) }
    var isOther by remember { mutableStateOf(false) }
    var isDone by remember { mutableStateOf(false) }

    /* Pictures already on their way must not start a second connection. */
    fun use(text: String) {
        val code = parsePairingCode(text)
        isOther = code == null
        if (code != null && !isDone) {
            isDone = true
            onCode(code)
        }
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { isAllowed = it; isRefused = !it }
    LaunchedEffect(Unit) { if (!isAllowed) permission.launch(Manifest.permission.CAMERA) }
    Page(stringResource(R.string.scan_title), onBack) { inner ->
        ScrollingColumn(inner) {
            if (isRefused) {
                Banner(stringResource(R.string.scan_no_camera))
            }
            if (isAllowed) {
                Text(stringResource(R.string.scan_hint), style = MaterialTheme.typography.bodyLarge)
                CodeCamera(::use)
            }
            if (isOther) {
                Banner(stringResource(R.string.scan_wrong))
            }
            FilledTonalButton(onClick = onType, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.connect_type))
            }
        }
    }
}

private fun textIn(image: ImageProxy): String? = image.use {
    val plane = it.planes[0]
    val grey = ByteArray(plane.rowStride * it.height)
    plane.buffer.get(grey, 0, minOf(grey.size, plane.buffer.remaining()))
    readQr(grey, plane.rowStride, it.width, it.height)
}

/** The camera; pictures are read on the phone and thrown away at once. */
@Composable
private fun CodeCamera(onText: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val label = stringResource(R.string.scan_view)
    val found by rememberUpdatedState(onText)
    val reader = remember { Executors.newSingleThreadExecutor() }
    val camera = remember {
        LifecycleCameraController(context).apply {
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(PICTURE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        }
    }
    DisposableEffect(lifecycle) {
        camera.setImageAnalysisAnalyzer(reader) { image ->
            textIn(image)?.let { text -> ContextCompat.getMainExecutor(context).execute { found(text) } }
        }
        camera.bindToLifecycle(lifecycle)
        onDispose {
            camera.clearImageAnalysisAnalyzer()
            camera.unbind()
            reader.shutdown()
        }
    }
    AndroidView(
        factory = { PreviewView(it).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; controller = camera } },
        modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.large).semantics { contentDescription = label },
    )
}
